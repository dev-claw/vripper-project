package me.vripper.services

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.vripper.data.repositories.SubscriptionRepository
import me.vripper.entities.SubscriptionEntity
import me.vripper.event.EventBus
import me.vripper.event.SubscriptionChangeEvent
import me.vripper.model.StateChange
import me.vripper.model.StateChangeType
import me.vripper.model.StateSnapshot
import me.vripper.utilities.LoggerDelegate
import java.util.Optional

internal class SubscriptionStore(
    private val database: DatabaseExecutor,
    private val subscriptionRepository: SubscriptionRepository,
    private val eventBus: EventBus,
) {
    private val log by LoggerDelegate()
    private val stream = StateStream<SubscriptionEntity>(eventBus) { SubscriptionChangeEvent(it) }

    fun saveSubscription(subscriptionEntity: SubscriptionEntity) {
        stream.mutate {
            val saved = database.writeTransaction { subscriptionRepository.save(subscriptionEntity) }
            log.debug("[{}] Publishing subscription upsert for thread {}", System.currentTimeMillis(), saved.threadId)
            StateChange(0, saved.threadId, StateChangeType.UPSERT, saved)
        }
    }

    suspend fun saveSubscriptionAsync(subscriptionEntity: SubscriptionEntity) =
        withContext(Dispatchers.IO) { saveSubscription(subscriptionEntity) }

    fun updateSubscription(subscriptionEntity: SubscriptionEntity) {
        stream.mutate {
            val affected = database.writeTransaction { subscriptionRepository.update(subscriptionEntity) }
            if (affected == 0) return@mutate null
            log.debug("[{}] Publishing subscription upsert for thread {}", System.currentTimeMillis(), subscriptionEntity.threadId)
            StateChange(0, subscriptionEntity.threadId, StateChangeType.UPSERT, subscriptionEntity)
        }
    }

    suspend fun updateSubscriptionAsync(subscriptionEntity: SubscriptionEntity) =
        withContext(Dispatchers.IO) { updateSubscription(subscriptionEntity) }

    suspend fun removeSubscriptionAsync(threadId: Long) {
        withContext(Dispatchers.IO) {
            stream.mutate {
                val affected = database.writeTransaction { subscriptionRepository.deleteByThreadId(threadId) }
                if (affected == 0) return@mutate null
                log.debug("[{}] Publishing subscription delete for thread {}", System.currentTimeMillis(), threadId)
                StateChange<SubscriptionEntity>(0, threadId, StateChangeType.DELETED)
            }
        }
    }

    suspend fun clearSubscriptionsAsync() {
        withContext(Dispatchers.IO) {
            stream.mutate {
                database.writeTransaction { subscriptionRepository.deleteAll() }
                log.debug("[{}] Publishing subscription clear", System.currentTimeMillis())
                StateChange<SubscriptionEntity>(0, 0, StateChangeType.CLEARED)
            }
        }
    }

    suspend fun createSnapshotAsync(): StateSnapshot<SubscriptionEntity> = withContext(Dispatchers.IO) {
        stream.snapshot { database.readTransaction { subscriptionRepository.findAll() } }
    }

    suspend fun findAllSubscriptionsAsync(): List<SubscriptionEntity> = createSnapshotAsync().items

    suspend fun findSubscriptionByThreadIdAsync(threadId: Long): Optional<SubscriptionEntity> {
        return database.dbQuery { subscriptionRepository.findByThreadId(threadId) }
    }
}
