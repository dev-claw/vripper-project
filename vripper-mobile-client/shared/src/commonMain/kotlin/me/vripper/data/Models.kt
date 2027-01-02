package me.vripper.data

import me.vripper.proto.ConnectionSettings as ProtoConnectionSettings
import me.vripper.proto.DownloadSettings as ProtoDownloadSettings
import me.vripper.proto.HostSettingsMap as ProtoHostSettingsMap
import me.vripper.proto.Image as ProtoImage
import me.vripper.proto.ImageChunk as ProtoImageChunk
import me.vripper.proto.Log as ProtoLog
import me.vripper.proto.Metadata as ProtoMetadata
import me.vripper.proto.Post as ProtoPost
import me.vripper.proto.PostChange as ProtoPostChange
import me.vripper.proto.PostState as ProtoPostState
import me.vripper.proto.PostSelection as ProtoPostSelection
import me.vripper.proto.QueueProgress as ProtoQueueProgress
import me.vripper.proto.QueueRanks as ProtoQueueRanks
import me.vripper.proto.QueueState as ProtoQueueState
import me.vripper.proto.Settings as ProtoSettings
import me.vripper.proto.SystemSettings as ProtoSystemSettings
import me.vripper.proto.SubscriptionChange as ProtoSubscriptionChange
import me.vripper.proto.SubscriptionState as ProtoSubscriptionState
import me.vripper.proto.SubscriptionStreamEvent as ProtoSubscriptionStreamEvent
import me.vripper.proto.Task as ProtoTask
import me.vripper.proto.TaskChange as ProtoTaskChange
import me.vripper.proto.TaskState as ProtoTaskState
import me.vripper.proto.TaskStreamEvent as ProtoTaskStreamEvent
import me.vripper.proto.Thread as ProtoThread
import me.vripper.proto.ThreadChange as ProtoThreadChange
import me.vripper.proto.ThreadState as ProtoThreadState
import me.vripper.proto.ThreadStreamEvent as ProtoThreadStreamEvent
import me.vripper.proto.ViperSettings as ProtoViperSettings

data class Post(
    val id: Long,
    val postId: Long,
    val threadId: Long,
    val title: String,
    val threadTitle: String,
    val forum: String,
    val prefixId: String = "",
    val url: String,
    val status: String,
    val done: Int,
    val total: Int,
    val size: Long,
    val downloaded: Long,
    val hosts: List<String>,
    val addedOn: String,
    val folderName: String,
    val downloadDirectory: String,
    val author: String,
    val resolvedNames: List<String>,
    val revision: Long = 0,
) {
    val progress: Float
        get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)

    val isFinished: Boolean
        get() = status.equals("FINISHED", ignoreCase = true)

    val isRunning: Boolean
        get() = status.equals("RUNNING", ignoreCase = true)
}

data class PostMetadata(
    val postId: Long,
    val resolvedNames: List<String>,
)

data class PostChange(
    val revision: Long = 0,
    val postEntityId: Long = 0,
    val deleted: Boolean = false,
    val post: Post? = null,
)

data class PostState(
    val revision: Long = 0,
    val posts: List<Post> = emptyList(),
)

enum class StateChangeType {
    UPSERT,
    DELETED,
    CLEARED,
}

data class StateSnapshot<T>(
    val revision: Long = 0,
    val items: List<T> = emptyList(),
)

data class StateChange<T>(
    val revision: Long = 0,
    val id: Long = 0,
    val type: StateChangeType = StateChangeType.UPSERT,
    val item: T? = null,
)

sealed interface StateStreamEvent<out T> {
    data class Snapshot<T>(val snapshot: StateSnapshot<T>) : StateStreamEvent<T>
    data class Change<T>(val change: StateChange<T>) : StateStreamEvent<T>
}

data class QueueProgress(
    val running: Int = 0,
    val remaining: Int = 0,
)

data class QueueRanks(
    val postEntityIds: List<Long> = emptyList(),
) {
    fun rankOf(postId: Long): Long? {
        val index = postEntityIds.indexOf(postId)
        return if (index < 0) null else (index + 1).toLong()
    }
}

data class QueueState(
    val progress: QueueProgress = QueueProgress(),
    val ranks: QueueRanks = QueueRanks(),
) {
    val isEmpty: Boolean
        get() = progress.running == 0 && progress.remaining == 0
}

data class Image(
    val id: Long,
    val url: String,
    val thumbUrl: String,
    val host: Int,
    val index: Int,
    val postId: Long,
    val size: Long,
    val downloaded: Long,
    val status: String,
    val filename: String,
) {
    val progress: Float
        get() = if (size <= 0) 0f else (downloaded.toFloat() / size).coerceIn(0f, 1f)

    val displayName: String
        get() = filename.ifBlank {
            url.substringAfterLast('/').substringBefore('?').ifBlank { "Image ${index + 1}" }
        }
}

class RemoteImageChunk(
    val missing: Boolean,
    val offset: Long,
    val data: ByteArray,
    val isLast: Boolean,
)

data class ForumThread(
    val id: Long,
    val title: String,
    val link: String,
    val threadId: Long,
    val total: Int,
    val forum: String = "",
    val prefixId: String = "",
    val starter: String = "",
    val lastPost: String = "",
    val lastPoster: String = "",
    val replyCount: Int = 0,
    val views: Int = 0,
    val open: Boolean = true,
    val sticky: Boolean = false,
    val newestPostId: Long = 0,
)

data class ThreadSelection(
    val threadId: Long,
    val threadTitle: String,
    val postId: Long,
    val number: Int,
    val title: String,
    val imageCount: Int,
    val url: String,
    val hosts: String,
    val forum: String,
    val prefixId: String = "",
    val previews: List<String>,
    val author: String = "",
    val postDate: String = "",
    val edited: String = "",
)

data class ThreadPostRef(
    val threadId: Long,
    val postId: Long,
)

data class DownloadTask(
    val id: Long,
    val name: String,
    val category: String,
    val description: String,
    val status: String,
    val result: String,
    val createdAt: String,
    val updatedAt: String,
)

data class LogEntry(
    val uid: Long = 0,
    val sequence: Long,
    val timestamp: String,
    val threadName: String,
    val loggerName: String,
    val level: String,
    val message: String,
    val throwable: String,
)

data class ViperSettings(
    val login: Boolean = false,
    val username: String = "",
    val password: String = "",
    val thanks: Boolean = false,
    val host: String = "",
    val requestLimit: Long = 0,
    val fetchMetadata: Boolean = false,
    val watchSubscriptions: Boolean = false,
    val watchIntervalMinutes: Int = 15,
    val watchThreads: Boolean = false,
    val thanksThreshold: Int = 0,
)

data class DownloadSettings(
    val downloadPath: String = "",
    val autoStart: Boolean = false,
    val autoQueueThreshold: Int = 0,
    val forceOrder: Boolean = false,
    val forumSubDirectory: Boolean = false,
    val siteSubDirectory: Boolean = false,
    val threadSubLocation: Boolean = false,
    val clearCompleted: Boolean = false,
    val appendPostId: Boolean = false,
    val lowercaseExtensions: Boolean = false,
)

enum class ProxyType {
    NONE, SOCKS5, HTTP, HTTPS
}

data class ConnectionSettings(
    val maxConcurrentPerHost: Int = 0,
    val maxGlobalConcurrent: Int = 0,
    val timeout: Int = 0,
    val maxAttempts: Int = 0,
    val proxyType: ProxyType = ProxyType.NONE,
    val proxyHost: String = "",
    val proxyPort: Int = 1080,
)

data class SystemSettings(
    val tempPath: String = "",
    val enableClipboardMonitoring: Boolean = false,
    val clipboardPollingRate: Int = 0,
    val maxEventLog: Int = 1000,
)

data class Settings(
    val viper: ViperSettings = ViperSettings(),
    val download: DownloadSettings = DownloadSettings(),
    val connection: ConnectionSettings = ConnectionSettings(),
    val system: SystemSettings = SystemSettings(),
    val hostSettings: Map<String, Map<String, String>> = emptyMap(),
)

enum class MovePosition {
    UP,
    DOWN,
    TOP,
    BOTTOM,
}

fun ProtoPost.toDomain(): Post = Post(
    id = id,
    postId = postId,
    threadId = threadId,
    title = postTitle,
    threadTitle = threadTitle,
    forum = forum,
    prefixId = prefixId,
    url = url,
    status = status,
    done = done,
    total = total,
    size = size,
    downloaded = downloaded,
    hosts = hosts,
    addedOn = addedOn,
    folderName = folderName,
    downloadDirectory = downloadDirectory,
    author = author,
    resolvedNames = resolvedNames,
    revision = revision,
)

fun ProtoPostChange.toDomain(): PostChange = PostChange(
    revision = revision,
    postEntityId = postEntityId,
    deleted = deleted,
    post = post?.toDomain(),
)

fun ProtoPostState.toDomain(): PostState = PostState(
    revision = revision,
    posts = posts.map { it.toDomain() },
)

private fun me.vripper.proto.StateChangeType.toDomain(): StateChangeType = when (this) {
    me.vripper.proto.StateChangeType.UPSERT -> StateChangeType.UPSERT
    me.vripper.proto.StateChangeType.DELETED -> StateChangeType.DELETED
    me.vripper.proto.StateChangeType.CLEARED -> StateChangeType.CLEARED
}

fun ProtoThreadState.toDomain(): StateSnapshot<ForumThread> =
    StateSnapshot(revision = revision, items = threads.map { it.toDomain() })

fun ProtoThreadChange.toDomain(): StateChange<ForumThread> =
    StateChange(revision = revision, id = id, type = type.toDomain(), item = thread?.toDomain())

fun ProtoThreadStreamEvent.toDomain(): StateStreamEvent<ForumThread> {
    snapshot?.let { return StateStreamEvent.Snapshot(it.toDomain()) }
    change?.let { return StateStreamEvent.Change(it.toDomain()) }
    error("Empty thread stream event")
}

fun ProtoSubscriptionState.toDomain(): StateSnapshot<ForumThread> =
    StateSnapshot(revision = revision, items = subscriptions.map { it.toDomain() })

fun ProtoSubscriptionChange.toDomain(): StateChange<ForumThread> =
    StateChange(revision = revision, id = id, type = type.toDomain(), item = subscription?.toDomain())

fun ProtoSubscriptionStreamEvent.toDomain(): StateStreamEvent<ForumThread> {
    snapshot?.let { return StateStreamEvent.Snapshot(it.toDomain()) }
    change?.let { return StateStreamEvent.Change(it.toDomain()) }
    error("Empty subscription stream event")
}

fun ProtoTaskState.toDomain(): StateSnapshot<DownloadTask> =
    StateSnapshot(revision = revision, items = tasks.map { it.toDomain() })

fun ProtoTaskChange.toDomain(): StateChange<DownloadTask> =
    StateChange(revision = revision, id = id, type = type.toDomain(), item = task?.toDomain())

fun ProtoTaskStreamEvent.toDomain(): StateStreamEvent<DownloadTask> {
    snapshot?.let { return StateStreamEvent.Snapshot(it.toDomain()) }
    change?.let { return StateStreamEvent.Change(it.toDomain()) }
    error("Empty task stream event")
}

fun ProtoQueueProgress.toDomain(): QueueProgress = QueueProgress(
    running = running,
    remaining = remaining,
)

fun ProtoQueueRanks.toDomain(): QueueRanks = QueueRanks(postEntityIds = postEntityIds)

fun ProtoQueueState.toDomain(): QueueState = QueueState(
    progress = progress?.toDomain() ?: QueueProgress(),
    ranks = ranks?.toDomain() ?: QueueRanks(),
)

fun ProtoMetadata.toDomain(): PostMetadata = PostMetadata(
    postId = postId,
    resolvedNames = resolvedNames,
)

fun ProtoImage.toDomain(): Image = Image(
    id = id,
    url = url,
    thumbUrl = thumbUrl,
    host = host,
    index = index,
    postId = postIdRef,
    size = size,
    downloaded = downloaded,
    status = status,
    filename = filename,
)

fun ProtoImageChunk.toDomain(): RemoteImageChunk = RemoteImageChunk(
    missing = missing,
    offset = offset,
    data = data_.toByteArray(),
    isLast = isLast,
)

fun ProtoThread.toDomain(): ForumThread = ForumThread(
    id = id,
    title = title,
    link = link,
    threadId = threadId,
    total = total,
    forum = forum,
    prefixId = prefixId,
    starter = starter,
    lastPost = lastPost,
    lastPoster = lastPoster,
    replyCount = replyCount,
    views = views,
    open = threadOpen,
    sticky = sticky,
    newestPostId = newestPostId,
)

fun ProtoPostSelection.toDomain(): ThreadSelection = ThreadSelection(
    threadId = threadId,
    threadTitle = threadTitle,
    postId = postId,
    number = number,
    title = title,
    imageCount = imageCount,
    url = url,
    hosts = hosts,
    forum = forum,
    prefixId = prefixId,
    previews = previews,
    author = author,
    postDate = postDate,
    edited = edited,
)

fun ProtoTask.toDomain(): DownloadTask = DownloadTask(
    id = id,
    name = name,
    category = category,
    description = description,
    status = status,
    result = result,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun ProtoLog.toDomain(): LogEntry = LogEntry(
    sequence = sequence,
    timestamp = timestamp,
    threadName = threadName,
    loggerName = loggerName,
    level = levelString,
    message = formattedMessage,
    throwable = throwable,
)

fun ProtoSettings.toDomain(): Settings = Settings(
    viper = viperSettings?.toDomain() ?: ViperSettings(),
    download = downloadSettings?.toDomain() ?: DownloadSettings(),
    connection = connectionSettings?.toDomain() ?: ConnectionSettings(),
    system = systemSettings?.toDomain() ?: SystemSettings(),
    hostSettings = hostSettings.mapValues { (_, value) -> value.settings },
)

fun ProtoViperSettings.toDomain(): ViperSettings = ViperSettings(
    login = login,
    username = username,
    password = password,
    thanks = thanks,
    host = host,
    requestLimit = requestLimit,
    fetchMetadata = fetchMetadata,
    watchSubscriptions = watchSubscriptions,
    watchIntervalMinutes = watchIntervalMinutes,
    watchThreads = watchThreads,
    thanksThreshold = thanksThreshold,
)

fun ProtoDownloadSettings.toDomain(): DownloadSettings = DownloadSettings(
    downloadPath = downloadPath,
    autoStart = autoStart,
    autoQueueThreshold = autoQueueThreshold,
    forceOrder = forceOrder,
    forumSubDirectory = forumSubDirectory,
    siteSubDirectory = siteSubDirectory,
    threadSubLocation = threadSubLocation,
    clearCompleted = clearCompleted,
    appendPostId = appendPostId,
    lowercaseExtensions = lowercaseExtensions,
)

fun ProtoConnectionSettings.toDomain(): ConnectionSettings = ConnectionSettings(
    maxConcurrentPerHost = maxConcurrentPerHost,
    maxGlobalConcurrent = maxGlobalConcurrent,
    timeout = timeout,
    maxAttempts = maxAttempts,
    proxyType = ProxyType.entries.firstOrNull { it.name == proxyType } ?: ProxyType.NONE,
    proxyHost = proxyHost,
    proxyPort = proxyPort.takeIf { it > 0 } ?: 1080,
)

fun ProtoSystemSettings.toDomain(): SystemSettings = SystemSettings(
    tempPath = tempPath,
    enableClipboardMonitoring = enableClipboardMonitoring,
    clipboardPollingRate = clipboardPollingRate,
    maxEventLog = maxEventLog,
)

fun Settings.toProto(): ProtoSettings = ProtoSettings(
    viperSettings = viper.toProto(),
    downloadSettings = download.toProto(),
    connectionSettings = connection.toProto(),
    systemSettings = system.toProto(),
    hostSettings = hostSettings.mapValues { (_, values) ->
        ProtoHostSettingsMap(settings = values)
    },
)

fun ViperSettings.toProto(): ProtoViperSettings = ProtoViperSettings(
    login = login,
    username = username,
    password = password,
    thanks = thanks,
    host = host,
    requestLimit = requestLimit,
    fetchMetadata = fetchMetadata,
    watchSubscriptions = watchSubscriptions,
    watchIntervalMinutes = watchIntervalMinutes,
    watchThreads = watchThreads,
    thanksThreshold = thanksThreshold,
)

fun DownloadSettings.toProto(): ProtoDownloadSettings = ProtoDownloadSettings(
    downloadPath = downloadPath,
    autoStart = autoStart,
    autoQueueThreshold = autoQueueThreshold,
    forceOrder = forceOrder,
    forumSubDirectory = forumSubDirectory,
    siteSubDirectory = siteSubDirectory,
    threadSubLocation = threadSubLocation,
    clearCompleted = clearCompleted,
    appendPostId = appendPostId,
    lowercaseExtensions = lowercaseExtensions,
)

fun ConnectionSettings.toProto(): ProtoConnectionSettings = ProtoConnectionSettings(
    maxConcurrentPerHost = maxConcurrentPerHost,
    maxGlobalConcurrent = maxGlobalConcurrent,
    timeout = timeout,
    maxAttempts = maxAttempts,
    proxyType = proxyType.name,
    proxyHost = proxyHost,
    proxyPort = proxyPort,
)

fun SystemSettings.toProto(): ProtoSystemSettings = ProtoSystemSettings(
    tempPath = tempPath,
    enableClipboardMonitoring = enableClipboardMonitoring,
    clipboardPollingRate = clipboardPollingRate,
    maxEventLog = maxEventLog,
)
