package me.vripper.utilities

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ApplicationPropertiesTest {

    @Test
    fun `compares semantic versions when both values are parseable`() {
        assertTrue(ApplicationProperties.isNewerVersion("7.5.0", "7.4.1"))
        assertTrue(ApplicationProperties.isNewerVersion("7.4.10", "7.4.9"))
        assertTrue(ApplicationProperties.isNewerVersion("v8", "7.9.9"))
        assertFalse(ApplicationProperties.isNewerVersion("7.4.1", "7.5.0"))
        assertFalse(ApplicationProperties.isNewerVersion("7.5.0", "7.5.0"))
        assertFalse(ApplicationProperties.isNewerVersion("8.0.0-nightly.1", "8.0.0"))
    }

    @Test
    fun `falls back to string comparison for non-semantic versions`() {
        assertTrue(ApplicationProperties.isNewerVersion("release-2", "release-1"))
        assertFalse(ApplicationProperties.isNewerVersion("release-1", "release-2"))
        assertFalse(ApplicationProperties.isNewerVersion("same", "same"))
    }
}
