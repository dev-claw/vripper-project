package me.vripper.utilities

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import javax.crypto.AEADBadTagException

class AesUtilsTest {

    @Test
    fun `derives a 256 bit AES key from the passphrase`() {
        val key = AesUtils.generateAesKeyFromPassphrase("secret")

        assertEquals("AES", key.algorithm)
        assertEquals(32, key.encoded.size)
        assertArrayEquals(key.encoded, AesUtils.generateAesKeyFromPassphrase("secret").encoded)
    }

    @Test
    fun `round trips encrypted payloads`() {
        val payloads = listOf(
            ByteArray(0),
            "hello world".toByteArray(),
            "héllo 🔐".toByteArray(),
            ByteArray(10_000) { (it % 251).toByte() },
        )

        payloads.forEach { payload ->
            val encrypted = AesUtils.aesEncrypt(payload, "passphrase")
            assertArrayEquals(payload, AesUtils.aesDecrypt(encrypted, "passphrase"))
        }
    }

    @Test
    fun `uses a random IV and prepends it to ciphertext`() {
        val payload = "same input".toByteArray()

        val first = AesUtils.aesEncrypt(payload, "passphrase")
        val second = AesUtils.aesEncrypt(payload, "passphrase")

        assertFalse(first.contentEquals(second))
        assertEquals(payload.size + AesUtils.IV_LENGTH_ENCRYPT + AesUtils.TAG_LENGTH_ENCRYPT, first.size)
        assertFalse(
            first.copyOfRange(0, AesUtils.IV_LENGTH_ENCRYPT)
                .contentEquals(second.copyOfRange(0, AesUtils.IV_LENGTH_ENCRYPT)),
        )
    }

    @Test
    fun `rejects decryption with the wrong passphrase`() {
        val encrypted = AesUtils.aesEncrypt("secret payload".toByteArray(), "correct")

        assertThrows(AEADBadTagException::class.java) {
            AesUtils.aesDecrypt(encrypted, "wrong")
        }
    }
}
