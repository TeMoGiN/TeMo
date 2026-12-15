package com.temoogin.temo

import java.net.URI
import java.util.Locale

/** Search reachability does not mean the device's download extractor can open the row. */
internal object EpornerHandling {
    private val videoPath = Regex("^/(?:(?:hd-porn|embed)/|video-)([A-Za-z0-9_]{1,64})(?:/[A-Za-z0-9_-]+)?/?$")

    private fun providerUri(link: String): URI? = try {
        URI(link).takeIf {
            it.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") && it.userInfo == null &&
                it.host?.lowercase(Locale.ROOT) in setOf("eporner.com", "www.eporner.com")
        }
    } catch (_: Exception) { null }

    fun isEpornerLink(link: String): Boolean = providerUri(link) != null
    fun videoId(link: String): String? = providerUri(link)?.path?.let { videoPath.matchEntire(it)?.groupValues?.get(1) }

    fun isMetadataReset(link: String, failure: String?): Boolean =
        isEpornerLink(link) && failure?.lowercase(Locale.ROOT)?.let {
            "unable to download json metadata" in it && ("connection reset" in it || "errno 104" in it) &&
                !Regex("http (?:error )?(?:401|403|429|451)\\b").containsMatchIn(it)
        } == true

    fun excludeSuggestion(row: SimilarItem): Boolean = row.source.equals("Eporner", ignoreCase = true) ||
        row.id.startsWith("ep:", ignoreCase = true) || isEpornerLink(row.link)

    fun identifyForSimilarity(link: String, native: (String) -> VideoIdentity = Downloader::identify,
        publicMetadata: (String) -> VideoIdentity? = SimilarHttp::epornerPublicIdentity): VideoIdentity = try {
        native(link)
    } catch (e: Exception) {
        if (!isMetadataReset(link, e.message)) throw e
        val id = videoId(link) ?: throw e
        publicMetadata(id) ?: throw e
    }
}
