package me.vripper.web.restendpoints

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import me.vripper.model.DownloadRequest
import me.vripper.services.IAppEndpointService
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.io.ByteArrayOutputStream

@RestController
@RequestMapping("/api")
class ImageRestEndpoint : KoinComponent {

    private val appEndpointService: IAppEndpointService by inject(named("localAppEndpointService"))

    @GetMapping("/posts/{postId}/images/{imageId}")
    fun image(
        @PathVariable("postId") postId: Long,
        @PathVariable("imageId") imageId: Long,
    ): ResponseEntity<ByteArray> {
        val image = runBlocking { appEndpointService.findImagesByPostEntityId(postId) }
            .firstOrNull { it.id == imageId }
            ?: return ResponseEntity.notFound().build()
        val chunks = runBlocking { appEndpointService.downloadImage(DownloadRequest(imageId)).toList() }
        if (chunks.isEmpty() || chunks.any { it.missing }) {
            return ResponseEntity.notFound().build()
        }
        val output = ByteArrayOutputStream()
        chunks.forEach { output.write(it.data) }
        return ResponseEntity.ok()
            .contentType(mediaTypeFor(image.filename))
            .body(output.toByteArray())
    }

    private fun mediaTypeFor(filename: String): MediaType =
        when (filename.substringAfterLast('.', "").lowercase()) {
            "png" -> MediaType.IMAGE_PNG
            "gif" -> MediaType.IMAGE_GIF
            "bmp" -> MediaType("image", "bmp")
            "webp" -> MediaType("image", "webp")
            else -> MediaType.IMAGE_JPEG
        }
}
