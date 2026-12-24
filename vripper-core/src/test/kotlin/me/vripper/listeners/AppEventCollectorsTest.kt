package me.vripper.listeners

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.vripper.entities.ActionState
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.event.EventBus
import me.vripper.event.PostCompletedEvent
import me.vripper.event.SettingsUpdateEvent
import me.vripper.model.Settings
import me.vripper.model.ViperSettings
import me.vripper.services.WiredAppFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AppEventCollectorsTest {

    @Test
    fun `applies settings updates and reacts to completed posts`() = runBlocking {
        val applied = CopyOnWriteArrayList<Settings>()
        val settingsApplied = CountDownLatch(1)
        WiredAppFixture("http://127.0.0.1:1/feed").use { app ->
            val post = app.base.savePost(vgPostId = 90)
            app.data.savePostAction(
                PostActionEntity(
                    postIdRef = post.id,
                    type = PostActionType.TRIGGER,
                    state = ActionState.READY,
                )
            )
            val collectors = AppEventCollectors(
                EventBus,
                app.postActionService,
                listOf(SettingsApplier { settings ->
                    applied.add(settings)
                    settingsApplied.countDown()
                }),
            )
            collectors.start()
            try {
                val settings = Settings(viperSettings = ViperSettings(requestLimit = 100))
                EventBus.publishEvent(SettingsUpdateEvent(settings))
                assertTrue(settingsApplied.await(2, TimeUnit.SECONDS))
                assertEquals(listOf(settings), applied)

                assertTrue(app.data.findPostAction(post.id) != null)
                EventBus.publishEvent(PostCompletedEvent(post.id))
                withTimeout(2_000) {
                    while (app.data.findPostAction(post.id) != null) delay(10)
                }
                assertNull(app.data.findPostAction(post.id))
            } finally {
                collectors.stop()
            }
        }
    }
}
