package me.vripper.exception

import java.time.Duration

class RateLimitedException(val retryAfter: Duration? = null) :
    Exception("HTTP 429" + (retryAfter?.let { " (Retry-After: ${it.toMillis()} ms)" } ?: ""))
