package me.vripper.gui.utils

import kotlinx.serialization.json.Json
import me.vripper.model.RemoteTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RemoteSessionSettingsTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `legacy remote session settings without transport default to TLS`() {
        val decoded = json.decodeFromString<WidgetSettings.RemoteSession>(
            """{"host":"vripper.example.com","port":443,"passPhrase":"secret"}"""
        )
        assertEquals("TLS", decoded.transport)
        assertEquals(RemoteTransport.TLS, RemoteTransport.fromSetting(decoded.transport))
        assertEquals("vripper.example.com", decoded.host)
        assertEquals(443, decoded.port)
    }

    @Test
    fun `remote session transport round-trips`() {
        val plain = WidgetSettings.RemoteSession(host = "10.0.0.5", port = 30000, transport = "PLAIN")
        val encoded = json.encodeToString(WidgetSettings.RemoteSession.serializer(), plain)
        val decoded = json.decodeFromString(WidgetSettings.RemoteSession.serializer(), encoded)
        assertEquals("PLAIN", decoded.transport)
        assertEquals(RemoteTransport.PLAIN, RemoteTransport.fromSetting(decoded.transport))
    }

    @Test
    fun `unknown or missing transport settings decode to TLS`() {
        assertEquals(RemoteTransport.TLS, RemoteTransport.fromSetting(null))
        assertEquals(RemoteTransport.TLS, RemoteTransport.fromSetting(""))
        assertEquals(RemoteTransport.TLS, RemoteTransport.fromSetting("weird"))
        assertEquals(RemoteTransport.TLS, RemoteTransport.fromSetting("tls"))
        assertEquals(RemoteTransport.PLAIN, RemoteTransport.fromSetting("plain"))
    }
}
