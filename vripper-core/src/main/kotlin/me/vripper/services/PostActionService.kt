package me.vripper.services

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.vripper.entities.CustomField
import me.vripper.entities.PostActionEntity
import me.vripper.event.EventBus
import me.vripper.tasks.TaskFactory

/**
 * Facade for post automation. Composes the state machine, post-processing pipeline,
 * trigger pipeline, and filesystem/network adapters; all locking is per-post via the
 * shared [PostMutationLock].
 */
internal class PostActionService(
    dataAccessService: DataAccessService,
    settingsService: SettingsService,
    taskFactory: TaskFactory,
    eventBus: EventBus,
    postMutationLock: PostMutationLock = PostMutationLock.shared,
) {
    private val placeholderResolver = PostActionPlaceholderResolver(settingsService)
    private val archiveAdapter = PostActionArchiveAdapter()
    private val fileSystemAdapter = PostActionFileSystemAdapter()
    private val webhookAdapter = PostActionWebhookAdapter(placeholderResolver)
    private val scriptAdapter = PostActionScriptAdapter(placeholderResolver)
    private val postProcessingPipeline = PostProcessingPipeline(
        dataAccessService,
        settingsService,
        archiveAdapter,
        eventBus,
    )
    private val triggerPipeline = TriggerPipeline(
        dataAccessService = dataAccessService,
        settingsService = settingsService,
        archiveAdapter = archiveAdapter,
        fileSystemAdapter = fileSystemAdapter,
        placeholderResolver = placeholderResolver,
        webhookAdapter = webhookAdapter,
        scriptAdapter = scriptAdapter,
        eventBus = eventBus,
        postMutationLock = postMutationLock,
    )
    private val stateMachine = PostActionStateMachine(
        dataAccessService = dataAccessService,
        settingsService = settingsService,
        postProcessingPipeline = postProcessingPipeline,
        triggerPipeline = triggerPipeline,
        placeholderResolver = placeholderResolver,
        taskScheduler = object : PostActionTaskScheduler {
            override fun submitPostProcessing(postEntityId: Long) {
                taskFactory.submit(taskFactory.postProcessing(postEntityId, this@PostActionService))
            }

            override fun submitPostAction(postEntityId: Long) {
                taskFactory.submit(taskFactory.postAction(postEntityId, this@PostActionService))
            }
        },
        eventBus = eventBus,
        postMutationLock = postMutationLock,
    )

    fun onPostCompleted(postEntityId: Long) = stateMachine.onPostCompleted(postEntityId)

    fun processPost(postEntityId: Long) = stateMachine.processPost(postEntityId)

    fun reconcileArtifacts() = stateMachine.reconcileArtifacts()

    fun prepare(postEntityId: Long): PostActionEntity? = stateMachine.prepare(postEntityId)

    fun run(postEntityId: Long): Boolean = stateMachine.run(postEntityId)

    fun retry(postEntityId: Long): Boolean = stateMachine.retry(postEntityId)

    fun skip(postEntityId: Long) = stateMachine.skip(postEntityId)

    fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>) =
        stateMachine.updateCustomFields(postEntityId, customFields)

    fun recover() = stateMachine.recover()

    suspend fun execute(postEntityId: Long) = withContext(Dispatchers.IO) {
        stateMachine.execute(postEntityId)
    }
}
