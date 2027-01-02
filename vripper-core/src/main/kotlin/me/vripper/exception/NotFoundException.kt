package me.vripper.exception

/**
 * Service-layer signal that a requested resource does not exist.
 * Converted at the endpoint boundary into EndpointFailure.NotFound.
 */
class NotFoundException(
    message: String,
    val resource: String,
    val id: String? = null,
) : Exception(message)
