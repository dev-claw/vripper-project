package me.vripper.services.download

import me.vripper.entities.ImageEntity

/**
 * A unit of work in the materialized queue.
 *
 * [imageEntity] is the already-loaded row that the materializer read from the database.
 * Carrying it through the queue avoids a database lookup for every accepted image while
 * the scheduler holds [SharedLock.downloadManagerLock]. Callers that only know the id can
 * leave it null and the queue will fall back to a lookup.
 */
internal data class ImageQueueElement(
    val imageEntityId: Long,
    val postEntityId: Long,
    val host: Byte,
    val imageEntity: ImageEntity? = null,
)
