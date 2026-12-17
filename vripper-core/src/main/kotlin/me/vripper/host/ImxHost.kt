package me.vripper.host

import me.vripper.entities.ImageEntity
import me.vripper.exception.HostException
import me.vripper.exception.TooManyRequestsException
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


internal class ImxHost : Host("imx", listOf("imx.to"), 8) {

    private val log by LoggerDelegate()

    data class ImxLink(val pageUrl: String, val thumbUrl: String, val imageUrl: String)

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
            // One request: the page accepts the POST without a prior GET. Fall back to GET then POST.
            var imgTitle = postContinue(pageUrl, CONTINUE_VALUE, context)
            if (imgTitle.isBlank()) {
                log.debug("Direct POST gave no title for $pageUrl, falling back to GET then POST")
                imgTitle = getTitleViaPage(pageUrl, context)
            }
            imgTitle.ifBlank {
                log.warn("Failed to retrieve the original title for ${context.imageEntity.url}, defaulting to generic file name")
                getDefaultImageName(context.imageEntity.thumbUrl)
            }
        } else {
            getDefaultImageName(context.imageEntity.thumbUrl)
        }
    }

    private fun getTitleViaPage(pageUrl: String, context: ImageDownloadRunnable.Context): String {
        val document = fetchDocument(pageUrl, context)
        var value: String? = null
        log.debug("Looking for xpath expression $CONTINUE_BUTTON_XPATH in $pageUrl")
        val contDiv = XpathUtils.getAsNode(document, CONTINUE_BUTTON_XPATH)
            ?: throw HostException("$CONTINUE_BUTTON_XPATH cannot be found")
        val node = contDiv.attributes.getNamedItem("value")
        if (node != null) {
            value = node.textContent
        }
        log.debug("Click button found for $pageUrl")
        return postContinue(pageUrl, value ?: CONTINUE_VALUE, context)
    }

    /** POSTs the continue form and returns the title, or "" on a non-2xx response or missing title. */
    private fun postContinue(pageUrl: String, value: String, context: ImageDownloadRunnable.Context): String {
        val httpPost: HttpPost = HttpPost(pageUrl).also {
            it.entity = UrlEncodedFormEntity(listOf(BasicNameValuePair("imgContinue", value)))
        }.also { context.requests.add(it) }
        log.debug("Requesting {}", httpPost)
        val stringResponse = httpService.client.execute(
            httpPost, context.httpContext
        ) { response ->
            if (response.code == 429) {
                throw TooManyRequestsException(
                    TooManyRequestsException.parseRetryAfter(response.getFirstHeader("Retry-After")?.value)
                )
            }
            if (response.code / 100 != 2) {
                log.warn("$httpPost retured ${response.code}: ${response.reasonPhrase}")
                ""
            } else {
                log.debug("Cleaning response for {}", httpPost)
                EntityUtils.toString(response.entity)
            }
        }
        if (stringResponse.isBlank()) return ""
        val doc = HtmlUtils.clean(stringResponse)
        log.debug("Looking for xpath expression $TITLE_XPATH in $pageUrl")
        val imgNode = XpathUtils.getAsNode(doc, TITLE_XPATH)
        return imgNode?.textContent?.trim() ?: ""
    }

    private fun findPattern(image: ImageEntity): ImxLink = findPattern(image.thumbUrl, image.url)

    companion object {
        private const val CONTINUE_VALUE = "Continue to your image..."
        private const val LEGACY_IMAGE_PREFIX = "https://image.imx.to/u/i/"

        internal fun findPattern(rawThumbUrl: String, rawUrl: String): ImxLink {
            val thumbUrl = rawThumbUrl.replace("http:", "https:")
            val url = rawUrl.replace("http:", "https:")
            val pageUrl = "https://imx.to/i/" + extractId(url)
            val legacy = if (thumbUrl.startsWith("https://image.imx.to/u/t/")) {
                LEGACY_IMAGE_PREFIX + thumbUrl.replace("https://image.imx.to/u/t/", "")
            } else if (thumbUrl.startsWith("https://imx.to/u/t")) {
                LEGACY_IMAGE_PREFIX + thumbUrl.replace("https://imx.to/u/t/", "")
            } else if (thumbUrl.startsWith("https://t.imx.to/t/")) {
                LEGACY_IMAGE_PREFIX + thumbUrl.replace("https://t.imx.to/t/", "")
            } else if (thumbUrl.startsWith("https://imx.to/upload/small/")) {
                LEGACY_IMAGE_PREFIX + thumbUrl.replace("https://imx.to/upload/small/", "")
            } else if (thumbUrl.startsWith("https://i.imx.to/t/")) {
                LEGACY_IMAGE_PREFIX + thumbUrl.replace("https://i.imx.to/t/", "")
            } else if (thumbUrl.startsWith(LEGACY_IMAGE_PREFIX)) {
                return ImxLink(pageUrl, thumbUrl.replace("/u/i", "/u/t"), thumbUrl)
            } else {
                throw HostException("Cannot find pattern for url $rawThumbUrl")
            }
            return ImxLink(pageUrl, thumbUrl, legacy)
        }

        internal fun extractId(url: String): String {
            // Get everything after the last slash
            val base = url.substringAfterLast('/')
            // Remove the extension if present (stops at the first dot of the filename)
            return base.substringBefore('.').replace("img-", "")
        }

        private const val CONTINUE_BUTTON_XPATH = "//*[@name='imgContinue']"
        private const val TITLE_XPATH = "//*[contains(@class,'img-title')]"
    }
}