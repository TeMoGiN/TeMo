package com.temoogin.temo

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The keyless sources that answer over plain HTTP and JSON: Deezer and iTunes for
 * music, IMDb for identifying a film. No key, no account, the same rule as the rest
 * of the app; a source that stops answering simply reports nothing and drops out.
 */
object SimilarHttp {

    /**
     * The http sources by row id. A row in the generated table names one of these;
     * adding a source is a row in the table plus a line here, not a change to the
     * screen, the fan-out or anything else.
     */
    val handlers: Map<String, (String, Int) -> List<SimilarItem>> = mapOf(
        "deezer" to { query, limit -> deezer(query, limit) },
        "itunes" to { query, limit -> itunes(query, limit) },
        "imdb" to { query, limit -> imdb(query, limit) }
    )

    private const val TIMEOUT_MS = 12000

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

    private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

    /** Deezer: tracks with a 30-second preview that can be downloaded as audio. */
    fun deezer(query: String, limit: Int): List<SimilarItem> {
        val root = getJson("https://api.deezer.com/search?q=" + encode(query) + "&limit=" + limit)
            ?: return emptyList()
        val data = root.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until data.length()) {
            val row = data.optJSONObject(i) ?: continue
            val title = row.optString("title").trim()
            if (title.isEmpty()) continue
            val artist = row.optJSONObject("artist")?.optString("name").orEmpty().trim()
            val album = row.optJSONObject("album")?.optString("title").orEmpty().trim()
            val preview = row.optString("preview").trim()
            val link = row.optString("link").trim()
            out.add(
                SimilarItem(
                    id = "deezer:" + row.optLong("id"),
                    title = title,
                    channel = if (album.isBlank()) artist else artist + " · " + album,
                    durationSec = row.optLong("duration"),
                    viewCount = 0L,
                    thumbnail = row.optJSONObject("album")?.optString("cover_medium").orEmpty(),
                    link = preview.ifBlank { link },
                    source = "Deezer"
                )
            )
        }
        return out
    }

    /** iTunes: the same idea, with its own preview URLs. */
    fun itunes(query: String, limit: Int): List<SimilarItem> {
        val root = getJson(
            "https://itunes.apple.com/search?term=" + encode(query) + "&media=music&limit=" + limit
        ) ?: return emptyList()
        val data = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until data.length()) {
            val row = data.optJSONObject(i) ?: continue
            val title = row.optString("trackName").trim()
            if (title.isEmpty()) continue
            val artist = row.optString("artistName").trim()
            val album = row.optString("collectionName").trim()
            val preview = row.optString("previewUrl").trim()
            val view = row.optString("trackViewUrl").trim()
            val ms = row.optLong("trackTimeMillis")
            out.add(
                SimilarItem(
                    id = "itunes:" + row.optLong("trackId"),
                    title = title,
                    channel = if (album.isBlank()) artist else artist + " · " + album,
                    durationSec = if (ms > 0) ms / 1000 else 0L,
                    viewCount = 0L,
                    thumbnail = row.optString("artworkUrl100").trim(),
                    link = preview.ifBlank { view },
                    source = "iTunes"
                )
            )
        }
        return out
    }

    /**
     * IMDb: what the title actually is, and who is in it. The rows are not
     * downloadable, which is the point: they name the film so the video sources can
     * be asked for it, and they tell the screen which film was understood.
     */
    fun imdb(query: String, limit: Int): List<SimilarItem> {
        val slug = query.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim()
            .replace(Regex("\\s+"), "_")
        if (slug.isBlank()) return emptyList()
        val root = getJson("https://v3.sg.media-imdb.com/suggestion/x/" + encode(slug) + ".json")
            ?: return emptyList()
        val data = root.optJSONArray("d") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until data.length()) {
            if (out.size >= limit) break
            val row = data.optJSONObject(i) ?: continue
            val kind = row.optString("q")
            if (kind != "feature" && kind != "TV series" && kind != "TV mini-series") continue
            val title = row.optString("l").trim()
            if (title.isEmpty()) continue
            val year = row.optString("y").trim()
            val cast = row.optJSONArray("s")?.optString(0).orEmpty().trim()
            val id = row.optString("id").trim()
            out.add(
                SimilarItem(
                    id = "imdb:" + id,
                    title = if (year.isBlank()) title else title + " (" + year + ")",
                    channel = if (cast.isBlank()) kind else cast,
                    durationSec = 0L,
                    viewCount = 0L,
                    thumbnail = row.optString("i").let { img ->
                        runCatching { row.getJSONObject("i").optString("imageUrl") }.getOrDefault("")
                    },
                    link = if (id.isBlank()) "" else "https://www.imdb.com/title/" + id + "/",
                    source = "IMDb"
                )
            )
        }
        return out
    }
}
