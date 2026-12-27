package me.vripper.host

import me.vripper.services.HTTPService
import me.vripper.services.DownloadSpeedService
import me.vripper.entities.ImageEntity
import me.vripper.exception.HostException
import me.vripper.model.HostName
import me.vripper.model.HostSettingKey
import me.vripper.services.download.ImageDownloadRunnable
import me.vripper.utilities.HtmlUtils
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.XpathUtils
import org.apache.hc.client5.http.classic.methods.HttpPost
import org.apache.hc.client5.http.entity.UrlEncodedFormEntity
import org.apache.hc.core5.http.io.entity.EntityUtils
import org.apache.hc.core5.http.message.BasicNameValuePair


internal class ImxHost(
    httpServiceDependency: HTTPService? = null,
    downloadSpeedServiceDependency: DownloadSpeedService? = null,
    private val pageBaseUrl: String = "https://imx.to/i/",
    private val imageBaseUrl: String = "https://image.imx.to/u/i/",
) : Host("imx", listOf("imx.to"), 8, httpServiceDependency, downloadSpeedServiceDependency) {

    private val log by LoggerDelegate()

    data class ImxLink(val pageUrl: String, val thumbUrl: String, val imageUrl: String)

    override fun downloadInternal(context: ImageDownloadRunnable.Context): DownloadedImage =
        downloadByHost(context)

    @Throws(HostException::class)
    override fun resolve(
        context: ImageDownloadRunnable.Context
    ): Pair<String, String> {
        log.debug("Resolving name and image url for ${context.imageEntity.url}")
        val imxLink = findPattern(context.imageEntity)
        val imgTitle = getTitle(imxLink.pageUrl, context)
        return Pair(
            imgTitle, imxLink.imageUrl
        )
    }

    private fun getTitle(pageUrl: String, context: ImageDownloadRunnable.Context): String {

        return if (context.settings.hostSettings[HostName.IMX]?.get(HostSettingKey.TRY_TO_FETCH_ORIGINAL_FILENAME)
                .toBoolean()
        ) {
            fetchTitle(pageUrl, context).ifBlank {
                log.warn("Failed to retrieve the original title for ${context.imageEntity.url}, defaulting to generic file name")
                getDefaultImageName(context.imageEntity.thumbUrl)
            }
        } else {
            getDefaultImageName(context.imageEntity.thumbUrl)
        }
    }

    /** The page accepts the form POST without a prior GET, so one request is normally enough. */
    internal fun fetchTitle(pageUrl: String, context: ImageDownloadRunnable.Context): String =
        postContinue(pageUrl, CONTINUE_VALUE, context).ifBlank {
            log.debug("Direct POST gave no title for $pageUrl, falling back to GET then POST")
            postContinue(pageUrl, fetchContinueValue(pageUrl, context), context)
        }

    private fun fetchContinueValue(pageUrl: String, context: ImageDownloadRunnable.Context): String {
        val document = fetchDocument(pageUrl, context)
        log.debug("Looking for xpath expression $CONTINUE_BUTTON_XPATH in $pageUrl")
        val button = XpathUtils.getAsNode(document, CONTINUE_BUTTON_XPATH)
            ?: throw HostException("$CONTINUE_BUTTON_XPATH cannot be found")
        return button.attributes.getNamedItem("value")?.textContent ?: CONTINUE_VALUE
    }

    /** Submits the continue form and returns the image title, or "" when there is none. */
    private fun postContinue(pageUrl: String, value: String, context: ImageDownloadRunnable.Context): String {
        val httpPost = HttpPost(pageUrl).also {
            it.entity = UrlEncodedFormEntity(listOf(BasicNameValuePair("imgContinue", value)))
        }.also { context.requests.add(it) }
        log.debug("Requesting {}", httpPost)
        val response = httpService.execute(httpPost, context.httpContext) { response ->
            if (response.code / 100 != 2) {
                log.warn("$httpPost returned ${response.code}: ${response.reasonPhrase}")
                ""
            } else {
                EntityUtils.toString(response.entity)
            }
        }
        if (response.isBlank()) {
            return ""
        }
        log.debug("Looking for xpath expression $TITLE_XPATH in $pageUrl")
        return XpathUtils.getAsNode(HtmlUtils.clean(response), TITLE_XPATH)?.textContent?.trim() ?: ""
    }

    private fun findPattern(image: ImageEntity): ImxLink {
        val thumbUrl = image.thumbUrl
            .replace("http:", "https:")
        val url = image.url
            .replace("http:", "https:")
        val pageUrl = pageBaseUrl + extractId(url)
        return if (thumbUrl.startsWith("https://image.imx.to/u/t/")) {
            ImxLink(
                pageUrl,
                thumbUrl,
                imageBaseUrl + thumbUrl.replace("https://image.imx.to/u/t/", "")
            )
        } else if (thumbUrl.startsWith("https://imx.to/u/t")) {
            ImxLink(
                pageUrl,
                thumbUrl,
                imageBaseUrl + thumbUrl.replace("https://imx.to/u/t/", "")
            )
        } else if (thumbUrl.startsWith("https://t.imx.to/t/")) {
            ImxLink(
                pageUrl,
                thumbUrl,
                imageBaseUrl + thumbUrl.replace("https://t.imx.to/t/", "")
            )
        } else if (thumbUrl.startsWith("https://imx.to/upload/small/")) {
            ImxLink(
                pageUrl,
                thumbUrl,
                imageBaseUrl + thumbUrl.replace("https://imx.to/upload/small/", "")
            )
        } else if (thumbUrl.startsWith("https://i.imx.to/t/")) {
            ImxLink(
                pageUrl,
                thumbUrl,
                imageBaseUrl + thumbUrl.replace("https://i.imx.to/t/", "")
            )
        } else if (thumbUrl.startsWith("https://image.imx.to/u/i/")) {
            ImxLink(pageUrl, thumbUrl.replace("/u/i", "/u/t"), thumbUrl)
        } else {
            throw HostException("Cannot find pattern for url ${image.thumbUrl}")
        }
    }

    fun extractId(url: String): String {
        // Get everything after the last slash
        val base = url.substringAfterLast('/')
        // Remove the extension if present (stops at the first dot of the filename)
        return base.substringBefore('.').replace("img-", "")
    }

    companion object {
        private const val CONTINUE_VALUE = "Continue to your image..."
        private const val CONTINUE_BUTTON_XPATH = "//*[@name='imgContinue']"
        private const val TITLE_XPATH = "//*[contains(@class,'img-title')]"
    }
}
