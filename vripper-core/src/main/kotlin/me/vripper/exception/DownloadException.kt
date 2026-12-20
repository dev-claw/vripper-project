package me.vripper.exception

open class DownloadException : Exception {
    constructor(message: String?) : super(message)
    constructor(e: Throwable?) : super(e)
}

/** HTTP 429. [retryAfterSeconds] is the server's Retry-After delay (seconds form) if present. */
class TooManyRequestsException(val retryAfterSeconds: Long?) :
    DownloadException("Server returned code 429" + (retryAfterSeconds?.let { " (Retry-After: ${it}s)" } ?: "")) {

    companion object {
        /** Parses the seconds form of Retry-After. The HTTP-date form and invalid values give null. */
        fun parseRetryAfter(value: String?): Long? =
            value?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toLongOrNull()
    }
}
