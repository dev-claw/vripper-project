package me.vripper.session

import me.vripper.data.VersionInfo
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ProtocolCompatibilityTest {

    @Test
    fun `matching protocols are accepted regardless of app version`() {
        assertNull(ProtocolCompatibility.errorMessage(VersionInfo("7.8.0", 1), clientProtocol = 1))
        assertNull(ProtocolCompatibility.errorMessage(VersionInfo("7.9.0", 2), clientProtocol = 2))
    }

    @Test
    fun `different protocol revisions are rejected in both directions`() {
        assertNotNull(ProtocolCompatibility.errorMessage(VersionInfo("7.7.0", 1), clientProtocol = 2))
        assertNotNull(ProtocolCompatibility.errorMessage(VersionInfo("7.7.0", 2), clientProtocol = 1))
    }

    @Test
    fun `legacy servers without protocol version are rejected`() {
        assertNotNull(ProtocolCompatibility.errorMessage(VersionInfo("7.7.0", 0)))
    }
}
