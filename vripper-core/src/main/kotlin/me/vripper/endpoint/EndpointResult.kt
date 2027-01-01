package me.vripper.endpoint

sealed interface EndpointResult<out T> {
    data class Success<T>(val value: T) : EndpointResult<T>
    data class Failure(val error: EndpointFailure) : EndpointResult<Nothing>

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure
}

inline fun <T> EndpointResult<T>.onSuccess(action: (T) -> Unit): EndpointResult<T> {
    if (this is EndpointResult.Success) action(value)
    return this
}

inline fun <T> EndpointResult<T>.onFailure(action: (EndpointFailure) -> Unit): EndpointResult<T> {
    if (this is EndpointResult.Failure) action(error)
    return this
}

fun <T> EndpointResult<T>.getOrNull(): T? = (this as? EndpointResult.Success)?.value

fun <T> EndpointResult<T>.failureOrNull(): EndpointFailure? = (this as? EndpointResult.Failure)?.error

inline fun <T, R> EndpointResult<T>.map(transform: (T) -> R): EndpointResult<R> = when (this) {
    is EndpointResult.Success -> EndpointResult.Success(transform(value))
    is EndpointResult.Failure -> this
}
