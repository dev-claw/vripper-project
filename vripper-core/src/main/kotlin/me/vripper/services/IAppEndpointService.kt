package me.vripper.services

/**
 * Application endpoint boundary shared by local and remote sessions.
 *
 * Contract for all methods (commands, queries and streams):
 * - Service-layer implementations keep their own internal exception types.
 * - The endpoint layer translates those exceptions through
 *   [ServiceFailureMapper] and exposes only
 *   [me.vripper.endpoint.EndpointException] with a structured
 *   [me.vripper.endpoint.EndpointFailure].
 * - Unexpected failures become sanitized internal failures with a correlation id via
 *   [EndpointGuardedService], including methods with no explicit error conversion such as
 *   [ISettingsEndpoint.getVersion].
 * - Only [EndpointException] (and coroutine cancellation) may cross this interface.
 * - Consumers (GUI, gRPC server, REST) translate [EndpointFailure] into their own transport
 *   or presentation model.
 */
interface IAppEndpointService :
    IPostCommandEndpoint,
    IPostQueryEndpoint,
    IPostEventEndpoint,
    IThreadEndpoint,
    ISettingsEndpoint,
    IDownloadEndpoint,
    ILogEndpoint,
    ITaskEndpoint,
    IEndpointLifecycle
