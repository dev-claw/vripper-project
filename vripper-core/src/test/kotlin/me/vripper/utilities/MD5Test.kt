package me.vripper.utilities

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MD5Test {

    @Test
    fun `computes lowercase md5 hex digests`() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", md5Hex("abc"))
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", md5Hex(""))
        assertEquals("0cc175b9c0f1b6a831c399e269772661", md5Hex("a"))
    }
}
