package me.vripper.utilities

/**
 * Shared folder-name sanitization rules used when creating or renaming post
 * directories. Kept public so the desktop UI can show the exact sanitized
 * destination before committing a rename.
 */
object FolderNames {
    private val illegalCharacters = Regex("""[.\\/:*?"<>|\p{Cntrl}]""")
    private val windowsReservedNames: Set<String> = buildSet {
        addAll(listOf("CON", "PRN", "AUX", "NUL"))
        (1..9).forEach {
            add("COM$it")
            add("LPT$it")
        }
    }
    private const val MAX_COMPONENT_BYTES = 240

    fun sanitize(name: String): String {
        var sanitized = name.replace(illegalCharacters, "_")
            .trim()
            .trimEnd('.', ' ')
        if (sanitized.isBlank()) {
            sanitized = "_"
        }
        if (sanitized.substringBefore('.').uppercase() in windowsReservedNames) {
            sanitized = "_$sanitized"
        }
        return truncateToBytes(sanitized, MAX_COMPONENT_BYTES)
            .trimEnd('.', ' ')
            .ifBlank { "_" }
    }

    private fun truncateToBytes(value: String, maxBytes: Int): String {
        if (value.toByteArray(Charsets.UTF_8).size <= maxBytes) {
            return value
        }
        val result = StringBuilder()
        var byteCount = 0
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val codePointBytes = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (byteCount + codePointBytes > maxBytes) {
                break
            }
            result.appendCodePoint(codePoint)
            byteCount += codePointBytes
            index += Character.charCount(codePoint)
        }
        return result.toString()
    }
}
