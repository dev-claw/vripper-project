package me.vripper.listeners

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.vripper.event.EventBus
import me.vripper.event.PostCompletedEvent
import me.vripper.event.SettingsUpdateEvent
import me.vripper.model.Settings
import me.vripper.services.PostActionService

/** A single ordered startup step. */
internal fun interface Startable {
    fun start()
}

/** A single ordered shutdown step. */
internal fun interface Stoppable {
    fun stop()
}

/** Reapplies one concern when settings change. */
internal fun interface SettingsApplier {
    fun apply(settings: Settings)
}

/** Coordinates ordered startup/shutdown without owning any service-specific logic. */
internal class AppLifecycle(
    private val startables: List<Startable>,
    private val stoppables: List<Stoppable>,
) {
    fun start() {
        startables.forEach(Startable::start)
    }

    fun stop() {
        stoppables.forEach(Stoppable::stop)
    }
}

/**
 * Event-driven lifecycle reactions (settings changes and completed posts) as one
 * startable/stoppable component so they keep their exact place in the startup sequence.
 */
internal class AppEventCollectors(
    private val eventBus: EventBus,
    private val postActionService: PostActionService,
    private val settingsAppliers: List<SettingsApplier>,
) : Startable, Stoppable {
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var settingsJob: Job? = null
    private var postCompletedJob: Job? = null

    override fun start() {
        settingsJob?.cancel()
        settingsJob = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            eventBus.subscribe<SettingsUpdateEvent>().collect { event ->
                settingsAppliers.forEach { it.apply(event.settings) }
            }
        }
        postCompletedJob?.cancel()
        postCompletedJob = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            eventBus.subscribe<PostCompletedEvent>().collect { event ->
                postActionService.onPostCompleted(event.postEntityId)
            }
        }
    }

    override fun stop() {
        settingsJob?.cancel()
        postCompletedJob?.cancel()
        settingsJob = null
        postCompletedJob = null
    }
}
