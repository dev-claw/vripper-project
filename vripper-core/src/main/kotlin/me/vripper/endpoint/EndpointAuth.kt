package me.vripper.endpoint

import io.grpc.Metadata
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Shared-secret authentication proof for the gRPC transport.
 *
 * Payload confidentiality/integrity keeps using the AES-GCM key in [me.vripper.utilities.AesUtils].
 * Authentication uses a separate key derived from the same passphrase under its own domain
 * label, and the proof is bound to the RPC method name. The proof travels as ASCII metadata
 * so the server can reject unauthenticated calls with a typed failure before decrypting
 * request bodies.
 */
object EndpointAuth {
    private const val AUTH_LABEL = "vripper-auth-v1"
    private const val AUTH_KEY_LABEL = "vripper-auth-key-v1:"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val DIGEST_ALGORITHM = "SHA-256"

    val METADATA_KEY: Metadata.Key<String> =
        Metadata.Key.of("vripper-auth", Metadata.ASCII_STRING_MARSHALLER)

    fun token(passPhrase: String, methodName: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(deriveAuthKey(passPhrase), HMAC_ALGORITHM))
        val proof = mac.doFinal("$AUTH_LABEL:$methodName".toByteArray(StandardCharsets.UTF_8))
        return Base64.getEncoder().encodeToString(proof)
    }

    fun verify(passPhrase: String, methodName: String, providedToken: String?): Boolean {
        if (providedToken.isNullOrBlank()) return false
        val expected = token(passPhrase, methodName)
        return MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.UTF_8),
            providedToken.toByteArray(StandardCharsets.UTF_8),
        )
    }

    private fun deriveAuthKey(passPhrase: String): ByteArray {
        val digest = MessageDigest.getInstance(DIGEST_ALGORITHM)
        return digest.digest("$AUTH_KEY_LABEL$passPhrase".toByteArray(StandardCharsets.UTF_8))
    }
}
