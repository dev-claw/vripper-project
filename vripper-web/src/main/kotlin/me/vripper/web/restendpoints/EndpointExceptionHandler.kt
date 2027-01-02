package me.vripper.web.restendpoints

import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

/**
 * REST consumer boundary: translates the endpoint layer's canonical failures into HTTP
 * statuses without exposing unexpected exception details.
 */
@RestControllerAdvice
class EndpointExceptionHandler {

    @ExceptionHandler(EndpointException::class)
    fun handle(error: EndpointException): ResponseEntity<ApiError> {
        val failure = error.failure
        val status = when (failure) {
            is EndpointFailure.Validation -> HttpStatus.BAD_REQUEST
            is EndpointFailure.NotFound -> HttpStatus.NOT_FOUND
            is EndpointFailure.Conflict -> HttpStatus.CONFLICT
            is EndpointFailure.Precondition -> HttpStatus.UNPROCESSABLE_ENTITY
            is EndpointFailure.PermissionDenied -> HttpStatus.FORBIDDEN
            is EndpointFailure.Unsupported -> HttpStatus.NOT_IMPLEMENTED
            is EndpointFailure.Unavailable -> HttpStatus.SERVICE_UNAVAILABLE
            is EndpointFailure.Tls -> HttpStatus.SERVICE_UNAVAILABLE
            is EndpointFailure.Internal -> HttpStatus.INTERNAL_SERVER_ERROR
        }
        return ResponseEntity.status(status).body(
            ApiError(
                code = failure.code,
                message = failure.message,
                field = (failure as? EndpointFailure.Validation)?.field,
                resource = (failure as? EndpointFailure.NotFound)?.resource,
                id = (failure as? EndpointFailure.NotFound)?.id,
                correlationId = (failure as? EndpointFailure.Internal)?.correlationId,
            )
        )
    }
}

data class ApiError(
    val code: String,
    val message: String,
    val field: String? = null,
    val resource: String? = null,
    val id: String? = null,
    val correlationId: String? = null,
)
