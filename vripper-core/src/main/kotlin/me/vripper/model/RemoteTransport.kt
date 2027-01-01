package me.vripper.model

/** Transport security used to reach a remote VRipper server. */
enum class RemoteTransport(val setting: String) {
    TLS("TLS"),
    PLAIN("PLAIN");

    companion object {
        /** Missing or unknown legacy values default to encrypted transport. */
        fun fromSetting(value: String?): RemoteTransport =
            entries.firstOrNull { it.setting.equals(value?.trim(), ignoreCase = true) } ?: TLS
    }
}
