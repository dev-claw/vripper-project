package me.vripper.utilities

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.vripper.exception.DownloadException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.pathString
import kotlin.io.path.readLines

object ApplicationProperties {
    val VERSION: String =
        ApplicationProperties.javaClass.getResourceAsStream("/version")
            ?.use { inputStream -> inputStream.reader().use { it.readText() } } ?: "undefined"
    val IS_NIGHTLY: Boolean = VERSION.contains("-nightly", ignoreCase = true)
    private const val BASE_DIR_NAME: String = "vripper"
    private val portable = System.getProperty("vripper.portable", "true").toBoolean()
    private val BASE_DIR: String = resolveBaseDir(
        portable = portable,
        osName = System.getProperty("os.name"),
        userDir = System.getProperty("user.dir"),
        userHome = System.getProperty("user.home"),
    )
    private val vripperDirOverride: String? = System.getProperty("vripper.dir")?.takeIf { it.isNotBlank() }
    val VRIPPER_DIR: Path = vripperDirOverride?.let { Path(it) } ?: Path(BASE_DIR, BASE_DIR_NAME)

    /** The folder the portable app runs from, null when it is not portable. */
    val PORTABLE_DIR: Path? =
        if (portable && vripperDirOverride == null) Path(BASE_DIR).toAbsolutePath().normalize() else null
    private val json = Json {
        ignoreUnknownKeys = true
    }
    const val DEFAULT_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:136.0) Gecko/20100101 Firefox/136.0"
    const val RELEASE_URL = "https://api.github.com/repos/dev-claw/vripper-project/releases/latest"
    val USER_AGENT: String
    val VR_FEED_URL: String = System.getenv("VRIPPER_FEED_URL")?.takeIf { it.isNotBlank() }
        ?: System.getProperty("vripper.feed.url")?.takeIf { it.isNotBlank() }
        ?: "https://viper.click/vr.php"

    const val DEFAULT_IMX_SUBDOMAINS = "i.imx.to,i001.imx.to,i002.imx.to,i004.imx.to,i006.imx.to,i003.imx.to"
    val IMX_SUBDOMAINS: Set<String>

    @Serializable
    internal data class ReleaseResponse(
        @SerialName("tag_name") val tagName: String,
        val prerelease: Boolean = false,
        val draft: Boolean = false,
    )

    init {
        Files.createDirectories(VRIPPER_DIR)
        System.setProperty("VRIPPER_DIR", VRIPPER_DIR.toRealPath().pathString)
        USER_AGENT = readUserAgent(VRIPPER_DIR)
        IMX_SUBDOMAINS = readImxSubdomains(VRIPPER_DIR)
    }

    internal fun readUserAgent(directory: Path): String {
        val override = directory.resolve("user-agent.txt")
        return if (override.exists()) {
            override.readLines().firstOrNull() ?: DEFAULT_USER_AGENT
        } else {
            DEFAULT_USER_AGENT
        }
    }

    internal fun readImxSubdomains(directory: Path): Set<String> {
        val override = directory.resolve("imx-subdomains.txt")
        return (if (override.exists()) {
            override.readLines().firstOrNull() ?: DEFAULT_IMX_SUBDOMAINS
        } else {
            DEFAULT_IMX_SUBDOMAINS
        }).split(",").toSet()
    }

    fun latestVersion(releaseUrl: String): String? {
        val request = HttpRequest.newBuilder()
            .uri(URI.create(releaseUrl))
            .timeout(Duration.ofSeconds(10))
            .build()
        return HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build().use {
            val response = it.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() / 100 != 2) {
                throw DownloadException("Unexpected response code '${response.statusCode()}' for $request")
            }
            val release = json.decodeFromString<ReleaseResponse>(response.body())
            if (release.draft || release.prerelease || release.tagName.contains("nightly", ignoreCase = true)) {
                null
            } else {
                release.tagName
            }
        }
    }

    fun isNewerVersion(candidate: String, current: String): Boolean {
        val candidateVersion = SemanticVersion.parse(candidate)
        val currentVersion = SemanticVersion.parse(current)
        return if (candidateVersion != null && currentVersion != null) {
            candidateVersion > currentVersion
        } else {
            candidate > current
        }
    }

    internal fun resolveBaseDir(
        portable: Boolean,
        osName: String?,
        userDir: String?,
        userHome: String?,
    ): String {
        if (portable) {
            return userDir.orEmpty()
        }
        val os = osName.orEmpty()
        return when {
            os.contains("Windows") -> userHome.orEmpty()
            os.contains("Linux") -> "$userHome/.config"
            os.contains("Mac") -> "$userHome/.config"
            else -> userDir.orEmpty()
        }
    }
}
