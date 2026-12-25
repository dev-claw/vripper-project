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
            val httpPost: HttpPost = HttpPost(pageUrl).also {
                it.entity = UrlEncodedFormEntity(listOf(BasicNameValuePair("imgContinue", value)))
            }.also { context.requests.add(it) }
            log.debug("Requesting {}", httpPost)
            val stringResponse = httpService.execute(
                httpPost, context.httpContext
            ) { response ->
                if(response.code / 100 != 2) {
                    log.warn("$httpPost retured ${response.code}: ${response.reasonPhrase}")
                    ""
                } else {
                    log.debug("Cleaning response for {}", httpPost)
                    EntityUtils.toString(response.entity)
                }
            }

            val doc = HtmlUtils.clean(stringResponse)

            log.debug("Looking for xpath expression $TITLE_XPATH in $pageUrl")
            val imgNode = XpathUtils.getAsNode(doc, TITLE_XPATH)

            log.debug("Resolving name for $pageUrl")
            val imgTitle = imgNode?.textContent?.trim() ?: ""
            imgTitle.ifBlank {
                log.warn("Failed to retrieve the original title for ${context.imageEntity.url}, defaulting to generic file name")
                getDefaultImageName(context.imageEntity.thumbUrl)
            }
        } else {
            getDefaultImageName(context.imageEntity.thumbUrl)
        }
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
        private const val CONTINUE_BUTTON_XPATH = "//*[@name='imgContinue']"
        private const val TITLE_XPATH = "//*[contains(@class,'img-title')]"
    }
}
