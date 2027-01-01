package me.vripper.gui.components.views

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LoadingViewUtilsTest {

    @Test
    fun `matching versions are accepted`() {
        assertTrue(LoadingViewUtils.versionCheck("7.7.0", "7.7.0"))
        assertTrue(LoadingViewUtils.versionCheck("7.7.0-SNAPSHOT", "7.7.0-SNAPSHOT"))
        assertTrue(LoadingViewUtils.versionCheck("7.7", "7.7.0"))
    }

    @Test
    fun `newer, older and suffix-mismatched versions are rejected`() {
        assertFalse(LoadingViewUtils.versionCheck("7.8.0", "7.7.0"))
        assertFalse(LoadingViewUtils.versionCheck("7.7.0", "7.8.0"))
        assertFalse(LoadingViewUtils.versionCheck("7.7.0", "7.7.0-SNAPSHOT"))
        assertFalse(LoadingViewUtils.versionCheck("7.7.0-SNAPSHOT", "7.7.0"))
        assertFalse(LoadingViewUtils.versionCheck("7.7.0-alpha", "7.7.0-beta"))
    }

    @Test
    fun `invalid versions are rejected`() {
        assertFalse(LoadingViewUtils.versionCheck("", "7.7.0"))
        assertFalse(LoadingViewUtils.versionCheck("7.7.x", "7.7.0"))
    }
}
