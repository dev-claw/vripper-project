package me.vripper.services

import me.vripper.model.ServerInfo

interface IEndpointLifecycle {
    suspend fun connect(host: String, port: Int, passPhrase: String)
    suspend fun disconnect()
    fun connectionState(): String
    suspend fun getServerInfo(): ServerInfo
}
