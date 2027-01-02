package me.vripper.gui.utils

import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.layout.HBox
import javafx.stage.Popup
import javafx.stage.Stage
import kotlinx.coroutines.*
import me.vripper.gui.fx.runLater
import me.vripper.gui.model.PostModel
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicLong

class Preview(val owner: Stage) {

    private var hBox: HBox = HBox().apply { spacing = 5.0; alignment = Pos.BOTTOM_CENTER }
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val previewPopup = Popup().apply {
        content.add(hBox)
    }

    private val jobs = mutableListOf<Job>()

    /**
     * Incremented on every display/cleanup. Async image loads capture the
     * generation of the request they belong to and discard their UI update if
     * a newer request or a cleanup has happened in the meantime.
     */
    private val generation = AtomicLong(0)


    fun display(cacheKey: String, images: List<String>) {
        cleanup()
        val requestGeneration = generation.get()
        val previews = images.filter { it.isNotBlank() }.distinct().take(MAX_PREVIEWS)
        if (previews.isEmpty()) return
        previewPopup.show(owner)
        val indexedResults = mutableMapOf<ImageView, Int>()
        previews.forEachIndexed { index, url ->
            val job = coroutineScope.launch(start = CoroutineStart.LAZY) {
                val imageView = previewLoading(cacheKey, url) ?: return@launch
                runLater {
                    if (generation.get() != requestGeneration) return@runLater
                    indexedResults[imageView] = index
                    hBox.children.add(imageView)
                    hBox.children.sortWith { o1, o2 ->
                        val index1 = indexedResults[o1] ?: 0
                        val index2 = indexedResults[o2] ?: 0
                        index1.compareTo(index2)
                    }
                }
            }
            synchronized(this) {
                if (generation.get() != requestGeneration) {
                    job.cancel()
                } else {
                    jobs.add(job)
                    job.start()
                }
            }
        }
    }

    fun cleanup() {
        synchronized(this) {
            generation.incrementAndGet()
            jobs.forEach { it.cancel() }
            jobs.clear()
        }
        previewPopup.hide()
        hBox.children.clear()
    }

    fun destroy() {
        cleanup()
        coroutineScope.cancel()
    }

    private suspend fun previewLoading(cacheKey: String, url: String): ImageView? {
        return try {
            ByteArrayInputStream(ImageCacheManager.loadPreview(cacheKey, url)).use {
                ImageView(Image(it)).apply {
                    isPreserveRatio = true

                    fitWidth = if (image.width > 200.0) {
                        200.0
                    } else {
                        image.width
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private companion object {
        const val MAX_PREVIEWS = 4
    }
}

/**
 * Shows a hover preview when the pointer is over [this] node only. The caller
 * decides which part of a row or tile counts as the preview area.
 */
fun Node.showPreviewOnHover(
    preview: Preview,
    enabledProvider: () -> Boolean = { true },
    sourceProvider: () -> Pair<String, List<String>>?,
) {
    setOnMouseEntered { event ->
        preview.cleanup()
        if (!enabledProvider()) return@setOnMouseEntered
        val (cacheKey, images) = sourceProvider() ?: return@setOnMouseEntered
        val previews = images.filter { it.isNotBlank() }.distinct().take(4)
        if (previews.isEmpty()) return@setOnMouseEntered
        preview.previewPopup.apply {
            x = event.screenX + 20
            y = event.screenY + 10
        }
        preview.display(cacheKey, previews)
    }
    setOnMouseMoved { event ->
        if (!enabledProvider()) return@setOnMouseMoved
        preview.previewPopup.apply {
            x = event.screenX + 20
            y = event.screenY + 10
        }
    }
    setOnMouseExited { preview.cleanup() }
}

/**
 * Lazy hover preview for post tiles and rows. Previews are loaded only when the
 * pointer enters the preview area.
 */
fun Node.showPostPreviewOnHover(
    preview: Preview,
    scope: CoroutineScope,
    enabledProvider: () -> Boolean = { true },
    loadPreviews: suspend (Long) -> List<String>,
    postProvider: () -> PostModel?,
    onPreviewsLoaded: (Long, List<String>) -> Unit = { _, _ -> },
) {
    var previewJob: Job? = null
    var requestToken = 0L
    fun cancelPreview() {
        requestToken++
        previewJob?.cancel()
        previewJob = null
    }

    setOnMouseEntered { event ->
        if (!enabledProvider()) return@setOnMouseEntered
        val post = postProvider() ?: return@setOnMouseEntered
        cancelPreview()
        preview.cleanup()
        val token = requestToken
        val screenX = event.screenX
        val screenY = event.screenY
        val cached = post.previewList.filter { it.isNotBlank() }.distinct().take(4)
        if (cached.isNotEmpty()) {
            preview.previewPopup.apply {
                x = screenX + 20
                y = screenY + 10
            }
            preview.display(post.id.toString(), cached)
            return@setOnMouseEntered
        }
        previewJob = scope.launch {
            val previews = loadPreviews(post.id).filter { it.isNotBlank() }.distinct().take(4)
            if (previews.isEmpty()) return@launch
            runLater {
                if (token == requestToken) {
                    onPreviewsLoaded(post.id, previews)
                    preview.previewPopup.apply {
                        x = screenX + 20
                        y = screenY + 10
                    }
                    preview.display(post.id.toString(), previews)
                }
            }
        }
    }
    setOnMouseMoved { event ->
        if (!enabledProvider()) return@setOnMouseMoved
        preview.previewPopup.apply {
            x = event.screenX + 20
            y = event.screenY + 10
        }
    }
    setOnMouseExited {
        cancelPreview()
        preview.cleanup()
    }
}
