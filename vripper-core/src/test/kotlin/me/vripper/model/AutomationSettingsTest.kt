package me.vripper.model

import me.vripper.entities.PostProcessingAction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutomationSettingsTest {

    @Test
    fun `is inactive by default`() {
        val settings = AutomationSettings()

        assertFalse(settings.isActive())
        assertFalse(settings.hasPostProcessing())
        assertEquals(PostProcessingAction.NONE, settings.postProcessingAction())
    }

    @Test
    fun `requires both enabled flag and a trigger action`() {
        assertFalse(AutomationSettings(enabled = true, action = TriggerAction.NONE).isActive())
        assertFalse(AutomationSettings(enabled = false, action = TriggerAction.MOVE).isActive())
        assertTrue(AutomationSettings(enabled = true, action = TriggerAction.MOVE).isActive())
        assertTrue(AutomationSettings(enabled = true, action = TriggerAction.WEBHOOK).isActive())
    }

    @Test
    fun `selects post processing action from compression flag`() {
        val disabled = AutomationSettings(compress = false)
        val enabled = AutomationSettings(enabled = true, action = TriggerAction.SCRIPT, compress = true)

        assertFalse(disabled.hasPostProcessing())
        assertEquals(PostProcessingAction.NONE, disabled.postProcessingAction())
        assertTrue(enabled.hasPostProcessing())
        assertEquals(PostProcessingAction.COMPRESS, enabled.postProcessingAction())
    }

    @Test
    fun `placeholder definitions have unique keys and descriptions`() {
        val keys = AutomationPlaceholders.all.map { it.key }

        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.containsAll(listOf(
            "post.id",
            "post.title",
            "post.url",
            "post.path",
            "post.progress",
            "post.addedOn",
        )))
        assertTrue(AutomationPlaceholders.all.all { it.description.isNotBlank() })
    }
}
