package me.vripper.utilities

import io.github.bucket4j.Bandwidth
import io.github.bucket4j.Bucket
import io.github.bucket4j.BucketConfiguration
import io.github.bucket4j.TokensInheritanceStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import me.vripper.event.EventBus
import me.vripper.event.SettingsUpdateEvent
import me.vripper.services.SettingsService
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.time.Duration

internal object RequestLimit : KoinComponent {
    private val coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val settingsService: SettingsService by inject()
    private val eventBus: EventBus by inject()
    private val bucket: Bucket = Bucket.builder()
        .addLimit(requestLimitBandwidth(settingsService.settings.viperSettings.requestLimit))
        .build()

    init {
        coroutineScope.launch {
            eventBus.events.filterIsInstance(SettingsUpdateEvent::class).collectLatest { event ->
                replaceRequestLimitConfiguration(bucket, event.settings.viperSettings.requestLimit)
            }
        }
    }

    fun getPermit(tokens: Long) {
        bucket.asBlocking().consume(tokens)
    }
}

internal fun requestLimitBandwidth(requestLimit: Long): Bandwidth = Bandwidth.builder()
    .capacity(1)
    .refillGreedy(requestLimit, Duration.ofSeconds(1))
    .build()

internal fun replaceRequestLimitConfiguration(bucket: Bucket, requestLimit: Long) {
    bucket.replaceConfiguration(
        BucketConfiguration.builder()
            .addLimit(requestLimitBandwidth(requestLimit))
            .build(),
        TokensInheritanceStrategy.AS_IS,
    )
}
