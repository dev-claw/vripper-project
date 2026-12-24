package me.vripper.utilities

import io.github.bucket4j.Bucket
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RequestLimitTest {

    @Test
    fun `starts with capacity for only one request`() {
        val bucket = Bucket.builder()
            .addLimit(requestLimitBandwidth(2))
            .build()

        assertEquals(1, bucket.availableTokens)
        assertTrue(bucket.tryConsume(1))
        assertFalse(bucket.tryConsume(1))
    }

    @Test
    fun `settings updates preserve a consumed permit`() {
        val bucket = Bucket.builder()
            .addLimit(requestLimitBandwidth(2))
            .build()
        assertTrue(bucket.tryConsume(1))

        replaceRequestLimitConfiguration(bucket, 5)

        assertFalse(bucket.tryConsume(1))
    }
}