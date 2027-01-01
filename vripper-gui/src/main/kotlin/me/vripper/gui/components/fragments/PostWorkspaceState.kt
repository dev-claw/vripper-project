package me.vripper.gui.components.fragments

import javafx.beans.property.ObjectProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.collections.FXCollections
import javafx.collections.ObservableList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filter
import me.vripper.endpoint.EndpointResult
import me.vripper.entities.Status
import me.vripper.gui.controller.ImageController
import me.vripper.gui.controller.PostController
import me.vripper.gui.fx.runLater
import me.vripper.gui.model.ImageModel
import me.vripper.gui.model.PostModel
import me.vripper.model.Post
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared state for a single Post window: the post itself and its images,
 * kept live-updated from the endpoint. Owned by the workspace fragment; all
 * mutation of the observable models happens on the FX thread.
 */
class PostWorkspaceState(
    val postEntityId: Long,
    private val imageController: ImageController,
    private val postController: PostController,
    initialIndex: Int = 0,
) {

    val images: ObservableList<ImageModel> = FXCollections.observableArrayList()
    val selectedIndex = SimpleIntegerProperty(initialIndex.coerceAtLeast(0))
    val postModel: ObjectProperty<PostModel> = SimpleObjectProperty()

    private val imagesById = ConcurrentHashMap<Long, ImageModel>()
    private val imageListeners = mutableListOf<(ImageModel) -> Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableListOf<Job>()

    fun imageById(id: Long): ImageModel? = imagesById[id]

    /** Registers a callback invoked on the FX thread after a model is loaded or updated. */
    fun addImageListener(listener: (ImageModel) -> Unit) {
        if (listener !in imageListeners) imageListeners += listener
    }

    fun removeImageListener(listener: (ImageModel) -> Unit) {
        imageListeners -= listener
    }

    private fun notifyImageUpdated(model: ImageModel) {
        imageListeners.toList().forEach { it(model) }
    }

    fun start() {
        var pendingPostUpdate: Post? = null

        fun applyPostUpdate(model: PostModel, post: Post) {
            model.apply {
                status = post.status.stringValue.lowercase().replaceFirstChar { it.uppercase() }
                progressCount = postController.progressCount(post.total, post.done, post.downloaded)
                done = post.done
                total = post.total
                progress = postController.progress(post.total, post.done)
                path = post.getDownloadFolder()
                folderName = post.folderName
                prefixId = post.prefixId
            }
        }

        jobs += scope.launch {
            val result = imageController.findImages(postEntityId)
            if (result is EndpointResult.Failure) return@launch
            val list = (result as EndpointResult.Success).value
            runLater {
                imagesById.clear()
                list.forEach { imagesById[it.id] = it }
                images.setAll(list)
                selectedIndex.set(selectedIndex.get().coerceIn(0, (images.size - 1).coerceAtLeast(0)))
                list.forEach(::notifyImageUpdated)
            }
        }

        jobs += scope.launch {
            imageController.onUpdateImages(postEntityId).collect { image ->
                runLater {
                    val model = imagesById[image.id] ?: return@runLater
                    model.size = image.size
                    model.status = image.status.name
                    model.filename = image.filename
                    model.downloaded = image.downloaded
                    model.progress = imageController.progress(image.size, image.downloaded)
                    notifyImageUpdated(model)
                }
            }
        }

        jobs += scope.launch {
            imageController.onStopped().collect {
                runLater {
                    images.forEach { model ->
                        if (model.status != Status.FINISHED.name) {
                            val previous = model.status
                            model.status = Status.STOPPED.name
                            if (model.status != previous) notifyImageUpdated(model)
                        }
                    }
                }
            }
        }

        jobs += scope.launch {
            val model = runCatching { postController.find(postEntityId) }.getOrNull()
            runLater {
                // A live update may have installed a fresher model already.
                if (model != null && postModel.get() == null) {
                    model.order = postController.queueRanks.value.rankOf(postEntityId) ?: -1L
                    postModel.set(model)
                    pendingPostUpdate?.let { post ->
                        applyPostUpdate(model, post)
                        pendingPostUpdate = null
                    }
                }
            }
        }

        jobs += scope.launch {
            postController.postStateUpdates.collect { update ->
                val post = update.upserts.firstOrNull { it.id == postEntityId } ?: return@collect
                runLater {
                    val model = postModel.get()
                    if (model == null) {
                        // The initial fetch has not landed yet: remember the
                        // latest snapshot and apply it once the full model
                        // (including metadata) is available.
                        pendingPostUpdate = post
                        return@runLater
                    }
                    applyPostUpdate(model, post)
                }
            }
        }

        jobs += scope.launch {
            postController.updatePostActionsFlow
                .filter { it.postIdRef == postEntityId && it.type == me.vripper.entities.PostActionType.TRIGGER }
                .collect { action ->
                runLater {
                    postModel.get()?.apply {
                        actionState = action.state.name
                        actionError = action.lastError
                        missingFields = FXCollections.observableArrayList(action.missingFields)
                    }
                }
            }
        }

        jobs += scope.launch {
            postController.queueRanks.collect { ranks ->
                val rank = ranks.rankOf(postEntityId) ?: -1L
                runLater { postModel.get()?.order = rank }
            }
        }

        jobs += scope.launch {
            postController.updateMetadataFlow.filter { it.postIdRef == postEntityId }.collect { metadata ->
                runLater {
                    postModel.get()?.apply {
                        altTitles = FXCollections.observableArrayList(metadata.data.resolvedNames)
                        customFields = FXCollections.observableArrayList(metadata.data.customFields)
                    }
                }
            }
        }
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        imageListeners.clear()
        scope.cancel()
    }
}
