package me.vripper.services.download

import me.vripper.entities.ImageEntity

/**
 * A unit of work in the materialized queue.
 *
 * [imageEntity] is the already-loaded row that the materializer read from the database.
 * It keeps the pure candidate-selection helper in [DownloadService] testable independently
 * from the coordinator. The live coordinator schedules directly from its authoritative
 * [PostEntry] image states instead of constructing these elements on the hot path.
 */
internal data class ImageQueueElement(
    val imageEntityId: Long,
    val postEntityId: Long,
    val host: Byte,
    val imageEntity: ImageEntity? = null,
)
