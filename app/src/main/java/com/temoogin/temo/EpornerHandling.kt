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

/**
 * The provider's own metadata, asked for over HTTPS.
 *
 * The engine's Eporner extractor reads the page over HTTPS and then asks the
 * site for its video JSON over plain HTTP. On a mobile network that one
 * cleartext request is the part a proxy can reset, which is exactly the
 * "[Errno 104] Connection reset by peer" the app reports. The same request
 * answers identically over HTTPS, so the fallback repeats only the request the
 * site already served, on the secure scheme, and reads nothing else.
 */
internal object EpornerHttps {
    private const val PAGE = "https://www.eporner.com/video-"
    private const val JSON = "https://www.eporner.com/xhr/video/"
    private val hashPattern = Regex("hash\\s*[:=]\\s*[\"']([0-9a-fA-F]{32})")
    private val digits = "0123456789abcdefghijklmnopqrstuvwxyz"

    /** One downloadable stream the provider listed, with the size its label states. */
    data class Stream(val label: String, val height: Int, val url: String)

    /**
     * The streams the provider lists for [link], or null when it did not answer,
     * said the video is unavailable, or listed nothing playable. Only HTTPS URLs
     * are accepted, so a plain-HTTP answer is treated as no answer.
     */
    fun streams(link: String, fetch: (String) -> String? = ::get): List<Stream>? {
        val id = EpornerHandling.videoId(link) ?: return null
        val page = fetch(PAGE + id + "/") ?: return null
        val hash = hashPattern.find(page)?.groupValues?.get(1) ?: return null
        val body = fetch(
            JSON + id + "?hash=" + calcHash(hash) + "&device=generic" +
                "&domain=www.eporner.com&fallback=false"
        ) ?: return null
        val root = try { org.json.JSONObject(body) } catch (_: Exception) { return null }
        if (root.optBoolean("available", true).not()) return null
        val sources = root.optJSONObject("sources") ?: return null
        val out = ArrayList<Stream>()
        for (kind in sources.keys()) {
            val group = sources.optJSONObject(kind) ?: continue
            for (key in group.keys()) {
                val row = group.optJSONObject(key) ?: continue
                val url = row.optString("src").trim()
                if (!isProviderMedia(url)) continue
                // Only whole files: a playlist would need a player to fetch its
                // segments, and copying it would leave a file that is not a video.
                if (!isWholeFile(row.optString("type"), url)) continue
                val label = row.optString("labelShort").trim().ifBlank { key.trim() }
                out.add(Stream(label = label, height = heightOf(key), url = url))
            }
        }
        return out.distinctBy { it.url }.sortedByDescending { it.height }.ifEmpty { null }
    }

    /**
     * What the quality picker shows when the engine could not read the link:
     * the same provider metadata, over HTTPS, plus the title the public record
     * states. Null when the provider gave nothing usable, so the original
     * failure still reaches the screen.
     */
    fun meta(
        link: String,
        bestLabel: String,
        detail: String,
        fetch: (String) -> String? = ::get,
        identity: (String) -> VideoIdentity? = SimilarHttp::epornerPublicIdentity
    ): VideoMeta? {
        val id = EpornerHandling.videoId(link) ?: return null
        val listed = streams(link, fetch) ?: return null
        val known = try { identity(id) } catch (_: Exception) { null }
        val formats = ArrayList<FormatOption>()
        formats += FormatOption(
            key = "ebest", label = bestLabel, detail = detail,
            formatSelector = "best", audioOnly = false,
            mediaUrl = listed.first().url, direct = true
        )
        for (stream in listed) {
            formats += FormatOption(
                key = "e" + stream.height + ":" + stream.url.hashCode(),
                label = stream.label, detail = detail,
                formatSelector = "best", audioOnly = false,
                mediaUrl = stream.url, direct = true
            )
        }
        return VideoMeta(
            title = known?.title?.takeIf { it.isNotBlank() } ?: link,
            uploader = known?.uploader.orEmpty(),
            durationSec = known?.durationSec ?: 0L,
            thumbnail = known?.thumbnail.orEmpty(),
            formats = formats,
            hasAudioOnly = false
        )
    }

    /** A single downloadable file, not a playlist the app cannot assemble. */
    fun isWholeFile(type: String, url: String): Boolean {
        val path = url.substringBefore('?').lowercase(Locale.ROOT)
        if (path.endsWith(".m3u8") || path.endsWith(".mpd")) return false
        val declared = type.trim().lowercase(Locale.ROOT)
        if (declared.isNotBlank()) return declared == "video/mp4"
        return path.endsWith(".mp4")
    }

    /**
     * Whether [url] is a file on the provider's own media hosts over HTTPS.
     *
     * The quality list is handed to the engine as a direct link, so the address
     * has to be the provider's own: HTTPS only, a host inside eporner.com, no
     * credentials in the URL, no other port, and no bare address that could
     * point anywhere on the phone's own network.
     */
    fun isProviderMedia(url: String): Boolean {
        val uri = try { URI(url.trim()) } catch (_: Exception) { return false }
        if (uri.scheme?.lowercase(Locale.ROOT) != "https") return false
        if (uri.userInfo != null) return false
        val port = uri.port
        if (port != -1 && port != 443) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.removeSuffix(".") ?: return false
        if (!host.endsWith(".eporner.com") || host == ".eporner.com") return false
        if (host.removeSuffix(".eporner.com").isEmpty()) return false
        if (host.all { it.isDigit() || it == '.' }) return false
        return uri.path.orEmpty().trim('/').isNotBlank()
    }

    /** The value the page's own player sends: each 8-hex block, in base 36. */
    internal fun calcHash(hash: String): String = hash.chunked(8).joinToString("") { block ->
        base36(block.toLong(16))
    }

    private fun base36(value: Long): String {
        if (value == 0L) return "0"
        var n = value
        val out = StringBuilder()
        while (n > 0L) {
            out.append(digits[(n % 36).toInt()])
            n /= 36
        }
        return out.reverse().toString()
    }

    private fun heightOf(key: String): Int =
        Regex("(\\d{3,4})").find(key)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** HTTPS only, no other host, no cleartext and no credential. */
    private fun get(url: String): String? {
        if (!url.startsWith("https://www.eporner.com/")) return null
        var conn: javax.net.ssl.HttpsURLConnection? = null
        return try {
            conn = (URI(url).toURL().openConnection() as javax.net.ssl.HttpsURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 12_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Temo/1.1 (Android)")
                setRequestProperty("Accept", "application/json, text/html")
            }
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
