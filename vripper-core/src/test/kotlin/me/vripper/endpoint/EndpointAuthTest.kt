package me.vripper.endpoint

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EndpointAuthTest {

    @Test
    fun `token is deterministic and bound to the rpc method`() {
        val token = EndpointAuth.token("secret", "/me.vripper.proto.EndpointService/getVersion")

        assertTrue(
            EndpointAuth.verify(
                "secret",
                "/me.vripper.proto.EndpointService/getVersion",
                token,
            )
        )
        assertFalse(
            EndpointAuth.verify(
                "secret",
                "/me.vripper.proto.EndpointService/getSettings",
                token,
            )
        )
    }

    @Test
    fun `wrong or missing passphrase is rejected`() {
        val token = EndpointAuth.token("secret", "/me.vripper.proto.EndpointService/getVersion")

        assertNotEquals(
            token,
            EndpointAuth.token("other", "/me.vripper.proto.EndpointService/getVersion"),
        )
        assertFalse(EndpointAuth.verify("other", "/me.vripper.proto.EndpointService/getVersion", token))
        assertFalse(EndpointAuth.verify("secret", "/me.vripper.proto.EndpointService/getVersion", null))
        assertFalse(EndpointAuth.verify("secret", "/me.vripper.proto.EndpointService/getVersion", ""))
    }
}
