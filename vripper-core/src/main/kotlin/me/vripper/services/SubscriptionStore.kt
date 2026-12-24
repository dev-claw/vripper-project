package me.vripper.services

import me.vripper.data.repositories.SubscriptionRepository
import me.vripper.entities.SubscriptionEntity
import me.vripper.event.EventBus
import me.vripper.event.SubscriptionClearEvent
import me.vripper.event.SubscriptionCreateEvent
import me.vripper.event.SubscriptionDeleteEvent
import me.vripper.event.SubscriptionUpdateEvent
import me.vripper.utilities.LoggerDelegate
import java.util.Optional

internal class SubscriptionStore(
    private val database: DatabaseExecutor,
    private val subscriptionRepository: SubscriptionRepository,
    private val eventBus: EventBus,
) {
    private val log by LoggerDelegate()

    fun saveSubscription(subscriptionEntity: SubscriptionEntity) {
        val saved = database.writeTransaction { subscriptionRepository.save(subscriptionEntity) }
        log.debug("[{}] Publishing event: SubscriptionCreateEvent for thread {}", System.currentTimeMillis(), saved.threadId)
        eventBus.publishEvent(SubscriptionCreateEvent(saved))
    }

    suspend fun saveSubscriptionAsync(subscriptionEntity: SubscriptionEntity) {
        val saved = database.writeTransactionAsync { subscriptionRepository.save(subscriptionEntity) }
        log.debug("[{}] Publishing event: SubscriptionCreateEvent for thread {}", System.currentTimeMillis(), saved.threadId)
        eventBus.publishEvent(SubscriptionCreateEvent(saved))
    }

    fun updateSubscription(subscriptionEntity: SubscriptionEntity) {
        database.writeTransaction { subscriptionRepository.update(subscriptionEntity) }
        log.debug("[{}] Publishing event: SubscriptionUpdateEvent for thread {}", System.currentTimeMillis(), subscriptionEntity.threadId)
        eventBus.publishEvent(SubscriptionUpdateEvent(subscriptionEntity))
    }

    suspend fun updateSubscriptionAsync(subscriptionEntity: SubscriptionEntity) {
        database.writeTransactionAsync { subscriptionRepository.update(subscriptionEntity) }
        log.debug("[{}] Publishing event: SubscriptionUpdateEvent for thread {}", System.currentTimeMillis(), subscriptionEntity.threadId)
        eventBus.publishEvent(SubscriptionUpdateEvent(subscriptionEntity))
    }

    suspend fun removeSubscriptionAsync(threadId: Long) {
        database.writeTransactionAsync { subscriptionRepository.deleteByThreadId(threadId) }
        log.debug("[{}] Publishing event: SubscriptionDeleteEvent for thread {}", System.currentTimeMillis(), threadId)
        eventBus.publishEvent(SubscriptionDeleteEvent(threadId))
    }

    suspend fun clearSubscriptionsAsync() {
        database.writeTransactionAsync { subscriptionRepository.deleteAll() }
        log.debug("[{}] Publishing event: SubscriptionClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(SubscriptionClearEvent())
    }

    suspend fun findAllSubscriptionsAsync(): List<SubscriptionEntity> {
        return database.dbQuery { subscriptionRepository.findAll() }
    }

    suspend fun findSubscriptionByThreadIdAsync(threadId: Long): Optional<SubscriptionEntity> {
        return database.dbQuery { subscriptionRepository.findByThreadId(threadId) }
    }
}
