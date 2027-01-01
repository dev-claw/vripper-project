package me.vripper.gui.controller

import me.vripper.entities.ImageEntity
import me.vripper.entities.Status
import me.vripper.gui.components.fragments.BytesImageSource
import me.vripper.gui.components.fragments.ImageSource
import me.vripper.gui.model.ImageModel
import me.vripper.endpoint.EndpointResult
import me.vripper.endpoint.map
import me.vripper.gui.utils.EndpointGateway
import me.vripper.gui.utils.ErrorReporting
import me.vripper.gui.utils.AppEndpointManager
import me.vripper.gui.utils.AppEndpointManager.localAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.remoteAppEndpointService
import me.vripper.gui.utils.ChannelFlowBuilder
import me.vripper.model.DownloadRequest
import me.vripper.model.Image
import me.vripper.gui.fx.Controller

class ImageController : Controller() {

    suspend fun findImages(postEntityId: Long): EndpointResult<List<ImageModel>> {
        return EndpointGateway.call("images.find", ErrorReporting.NONE) {
            findImagesByPostEntityId(postEntityId).map(::mapper)
        }
    }

    private fun mapper(it: Image): ImageModel {
        return ImageModel(
            it.id,
            it.index + 1,
            it.url,
            progress(it.size, it.downloaded),
            it.status.name,
            it.size,
            it.downloaded,
            it.filename,
            it.thumbUrl,
            it.postEntityId
        )
    }

    fun progress(size: Long, downloaded: Long): Double {
        return if (downloaded == 0L && size == 0L) {
            0.0
        } else {
            downloaded.toDouble() / size
        }
    }

    fun onUpdateImages(postId: Long) = ChannelFlowBuilder.build(
        { localAppEndpointService.onUpdateImagesByPostEntityId(postId) },
        { remoteAppEndpointService.onUpdateImagesByPostEntityId(postId) },
        "images.update",
    )

    fun onStopped() = ChannelFlowBuilder.build(
        localAppEndpointService::onStopped,
        remoteAppEndpointService::onStopped,
        "images.stopped",
    )

    suspend fun getImageSources(item: ImageModel): EndpointResult<Map<ImageEntity, ImageSource>> {
        return EndpointGateway.call("images.find", ErrorReporting.NONE) {
            findImagesByPostEntityId(item.postEntityId)
        }.map { imageEntities ->
            imageEntities.associateWith { imageEntity ->
                BytesImageSource(
                    imageEntity.id,
                    imageEntity.filename,
                    imageEntity.thumbUrl,
                    imageEntity.postEntityId,
                    imageEntity.status == Status.FINISHED
                ) {
                    AppEndpointManager.currentAppEndpointService().downloadImage(DownloadRequest(imageEntity.id))
                }
            }
        }
    }
}