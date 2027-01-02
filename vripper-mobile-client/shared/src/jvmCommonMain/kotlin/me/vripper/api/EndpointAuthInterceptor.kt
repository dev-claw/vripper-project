package me.vripper.api

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import okhttp3.Interceptor
import okhttp3.Response
import okio.ByteString.Companion.toByteString

/**
 * Adds the per-RPC shared-secret proof expected by the server's gRPC auth interceptor.
 *
 * The proof matches `me.vripper.endpoint.EndpointAuth` in the server: the metadata value is
 * the Base64 HMAC-SHA256 of `"vripper-auth-v1:<full method name>"` keyed with
 * `SHA-256("vripper-auth-key-v1:<passphrase>")`. gRPC's full method name has no leading
 * slash, e.g. `EndpointService/getVersion`, while the HTTP path is `/EndpointService/getVersion`.
 */
internal class EndpointAuthInterceptor(private val passPhrase: String) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val requestBody = request.body
        val requestContentType = request.header("Content-Type") ?: requestBody?.contentType()?.toString()
        if (requestBody == null || !isGrpc(requestContentType)) {
            return chain.proceed(request)
        }
        val methodName = request.url.encodedPath.removePrefix("/")
        val authenticated = request.newBuilder()
            .header(AUTH_HEADER, token(passPhrase, methodName))
            .build()
        return chain.proceed(authenticated)
    }

    private fun isGrpc(contentType: String?): Boolean =
        contentType?.startsWith("application/grpc", ignoreCase = true) == true

    internal companion object {
        internal const val AUTH_HEADER = "vripper-auth"
        private const val AUTH_LABEL = "vripper-auth-v1"
        private const val AUTH_KEY_LABEL = "vripper-auth-key-v1:"
        private const val HMAC_ALGORITHM = "HmacSHA256"
        private const val DIGEST_ALGORITHM = "SHA-256"

        internal fun token(passPhrase: String, methodName: String): String {
            val key = MessageDigest.getInstance(DIGEST_ALGORITHM)
                .digest("$AUTH_KEY_LABEL$passPhrase".toByteArray(Charsets.UTF_8))
            val mac = Mac.getInstance(HMAC_ALGORITHM)
            mac.init(SecretKeySpec(key, HMAC_ALGORITHM))
            val proof = mac.doFinal("$AUTH_LABEL:$methodName".toByteArray(Charsets.UTF_8))
            return proof.toByteString().base64()
        }
    }
}
