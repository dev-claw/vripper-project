package me.vripper.gui.components.views

import me.vripper.model.VersionInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LoadingViewUtilsTest {

    @Test
    fun `matching protocols are accepted regardless of app version`() {
        assertCompatible(
            LoadingViewUtils.versionCheck(
                server = VersionInfo("7.8.0", protocolVersion = 1),
            )
        )
        assertCompatible(
            LoadingViewUtils.versionCheck(
                server = VersionInfo("7.7.0-SNAPSHOT", protocolVersion = 1),
            )
        )
        assertCompatible(
            LoadingViewUtils.versionCheck(
                server = VersionInfo("", protocolVersion = 1),
            )
        )
    }

    @Test
    fun `client newer than server protocol is rejected as server too old`() {
        val mismatch = assertMismatch(
            LoadingViewUtils.versionCheck(
                server = VersionInfo("7.8.0", protocolVersion = 1),
                clientProtocolVersion = 2,
            )
        )
        assertEquals(VersionMismatchReason.SERVER_TOO_OLD, mismatch.reason)
    }

    @Test
    fun `client older than server protocol is rejected as client too old`() {
        val mismatch = assertMismatch(
            LoadingViewUtils.versionCheck(
                server = VersionInfo("7.8.0", protocolVersion = 2),
                clientProtocolVersion = 1,
            )
        )
        assertEquals(VersionMismatchReason.CLIENT_TOO_OLD, mismatch.reason)
    }

    @Test
    fun `servers without a protocol version are rejected`() {
        val mismatch = assertMismatch(
            LoadingViewUtils.versionCheck(
                server = VersionInfo("7.7.0", protocolVersion = 0),
                clientProtocolVersion = 1,
            )
        )
        assertEquals(VersionMismatchReason.SERVER_TOO_OLD, mismatch.reason)
    }

    private fun assertCompatible(result: VersionCheckResult) {
        assertTrue(result is VersionCheckResult.Compatible)
    }

    private fun assertMismatch(result: VersionCheckResult): VersionCheckResult.Mismatch {
        val mismatch = assertInstanceOf(VersionCheckResult.Mismatch::class.java, result)
        return mismatch
    }
}
