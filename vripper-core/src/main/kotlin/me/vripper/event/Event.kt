package me.vripper.event

import me.vripper.entities.*
import me.vripper.model.DownloadSpeed
import me.vripper.model.ErrorCount
import me.vripper.model.QueueProgress
import me.vripper.model.QueueRanks
import me.vripper.model.Settings

/** Base type for every event published through [EventBus]. */
sealed interface VripperEvent

data class PostStateChange(
    val revision: Long,
    val postEntityId: Long,
    val deleted: Boolean = false,
    val postEntity: PostEntity? = null,
)

data class PostChangeEvent(val changes: List<PostStateChange>) : VripperEvent
data class ImageEvent(val imageEntities: List<ImageEntity>) : VripperEvent
data class ThreadCreateEvent(val threadEntity: ThreadEntity) : VripperEvent
data class ThreadUpdateEvent(val threadEntity: ThreadEntity) : VripperEvent
data class ThreadDeleteEvent(val threadId: Long) : VripperEvent
class ThreadClearEvent : VripperEvent
data class SubscriptionCreateEvent(val subscriptionEntity: SubscriptionEntity) : VripperEvent
data class SubscriptionUpdateEvent(val subscriptionEntity: SubscriptionEntity) : VripperEvent
data class SubscriptionDeleteEvent(val threadId: Long) : VripperEvent
class SubscriptionClearEvent : VripperEvent
data class ThreadNewPostsEvent(
    val threadId: Long,
    val title: String,
    val link: String,
    val newPosts: Int,
    val subscription: Boolean,
) : VripperEvent
data class VGUserLoginEvent(val username: String) : VripperEvent
data class DownloadSpeedEvent(val downloadSpeed: DownloadSpeed) : VripperEvent
data class QueueProgressEvent(val progress: QueueProgress) : VripperEvent
data class QueueRanksEvent(val ranks: QueueRanks) : VripperEvent
data class ErrorCountEvent(val errorCount: ErrorCount) : VripperEvent
data class SettingsUpdateEvent(val settings: Settings) : VripperEvent
data class MetadataUpdateEvent(val metadataEntity: MetadataEntity) : VripperEvent
data class LogCreateEvent(val logEntryEntity: LogEntryEntity) : VripperEvent
data class LoadingTasks(val loading: Boolean) : VripperEvent
data class TaskCreateEvent(val taskEntity: TaskEntity) : VripperEvent
data class TaskUpdateEvent(val taskEntity: TaskEntity) : VripperEvent
class TaskClearEvent : VripperEvent
data class TaskDismissEvent(val taskId: Long) : VripperEvent
data class StoppedEvent(val postIds: List<Long>) : VripperEvent {
    companion object {
        const val ALL_POSTS_ID = -1L
    }
}

class StoppedAllEvent : VripperEvent
data class PostCompletedEvent(val postEntityId: Long) : VripperEvent
data class PostActionUpdateEvent(val postActionEntity: PostActionEntity) : VripperEvent
