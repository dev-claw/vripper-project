package me.vripper.services

import me.vripper.model.ServerInfo

interface IEndpointLifecycle {
    fun connectionState(): String
    suspend fun getServerInfo(): ServerInfo
}
