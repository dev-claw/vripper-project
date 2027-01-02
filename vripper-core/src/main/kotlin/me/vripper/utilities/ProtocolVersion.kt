package me.vripper.utilities

/**
 * Wire-contract revision independent from [ApplicationProperties.VERSION].
 *
 * [CURRENT] identifies the proto contract this build speaks. Bump it only for
 * breaking proto changes (removed/renamed fields or RPCs, field number reuse,
 * changed enum values, or incompatible stream shapes). Additive fields and
 * RPCs stay on the same protocol version.
 */
object ProtocolVersion {
    const val CURRENT: Int = 1
}
