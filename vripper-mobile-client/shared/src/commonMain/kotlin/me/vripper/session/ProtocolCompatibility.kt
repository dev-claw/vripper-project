package me.vripper.session

import me.vripper.api.ProtocolVersion
import me.vripper.data.VersionInfo

object ProtocolCompatibility {
    fun errorMessage(info: VersionInfo, clientProtocol: Int = ProtocolVersion.CURRENT): String? {
        val serverProtocol = info.protocolVersion
        if (serverProtocol <= 0) {
            return "The server does not report a protocol version. Update VRipper on the server."
        }
        return when {
            clientProtocol > serverProtocol ->
                "The server speaks protocol v$serverProtocol, but this app requires v$clientProtocol. " +
                    "Update VRipper on the server."

            clientProtocol < serverProtocol ->
                "The server speaks protocol v$serverProtocol, but this app uses v$clientProtocol. " +
                    "Update this app."

            else -> null
        }
    }
}
