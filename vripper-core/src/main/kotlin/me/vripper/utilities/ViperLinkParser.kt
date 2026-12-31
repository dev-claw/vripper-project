package me.vripper.utilities

import me.vripper.model.PostIdentifier
import me.vripper.model.ThreadIdentifier
import java.util.regex.Pattern

/** One non-blank input line classified for the Add links preview and scan. */
data class ParsedLinkLine(
    val lineNumber: Int,
    val raw: String,
    val kind: Kind,
    val siteProxy: String? = null,
    val threadId: Long? = null,
    val postId: Long? = null,
    val duplicateOfLine: Int? = null,
    val invalidReason: String? = null,
) {
    enum class Kind { POST, THREAD, DUPLICATE, INVALID }
}

/**
 * Parsed pasted links: unique scan targets plus the per-line classification
 * used by the Add links dialog preview. Duplicate lines are kept in [lines]
 * with [ParsedLinkLine.Kind.DUPLICATE] but are not added to [threads]/[posts].
 */
data class ParsedLinks(
    val lines: List<ParsedLinkLine>,
    val threads: List<ThreadIdentifier>,
    val posts: List<PostIdentifier>,
    val invalid: List<String>,
)

/**
 * Shared parser for pasted Viper links (used by `ScanLinksTask` and the
 * Add links dialog preview so both agree on what will be scanned).
 */
object ViperLinkParser {
    const val INVALID_HOST = "Not a configured Viper host"
    const val INVALID_THREAD = "Missing /threads/{id}"
    const val INVALID_ID = "Invalid thread or post id"

    private val LINE_BREAK = Pattern.compile("\\r?\\n")

    fun parse(
        postLinks: String,
        proxies: Collection<String>,
        lenient: Boolean = false,
    ): ParsedLinks {
        val lines = mutableListOf<ParsedLinkLine>()
        val threads = mutableListOf<ThreadIdentifier>()
        val posts = mutableListOf<PostIdentifier>()
        val invalid = mutableListOf<String>()
        val seen = mutableMapOf<String, Int>()

        var lineNumber = 0
        for (rawLine in postLinks.split(LINE_BREAK)) {
            lineNumber++
            val link = rawLine.trim()
            if (link.isEmpty()) continue

            val matchingProxy = proxies.find { link.startsWith(it) }
            if (matchingProxy == null) {
                lines += ParsedLinkLine(
                    lineNumber = lineNumber,
                    raw = link,
                    kind = ParsedLinkLine.Kind.INVALID,
                    invalidReason = INVALID_HOST,
                )
                invalid += link
                continue
            }

            val matcher = Pattern.compile(Pattern.quote(matchingProxy) + "/threads/(\\d+)((.*p=)(\\d+))?")
                .matcher(link)
            if (!matcher.find()) {
                lines += ParsedLinkLine(
                    lineNumber = lineNumber,
                    raw = link,
                    kind = ParsedLinkLine.Kind.INVALID,
                    siteProxy = matchingProxy,
                    invalidReason = INVALID_THREAD,
                )
                invalid += link
                continue
            }

            val threadId: Long
            val postId: Long?
            try {
                threadId = matcher.group(1).toLong()
                postId = matcher.group(4)?.toLong()
            } catch (e: NumberFormatException) {
                if (!lenient) throw e
                lines += ParsedLinkLine(
                    lineNumber = lineNumber,
                    raw = link,
                    kind = ParsedLinkLine.Kind.INVALID,
                    siteProxy = matchingProxy,
                    invalidReason = INVALID_ID,
                )
                invalid += link
                continue
            }

            if (postId == null) {
                val key = "t:$threadId"
                val existing = seen[key]
                if (existing != null) {
                    lines += ParsedLinkLine(
                        lineNumber = lineNumber,
                        raw = link,
                        kind = ParsedLinkLine.Kind.DUPLICATE,
                        siteProxy = matchingProxy,
                        threadId = threadId,
                        duplicateOfLine = existing,
                    )
                } else {
                    seen[key] = lineNumber
                    lines += ParsedLinkLine(
                        lineNumber = lineNumber,
                        raw = link,
                        kind = ParsedLinkLine.Kind.THREAD,
                        siteProxy = matchingProxy,
                        threadId = threadId,
                    )
                    threads += ThreadIdentifier(matchingProxy, threadId)
                }
            } else {
                val key = "p:$threadId:$postId"
                val existing = seen[key]
                if (existing != null) {
                    lines += ParsedLinkLine(
                        lineNumber = lineNumber,
                        raw = link,
                        kind = ParsedLinkLine.Kind.DUPLICATE,
                        siteProxy = matchingProxy,
                        threadId = threadId,
                        postId = postId,
                        duplicateOfLine = existing,
                    )
                } else {
                    seen[key] = lineNumber
                    lines += ParsedLinkLine(
                        lineNumber = lineNumber,
                        raw = link,
                        kind = ParsedLinkLine.Kind.POST,
                        siteProxy = matchingProxy,
                        threadId = threadId,
                        postId = postId,
                    )
                    posts += PostIdentifier(matchingProxy, threadId, postId)
                }
            }
        }
        return ParsedLinks(lines, threads, posts, invalid)
    }
}
