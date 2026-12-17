package me.vripper.tasks

import me.vripper.exception.VripperException

/**
 * One in-memory vBulletin security token shared by every "thanks" request.
 * It always comes from a forum page fetched by this session (never from a post's stored token, which
 * can be weeks old and is silently ignored by the forum), and is fetched again once it is [maxAgeMillis] old.
 */
internal class SharedSecurityToken(
    private val maxAgeMillis: Long = 60 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var token: String? = null

    @Volatile
    private var fetchedAt = 0L

    private fun fresh(): String? = token?.takeIf { clock() - fetchedAt < maxAgeMillis }

    private fun store(value: String): String {
        token = value
        fetchedAt = clock()
        return value
    }

    /** The shared token, fetched with [fetch] when there is none yet or it has expired. */
    fun current(fetch: () -> String): String =
        fresh() ?: synchronized(this) { fresh() ?: store(fetch()) }

    /**
     * Replaces [stale] with a freshly fetched token. Callers that were rejected with the same stale
     * token at the same time share one fetch: whoever arrives after it was refreshed just reuses it.
     */
    fun refresh(stale: String, fetch: () -> String): String = synchronized(this) {
        val now = fresh()
        if (now != null && now != stale) now else store(fetch())
    }

    companion object {
        private val PAGE_TOKEN = Regex("""SECURITYTOKEN\s*=\s*"([^"]*)"""")

        /** False for the empty or "guest" token vBulletin hands out without a logged-in session. */
        fun isUserToken(value: String): Boolean = value.isNotBlank() && !value.trim().equals("guest", ignoreCase = true)

        /** Reads `var SECURITYTOKEN = "..."` from a forum page; fails for guests (no logged-in session). */
        fun extractFromPage(html: String): String {
            val value = PAGE_TOKEN.find(html)?.groupValues?.get(1)?.trim()
                ?: throw VripperException("No SECURITYTOKEN found in forum page")
            if (!isUserToken(value)) {
                throw VripperException("Forum page has no logged-in security token (got '$value')")
            }
            return value
        }

        /**
         * True when the forum's reply to a thanks names [username]: the reply lists who thanked the post.
         * Matched as a whole word, so a short name can't match inside other words.
         */
        fun confirmsThanks(body: String, username: String): Boolean {
            val name = username.trim()
            if (name.isEmpty()) return false
            // Whole word only: a short name must not match inside other words or attributes.
            return Regex("(?<![\\w])" + Regex.escape(name) + "(?![\\w])", RegexOption.IGNORE_CASE).containsMatchIn(body)
        }

        /** The forum answers an already-thanked post with an empty 200 reply (observed). */
        fun isAlreadyThankedReply(body: String): Boolean = body.isBlank()

        /** A dead token shows up as a 500 (observed), 403/400, or a vBulletin "security token" error body. */
        fun isDeadTokenResponse(code: Int, body: String): Boolean =
            code == 500 || code == 403 || code == 400 ||
                (body.contains("security token", ignoreCase = true) &&
                    (body.contains("invalid", ignoreCase = true) || body.contains("missing", ignoreCase = true)))
    }
}
