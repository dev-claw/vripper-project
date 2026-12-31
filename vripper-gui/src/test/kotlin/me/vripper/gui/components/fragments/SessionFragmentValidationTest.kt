package me.vripper.gui.components.fragments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SessionFragmentValidationTest {

    @Test
    fun `valid host and port need no validation message`() {
        assertNull(sessionConnectionProblem("vripper.example.com", "30000"))
    }

    @Test
    fun `blank host is reported`() {
        assertEquals(
            "Enter a server host or IP address.",
            sessionConnectionProblem("   ", "30000"),
        )
        assertEquals(
            "Enter a server host or IP address.",
            sessionConnectionProblem(null, "30000"),
        )
    }

    @Test
    fun `port must be a number in the server port range`() {
        assertEquals(
            "Port must be a number between 1 and 65535.",
            sessionConnectionProblem("vripper.example.com", ""),
        )
        assertEquals(
            "Port must be a number between 1 and 65535.",
            sessionConnectionProblem("vripper.example.com", "abc"),
        )
        assertEquals(
            "Port must be a number between 1 and 65535.",
            sessionConnectionProblem("vripper.example.com", "0"),
        )
        assertEquals(
            "Port must be a number between 1 and 65535.",
            sessionConnectionProblem("vripper.example.com", "65536"),
        )
    }

    @Test
    fun `valid remote address allows whitespace and edge ports`() {
        assertNull(sessionConnectionProblem(" 192.168.1.20 ", " 1 "))
        assertNull(sessionConnectionProblem("vripper.example.com", "65535"))
    }
}
