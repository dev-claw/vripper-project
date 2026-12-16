package me.vripper.data.repositories

import me.vripper.entities.ImageEntity
import java.util.*

internal interface ImageRepository {
    fun save(imageEntity: ImageEntity): ImageEntity
    fun save(imageEntityList: List<ImageEntity>)
    fun deleteAllByPostEntityId(postEntityId: Long)
    fun findByPostEntityId(postEntityId: Long): List<ImageEntity>
    fun findAll(): List<ImageEntity>

    /** First [limitPerPost] non-blank thumbnail URLs of every post, keyed by post entity id, in image id order. */
    fun findPreviewThumbUrls(limitPerPost: Int): Map<Long, List<String>>
    fun countError(): Int
    fun countByPostEntityIdAndIsError(postEntityId: Long): Int
    fun findByPostEntityIdAndIsNotCompleted(postEntityId: Long): List<ImageEntity>
    fun findByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>): List<ImageEntity>
    fun stopByPostEntityIdAndIsNotCompleted(postEntityId: Long): Int
    fun stopByPostEntityIdAndIsNotCompleted(): Int
    fun findByPostEntityIdAndIsError(postEntityId: Long): List<ImageEntity>
    fun findById(id: Long): Optional<ImageEntity>
    fun update(imageEntity: ImageEntity)
    fun update(imageEntities: List<ImageEntity>)
    fun deleteAllByPostEntityId(postEntityIds: List<Long>)
}