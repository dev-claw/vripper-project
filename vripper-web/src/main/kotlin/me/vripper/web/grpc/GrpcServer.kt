package me.vripper.web.grpc

import io.grpc.Server
import io.grpc.ServerInterceptors
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext
import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import me.vripper.tls.CertificateInspector
import me.vripper.tls.CertificateParseResult
import me.vripper.tls.ServerTlsRuntime
import me.vripper.utilities.LoggerDelegate
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Hosts the remote endpoint. TLS can terminate at a reverse proxy (default,
 * server stays plaintext) or directly in this listener with operator-provided
 * PEM certificate/key files. Direct certificate files are watched and reloaded
 * without restarting the process.
 */
@Component
class GrpcServer(
    @Value("\${grpc.enabled}") private val enabled: Boolean,
    @Value("\${grpc.port}") private val port: Int,
    @Value("\${grpc.passphrase}") private val passPhrase: String,
    @Value("\${grpc.tls.enabled:false}") private val tlsEnabled: Boolean,
    @Value("\${grpc.tls.certificate:}") private val tlsCertificatePath: String,
    @Value("\${grpc.tls.private-key:}") private val tlsPrivateKeyPath: String,
    grpcServerAppEndpointService: GrpcServerAppEndpointService,
) {

    private val log by LoggerDelegate()

    private val interceptedService = ServerInterceptors.intercept(
        ServerInterceptors.useMarshalledMessages(
            grpcServerAppEndpointService.bindService(),
            ServerRequestDecryptor(passPhrase),
            ServerResponseEncryptor(passPhrase)
        ),
        GrpcServerExceptionInterceptor(),
        ServerAuthInterceptor(passPhrase),
    )

    private var server: Server? = null
    private var reloadingSslContext: ReloadingServerSslContext? = null
    private var watcher: ScheduledExecutorService? = null
    private var appliedFingerprint: String? = null
    private var failedFingerprint: String? = null
    private var unreadableWarnedFingerprint: String? = null

    @PostConstruct
    fun start() {
        if (!enabled) {
            log.info("gRPC is disabled, remote connection to this instance is not possible")
            return
        }
        val builder = NettyServerBuilder.forPort(port)
        if (tlsEnabled) {
            val certificate = resolvePath(tlsCertificatePath, "grpc.tls.certificate")
            val privateKey = resolvePath(tlsPrivateKeyPath, "grpc.tls.private-key")
            val context = buildSslContext(certificate, privateKey)
            val reloading = ReloadingServerSslContext(context).also { reloadingSslContext = it }
            builder.sslContext(reloading)
            appliedFingerprint = fileFingerprint(certificate, privateKey)
            startWatcher(certificate, privateKey)
            log.info("gRPC is enabled with direct TLS on port $port (certificate: $certificate)")
        } else {
            log.info("gRPC is enabled, starting gRPC server on port $port (plaintext; terminate TLS at a reverse proxy or enable grpc.tls.*)")
        }
        server = builder.addService(interceptedService).build().also { it.start() }
    }

    @PreDestroy
    fun destroy() {
        watcher?.shutdownNow()
        watcher = null
        appliedFingerprint = null
        failedFingerprint = null
        unreadableWarnedFingerprint = null
        server?.shutdown()
        server = null
        ServerTlsRuntime.certificate = null
    }

    private fun resolvePath(raw: String, property: String): Path {
        if (raw.isBlank()) {
            fail("TLS is enabled but $property is not configured")
        }
        val path = runCatching { Path.of(raw.trim()) }.getOrElse { error ->
            fail("TLS is enabled but $property is not a valid path: ${error.message}")
        }
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            fail("TLS is enabled but $property does not exist or is unreadable: $path")
        }
        return path
    }

    private fun buildSslContext(certificate: Path, privateKey: Path): SslContext {
        val text = runCatching { Files.readString(privateKey) }.getOrNull()
        if (text == null || !text.contains("PRIVATE KEY")) {
            fail("TLS private key is not a PEM private key file: $privateKey")
        }
        val leaf = when (val parsed = CertificateInspector.parseLeafFile(certificate)) {
            is CertificateParseResult.Success -> parsed.parsed.info
            is CertificateParseResult.Failure -> fail("TLS certificate is invalid: ${parsed.message}")
        }
        val context = try {
            GrpcSslContexts.forServer(certificate.toFile(), privateKey.toFile()).build()
        } catch (failure: Exception) {
            fail("Unable to load TLS certificate/key pair: ${failure.message}")
        }
        ServerTlsRuntime.certificate = leaf
        return context
    }

    private fun startWatcher(certificate: Path, privateKey: Path) {
        val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "vripper-grpc-tls-watch").apply { isDaemon = true }
        }
        watcher = executor
        executor.scheduleWithFixedDelay({
            reloadIfChanged(certificate, privateKey)
        }, TLS_WATCH_INTERVAL_SECONDS, TLS_WATCH_INTERVAL_SECONDS, TimeUnit.SECONDS)
    }

    private fun reloadIfChanged(certificate: Path, privateKey: Path) {
        val fingerprint = fileFingerprint(certificate, privateKey)
        if (fingerprint == appliedFingerprint) return
        if (!Files.isReadable(certificate) || !Files.isReadable(privateKey)) {
            if (unreadableWarnedFingerprint != fingerprint) {
                log.error("TLS certificate or key file is missing; keeping the previous certificate until files are restored")
                unreadableWarnedFingerprint = fingerprint
            }
            return
        }
        runCatching { buildSslContext(certificate, privateKey) }
            .onSuccess { context ->
                reloadingSslContext?.update(context)
                appliedFingerprint = fingerprint
                failedFingerprint = null
                unreadableWarnedFingerprint = null
                log.info("Reloaded gRPC TLS certificate from $certificate without restarting")
            }
            .onFailure { failure ->
                if (failedFingerprint != fingerprint) {
                    log.error("Unable to reload gRPC TLS certificate; keeping the previous one: ${failure.message}")
                    failedFingerprint = fingerprint
                }
            }
    }

    private fun fileFingerprint(certificate: Path, privateKey: Path): String {
        fun stamp(path: Path): String = runCatching {
            val modified = Files.getLastModifiedTime(path).toMillis()
            val size = Files.size(path)
            "$modified:$size"
        }.getOrDefault("missing")
        return "${stamp(certificate)}|${stamp(privateKey)}"
    }

    private fun fail(message: String): Nothing {
        log.error(message)
        throw IllegalStateException(message)
    }

    private companion object {
        private const val TLS_WATCH_INTERVAL_SECONDS = 2L
    }
}
