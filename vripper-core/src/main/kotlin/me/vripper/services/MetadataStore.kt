package me.vripper.services

import me.vripper.data.repositories.MetadataRepository
import me.vripper.entities.CustomField
import me.vripper.entities.MetadataEntity
import me.vripper.event.EventBus
import me.vripper.event.MetadataUpdateEvent
import me.vripper.utilities.LoggerDelegate
import java.util.Optional

internal class MetadataStore(
    private val database: DatabaseExecutor,
    private val metadataRepository: MetadataRepository,
    private val eventBus: EventBus,
) {
    private val log by LoggerDelegate()

    fun saveMetadata(metadataEntity: MetadataEntity) {
        database.writeTransaction { metadataRepository.save(metadataEntity) }
        log.debug(
            "[{}] Publishing event: MetadataUpdateEvent for post {}",
            System.currentTimeMillis(),
            metadataEntity.postIdRef
        )
        eventBus.publishEvent(MetadataUpdateEvent(metadataEntity))
    }

    suspend fun saveMetadataAsync(metadataEntity: MetadataEntity) {
        database.writeTransactionAsync { metadataRepository.save(metadataEntity) }
        log.debug(
            "[{}] Publishing event: MetadataUpdateEvent for post {}",
            System.currentTimeMillis(),
            metadataEntity.postIdRef
        )
        eventBus.publishEvent(MetadataUpdateEvent(metadataEntity))
    }

    fun findMetadataByPostEntityId(postEntityId: Long): Optional<MetadataEntity> {
        return database.readTransaction { metadataRepository.findByPostEntityId(postEntityId) }
    }

    suspend fun findMetadataByPostEntityIdAsync(postEntityId: Long): Optional<MetadataEntity> {
        return database.dbQuery { metadataRepository.findByPostEntityId(postEntityId) }
    }

    fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>): MetadataEntity {
        val metadata = database.writeTransaction {
            val existing = metadataRepository.findByPostEntityId(postEntityId).orElse(null)
            val data = existing?.data?.copy(customFields = customFields)
                ?: MetadataEntity.Data(emptyList(), customFields)
            metadataRepository.save(MetadataEntity(postEntityId, data))
        }
        eventBus.publishEvent(MetadataUpdateEvent(metadata))
        return metadata
    }
}
