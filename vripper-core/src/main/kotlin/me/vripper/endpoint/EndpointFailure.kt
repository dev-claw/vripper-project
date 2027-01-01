package me.vripper.endpoint

/**
 * Canonical, transport-independent failure contract for the app endpoint boundary.
 *
 * Endpoint methods signal expected failures by throwing [EndpointException] carrying one
 * of these values. Any other exception is treated as an unexpected internal failure.
 */
sealed interface EndpointFailure {
    val message: String
    val code: String
    val retryable: Boolean get() = false

    data class Validation(
        override val message: String,
        val field: String? = null,
    ) : EndpointFailure {
        override val code: String get() = CODE
        companion object {
            const val CODE = "VALIDATION"
        }
    }

    data class NotFound(
        override val message: String,
        val resource: String? = null,
        val id: String? = null,
    ) : EndpointFailure {
        override val code: String get() = CODE
        companion object {
            const val CODE = "NOT_FOUND"
        }
    }

    data class Conflict(
        override val message: String,
    ) : EndpointFailure {
        override val code: String get() = CODE
        companion object {
            const val CODE = "CONFLICT"
        }
    }

    data class Precondition(
        override val message: String,
    ) : EndpointFailure {
        override val code: String get() = CODE
        companion object {
            const val CODE = "PRECONDITION"
        }
    }

    data class PermissionDenied(
        override val message: String,
    ) : EndpointFailure {
        override val code: String get() = CODE
        companion object {
            const val CODE = "PERMISSION_DENIED"
        }
    }

    data class Unsupported(
        override val message: String,
    ) : EndpointFailure {
        override val code: String get() = CODE
        companion object {
            const val CODE = "UNSUPPORTED"
        }
    }

    data class Unavailable(
        override val message: String,
        override val retryable: Boolean = true,
    ) : EndpointFailure {
        override val code: String get() = CODE
        companion object {
            const val CODE = "UNAVAILABLE"
        }
    }

    data class Internal(
        override val message: String,
        val correlationId: String? = null,
    ) : EndpointFailure {
        override val code: String get() = CODE
        companion object {
            const val CODE = "INTERNAL"
        }
    }

    data class Tls(
        override val message: String,
        val reason: TlsFailureReason,
    ) : EndpointFailure {
        override val code: String get() = reason.code
    }
}

/** Specific TLS handshake failures surfaced at the remote connection boundary. */
enum class TlsFailureReason(val code: String) {
    EXPIRED("TLS_CERTIFICATE_EXPIRED"),
    NOT_YET_VALID("TLS_CERTIFICATE_NOT_YET_VALID"),
    UNTRUSTED("TLS_CERTIFICATE_UNTRUSTED"),
    HOSTNAME_MISMATCH("TLS_HOSTNAME_MISMATCH"),
    NOT_TLS_SERVER("TLS_NOT_A_TLS_SERVER"),
    HANDSHAKE_FAILED("TLS_HANDSHAKE_FAILED");

    companion object {
        fun fromCode(code: String?): TlsFailureReason? =
            entries.firstOrNull { it.code == code }
    }
}

/**
 * The only exception endpoint implementations should throw for expected domain failures.
 * Adapters transport [failure] unchanged; unexpected exceptions are reported as sanitised
 * internal failures with a correlation id.
 */
class EndpointException(
    val failure: EndpointFailure,
    cause: Throwable? = null,
) : RuntimeException(failure.message, cause)
