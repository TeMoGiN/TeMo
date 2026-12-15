package com.temoogin.temo

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * The related-videos list from the page of the video itself, for the sites that
 * publish one and answer without a key.
 *
 * The engine has no "related" command: it reads one video and its formats, and its
 * search is a search. The list a video page shows comes from the site's own endpoint,
 * so that is what is read here: YouTube's watch-next data, which is the same list the
 * page renders beside the video, and Dailymotion's /related. Every other site in the
 * table has no such endpoint; those are covered by the same-type search instead.
 */
enum class RelatedSite(val label: String, val rowId: String) {
    YOUTUBE("YouTube", "youtubesearch-search"),
    DAILYMOTION("Dailymotion", "dailymotion")
}

object SimilarRelated {

    private const val TIMEOUT_MS = 12000
    private const val YOUTUBE_NEXT = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false"
    private const val DM_RELATED = "https://api.dailymotion.com/video/"

    /** Which site a link belongs to, by its host. Null when the site has no related list. */
    fun siteOf(webpageUrl: String): RelatedSite? {
        val host = webpageUrl.substringAfter("://", webpageUrl)
            .substringBefore('/')
            .substringBefore('?')
            .lowercase(Locale.ROOT)
        if (host.isEmpty()) return null
        return when {
            host.endsWith("youtube.com") || host.endsWith("youtu.be") ||
                host.endsWith("youtube-nocookie.com") -> RelatedSite.YOUTUBE
            host.endsWith("dailymotion.com") || host.endsWith("dai.ly") -> RelatedSite.DAILYMOTION
            else -> null
        }
    }

    /** The rows that site's own page would show, or empty when it answered nothing. */
    fun fetch(site: RelatedSite, videoId: String, limit: Int = 20): List<SimilarItem> {
        if (videoId.isBlank()) return emptyList()
        return try {
            when (site) {
                RelatedSite.YOUTUBE -> youtube(videoId, limit)
                RelatedSite.DAILYMOTION -> dailymotion(videoId, limit)
            }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    // ---------- YouTube: the watch-next list ----------

    private fun youtube(videoId: String, limit: Int): List<SimilarItem> {
        val body = JSONObject().apply {
            put(
                "context",
                JSONObject().apply {
                    put(
                        "client",
                        JSONObject().apply {
                            put("clientName", "WEB")
                            put("clientVersion", "2.20240701.00.00")
                            put("hl", Locale.getDefault().language)
                            put("gl", Locale.getDefault().country)
                        }
                    )
                }
            )
            put("videoId", videoId)
        }.toString()
        val root = postJson(YOUTUBE_NEXT, body) ?: return emptyList()
        val results = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnWatchNextResults")
            ?.optJSONObject("secondaryResults")
            ?.optJSONObject("secondaryResults")
            ?.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until results.length()) {
            if (out.size >= limit) break
            val holder = results.optJSONObject(i) ?: continue
            val lockupView = holder.optJSONObject("lockupViewModel")
            val row = if (lockupView != null) {
                lockup(lockupView)
            } else {
                holder.optJSONObject("compactVideoRenderer")?.let { compact(it) }
            }
            if (row != null && row.id != videoId) out.add(row)
        }
        return out
    }

    /** The current shape: one lockup per row, title and channel in metadata rows. */
    private fun lockup(view: JSONObject): SimilarItem? {
        val id = view.optString("contentId").trim()
        if (id.isEmpty()) return null
        val meta = view.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            ?: return null
        val title = textOf(meta.optJSONObject("title")) ?: return null
        val parts = ArrayList<String>()
        val rows = meta.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val list = row.optJSONArray("metadataParts") ?: continue
                for (j in 0 until list.length()) {
                    val said = textOf(list.optJSONObject(j)?.optJSONObject("text")) ?: continue
                    if (said.isNotBlank()) parts.add(said)
                }
            }
        }
        val channel = parts.firstOrNull().orEmpty()
        val extra = parts.drop(1).joinToString(" · ")
        val thumb = view.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
            ?.let { sources ->
                if (sources.length() == 0) "" else sources.optJSONObject(0)?.optString("url").orEmpty()
            }
            .orEmpty()
        return SimilarItem(
            id = id,
            title = title,
            channel = channel,
            durationSec = 0L,
            viewCount = 0L,
            thumbnail = thumb.ifBlank { still(id) },
            extra = extra
        )
    }

    /** The older shape, still served to some clients: one compactVideoRenderer per row. */
    private fun compact(view: JSONObject): SimilarItem? {
        val id = view.optString("videoId").trim()
        if (id.isEmpty()) return null
        val title = textOf(view.optJSONObject("title")) ?: return null
        val channel = textOf(view.optJSONObject("shortBylineText"))
            ?: textOf(view.optJSONObject("longBylineText")).orEmpty()
        val duration = clock(textOf(view.optJSONObject("lengthText")).orEmpty())
        val views = textOf(view.optJSONObject("viewCountText"))
            ?: textOf(view.optJSONObject("publishedTimeText")).orEmpty()
        val thumb = view.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?.let { list ->
                if (list.length() == 0) "" else list.optJSONObject(list.length() - 1)
                    ?.optString("url").orEmpty()
            }
            .orEmpty()
        return SimilarItem(
            id = id,
            title = title,
            channel = channel,
            durationSec = duration,
            viewCount = 0L,
            thumbnail = thumb.ifBlank { still(id) },
            extra = views
        )
    }

    // ---------- Dailymotion: the /related endpoint ----------

    private fun dailymotion(videoId: String, limit: Int): List<SimilarItem> {
        val url = DM_RELATED + URLEncoder.encode(videoId, "UTF-8") +
            "/related?fields=id,title,url,duration,thumbnail_120_url&limit=" + limit
        val root = getJson(url) ?: return emptyList()
        val list = root.optJSONArray("list") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until list.length()) {
            val row = list.optJSONObject(i) ?: continue
            val title = row.optString("title").trim()
            if (title.isEmpty()) continue
            out.add(
                SimilarItem(
                    id = "dm:" + row.optString("id"),
                    title = title,
                    channel = "",
                    durationSec = row.optLong("duration"),
                    viewCount = 0L,
                    thumbnail = row.optString("thumbnail_120_url"),
                    link = row.optString("url"),
                    source = "Dailymotion"
                )
            )
        }
        return out
    }

    // ---------- reading ----------

    private fun still(id: String): String = "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg"

    /** A title or a label, in any of the shapes the endpoint uses for one. */
    private fun textOf(node: JSONObject?): String? {
        if (node == null) return null
        val content = node.optString("content")
        if (content.isNotBlank()) return content.trim()
        val simple = node.optString("simpleText")
        if (simple.isNotBlank()) return simple.trim()
        val runs = node.optJSONArray("runs") ?: return null
        val text = StringBuilder()
        for (i in 0 until runs.length()) {
            text.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return text.toString().trim().ifBlank { null }
    }

    /** "1:41:59" and "4:05" to seconds. */
    private fun clock(text: String): Long {
        if (text.isBlank()) return 0L
        var total = 0L
        for (part in text.split(':')) {
            val number = part.trim().toLongOrNull() ?: return 0L
            total = total * 60 + number
        }
        return total
    }

    private fun getJson(url: String): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Temo/1.1 (Android)")
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            if (body.isBlank()) null else JSONObject(body)
        } catch (t: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun postJson(url: String, body: String): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
                )
            }
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (text.isBlank()) null else JSONObject(text)
        } catch (t: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
