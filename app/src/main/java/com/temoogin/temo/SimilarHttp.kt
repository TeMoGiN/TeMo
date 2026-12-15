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
        "imdb" to { query, limit -> imdb(query, limit) },
        "dailymotion" to { query, limit -> dailymotion(query, limit) },
        "archive" to { query, limit -> archive(query, limit) },
        "peertube" to { query, limit -> peertube(query, limit) },
        "odysee" to { query, limit -> odysee(query, limit) },
        "pornhub" to { query, limit -> pornhub(query, limit) },
        "eporner" to { query, limit -> eporner(query, limit) },
        "txxx" to { query, limit -> wcg("txxx.com", "TXXX", query, limit) },
        "hclips" to { query, limit -> wcg("hclips.com", "HClips", query, limit) },
        // Its public API returns a single page of up to 20 rather than supporting a page size.
        "redtube" to { query, limit -> redtube(query, limit.coerceAtLeast(20)) }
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
                setRequestProperty("User-Agent", "Temo/1.1 (Android)")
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


    /**
     * PornHub: its own webmaster JSON, the one adult source in the table that answers
     * a search without a key. It answers thirty rows whatever the query, so the list
     * is cut to the limit; the performers it names are the row's second line.
     */
    fun pornhub(query: String, limit: Int): List<SimilarItem> {
        val root = getJson(
            "https://www.pornhub.com/webmasters/search?search=" + encode(query) +
                "&thumbsize=medium"
        ) ?: return emptyList()
        val videos = root.optJSONArray("videos") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until videos.length()) {
            if (out.size >= limit) break
            val row = videos.optJSONObject(i) ?: continue
            val id = row.optString("video_id").trim()
            val title = row.optString("title").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val link = row.optString("url").trim()
                .ifBlank { "https://www.pornhub.com/view_video.php?viewkey=" + id }
            out.add(
                SimilarItem(
                    id = "ph:" + id,
                    title = title,
                    channel = performers(row),
                    durationSec = clockOf(row.optString("duration")),
                    viewCount = row.optLong("views"),
                    thumbnail = row.optString("default_thumb").ifBlank {
                        row.optString("thumb")
                    },
                    link = link,
                    source = "PornHub",
                    categories = namesOf(row, "categories", "category"),
                    tags = namesOf(row, "tags", "tag_name")
                )
            )
        }
        return out
    }

    /**
     * The performers the site itself names for a video: its own video_by_id record,
     * which carries the same pornstars list the page shows. Empty when the site names
     * nobody, which is a real answer for a solo scene and not a failure.
     */
    fun pornhubPerformers(videoId: String): List<String> {
        if (videoId.isBlank()) return emptyList()
        val root = getJson(
            "https://www.pornhub.com/webmasters/video_by_id?id=" + encode(videoId) +
                "&thumbsize=medium"
        ) ?: return emptyList()
        val video = root.optJSONObject("video") ?: return emptyList()
        return performerNames(video)
    }

    /** Eporner: its public v2 search, keyless, and its titles carry the performer. */
    fun eporner(query: String, limit: Int): List<SimilarItem> {
        val root = getJson(
            "https://www.eporner.com/api/v2/video/search/?query=" + encode(query) +
                "&per_page=" + limit + "&page=1&thumbsize=medium&order=latest&format=json"
        ) ?: return emptyList()
        val videos = root.optJSONArray("videos") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until videos.length()) {
            val row = videos.optJSONObject(i) ?: continue
            val id = row.optString("id").trim()
            val title = row.optString("title").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            out.add(
                SimilarItem(
                    id = "ep:" + id,
                    title = title,
                    channel = "",
                    durationSec = row.optLong("length_sec"),
                    viewCount = row.optLong("views"),
                    thumbnail = row.optJSONObject("default_thumb")?.optString("src").orEmpty(),
                    link = row.optString("url").trim(),
                    source = "Eporner",
                    tags = row.optString("keywords")
                )
            )
        }
        return out
    }

    /** RedTube's own keyless HTTPS search. A row does not qualify just because this API returned it. */
    fun redtube(query: String, limit: Int): List<SimilarItem> {
        if (query.isBlank() || limit <= 0) return emptyList()
        val root = getJson("https://api.redtube.com/?data=redtube.Videos.searchVideos&output=json&search=" + encode(query))
            ?: return emptyList()
        return parseRedtube(root, limit)
    }

    internal fun parseRedtube(root: JSONObject, limit: Int): List<SimilarItem> {
        val results = root.optJSONArray("videos") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until results.length()) {
            if (out.size >= limit) break
            val row = results.optJSONObject(i)?.optJSONObject("video") ?: continue
            val id = row.optString("video_id").takeIf { it.matches(Regex("[0-9]{1,18}")) } ?: continue
            val title = row.optString("title").trim().takeIf { it.isNotBlank() } ?: continue
            val link = row.optString("url")
            if (link != "https://www.redtube.com/$id" && link != "https://redtube.com/$id") continue
            val thumbnail = row.optString("default_thumb").takeIf {
                THUMB_PATTERN.matches(it)
            }.orEmpty()
            out.add(SimilarItem(
                id = "redtube:$id", title = title, channel = "",
                durationSec = row.optString("duration").takeIf { it.matches(CLOCK_PATTERN) }?.let(::clockOf) ?: 0L,
                viewCount = row.optLong("views").coerceAtLeast(0), thumbnail = thumbnail,
                link = link, source = "RedTube", tags = namesOf(row, "tags", "tag_name")
            ))
        }
        return out
    }

    private val CLOCK_PATTERN = Regex("\\d{1,3}(:[0-5]\\d){1,2}")
    private val THUMB_PATTERN = Regex("""https://[A-Za-z0-9-]+\.rdtcdn\.com/[^\s<>"']+""")

    /**
     * The TXXX network: its own JSON endpoint, the same call its own pages make. Every
     * host in the family answers the same shape, so another host is a row in the table
     * and not a line here.
     */
    fun wcg(host: String, label: String, query: String, limit: Int): List<SimilarItem> {
        val root = getJson(
            "https://" + host + "/api/videos2.php?params=86400/str/relevance/" + limit +
                "/search..1.all..&s=" + encode(query)
        ) ?: return emptyList()
        val videos = root.optJSONArray("videos") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until videos.length()) {
            val row = videos.optJSONObject(i) ?: continue
            val id = row.optString("video_id").trim()
            val title = row.optString("title").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val dir = row.optString("dir").trim()
            out.add(
                SimilarItem(
                    id = label.lowercase() + ":" + id,
                    title = title,
                    channel = modelsOf(row),
                    durationSec = clockOf(row.optString("duration")),
                    viewCount = row.optLong("video_viewed"),
                    thumbnail = row.optString("scr"),
                    link = "https://" + host + "/videos/" + id + "/" + dir + "/",
                    source = label,
                    categories = row.optString("categories"),
                    tags = row.optString("tags")
                )
            )
        }
        return out
    }

    /** The performers a network row names, in either of the two shapes it uses. */
    private fun modelsOf(row: JSONObject): String {
        val models = row.opt("models") ?: return ""
        if (models is String) return models.trim()
        if (models !is org.json.JSONArray) return ""
        val names = ArrayList<String>()
        for (i in 0 until models.length()) {
            val one = models.optJSONObject(i) ?: continue
            val name = one.optString("name").ifBlank {
                one.optString("model_name").ifBlank { one.optString("title") }
            }
            if (name.isNotBlank()) names.add(name.trim())
        }
        return names.joinToString(", ")
    }

    private fun performers(row: JSONObject): String =
        performerNames(row).take(3).joinToString(", ")

    /** One list field of a PornHub row, in either of its shapes, as a comma line. */
    private fun namesOf(row: JSONObject, key: String, field: String): String {
        val list = row.optJSONArray(key) ?: return ""
        val names = ArrayList<String>()
        for (i in 0 until list.length()) {
            val one = list.opt(i)
            val name = if (one is JSONObject) one.optString(field) else one?.toString().orEmpty()
            if (name.isNotBlank()) names.add(name.trim())
        }
        return names.joinToString(",")
    }

    /**
     * What the site itself says about the video the link points at: its category
     * field and its looser tags, kept apart. Eporner only has one keyword list, which
     * is secondary evidence. Empty when the site does not say.
     */
    fun categoriesOf(extractorKey: String, host: String, videoId: String, title: String): SiteMeta {
        val key = extractorKey.lowercase()
        return try {
            when {
                key.startsWith("pornhub") -> {
                    val root = getJson(
                        "https://www.pornhub.com/webmasters/video_by_id?id=" + encode(videoId) +
                            "&thumbsize=medium"
                    )
                    val video = root?.optJSONObject("video")
                    if (video == null) SiteMeta() else SiteMeta(
                        namesOf(video, "categories", "category"),
                        namesOf(video, "tags", "tag_name")
                    )
                }
                key.startsWith("eporner") -> {
                    val root = getJson(
                        "https://www.eporner.com/api/v2/video/id/?id=" + encode(videoId) +
                            "&format=json"
                    )
                    SiteMeta("", root?.optString("keywords").orEmpty())
                }
                key.startsWith("txxx") || key.startsWith("hclips") -> {
                    // The network has no by-id call a page can reach, so the video is
                    // found again by its own title and matched on its id.
                    val root = getJson(
                        "https://" + host + "/api/videos2.php?params=86400/str/relevance/30/" +
                            "search..1.all..&s=" + encode(title)
                    )
                    val list = root?.optJSONArray("videos")
                    var found = SiteMeta()
                    if (list != null) {
                        for (i in 0 until list.length()) {
                            val row = list.optJSONObject(i) ?: continue
                            if (row.optString("video_id") == videoId) {
                                found = SiteMeta(row.optString("categories"), row.optString("tags"))
                                break
                            }
                        }
                    }
                    found
                }
                else -> SiteMeta()
            }
        } catch (e: Exception) {
            SiteMeta()
        }
    }

    private fun performerNames(row: JSONObject): List<String> {
        val list = row.optJSONArray("pornstars") ?: return emptyList()
        val names = ArrayList<String>()
        for (i in 0 until list.length()) {
            val name = list.optJSONObject(i)?.optString("pornstar_name").orEmpty().trim()
            if (name.isNotEmpty()) names.add(name)
        }
        return names
    }

    /** "10:30" and "1:02:11" to seconds. */
    private fun clockOf(text: String): Long {
        if (text.isBlank()) return 0L
        var total = 0L
        for (part in text.split(':')) {
            val number = part.trim().toLongOrNull() ?: return 0L
            total = total * 60 + number
        }
        return total
    }

    /** Dailymotion: a public search API that answers without a key. */
    fun dailymotion(query: String, limit: Int): List<SimilarItem> {
        val root = getJson(
            "https://api.dailymotion.com/videos?search=" + encode(query) +
                "&fields=id,title,url,duration,thumbnail_120_url&limit=" + limit
        ) ?: return emptyList()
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

    /** Internet Archive: its own search index, restricted to moving images. */
    fun archive(query: String, limit: Int): List<SimilarItem> {
        val root = getJson(
            "https://archive.org/advancedsearch.php?q=" + encode(query) + "+AND+mediatype:movies" +
                "&fl%5B%5D=identifier&fl%5B%5D=title&rows=" + limit + "&output=json"
        ) ?: return emptyList()
        val docs = root.optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until docs.length()) {
            val row = docs.optJSONObject(i) ?: continue
            val identifier = row.optString("identifier").trim()
            if (identifier.isEmpty()) continue
            val title = row.optString("title").trim().ifBlank { identifier }
            out.add(
                SimilarItem(
                    id = "ia:" + identifier,
                    title = title,
                    channel = "",
                    durationSec = 0L,
                    viewCount = 0L,
                    thumbnail = "https://archive.org/services/img/" + identifier,
                    link = "https://archive.org/details/" + identifier,
                    source = "Internet Archive"
                )
            )
        }
        return out
    }

    /** PeerTube: the global search across public instances, keyless. */
    fun peertube(query: String, limit: Int): List<SimilarItem> {
        val root = getJson(
            "https://sepiasearch.org/api/v1/search/videos?search=" + encode(query) + "&count=" + limit
        ) ?: return emptyList()
        val data = root.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until data.length()) {
            val row = data.optJSONObject(i) ?: continue
            val title = row.optString("name").trim()
            val link = row.optString("url").trim()
            if (title.isEmpty() || link.isEmpty()) continue
            val host = link.substringAfter("://", link).substringBefore('/')
            val thumb = row.optString("thumbnailPath").let {
                if (it.startsWith("/")) "https://" + host + it else it
            }
            out.add(
                SimilarItem(
                    id = "pt:" + row.optString("uuid"),
                    title = title,
                    channel = row.optJSONObject("channel")?.optString("displayName").orEmpty(),
                    durationSec = row.optLong("duration"),
                    viewCount = 0L,
                    thumbnail = thumb,
                    link = link,
                    source = "PeerTube"
                )
            )
        }
        return out
    }

    /** Odysee: the LBRY claim search behind the site, over its public JSON-RPC proxy. */
    fun odysee(query: String, limit: Int): List<SimilarItem> {
        val body = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", "claim_search")
            put(
                "params",
                JSONObject().apply {
                    put("text", query)
                    put("page", 1)
                    put("page_size", limit)
                    put("claim_type", org.json.JSONArray().put("stream"))
                    put("stream_types", org.json.JSONArray().put("video"))
                }
            )
        }.toString()
        val root = postJson("https://api.na-backend.odysee.com/api/v1/proxy?m=claim_search", body)
            ?: return emptyList()
        val items = root.optJSONObject("result")?.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<SimilarItem>()
        for (i in 0 until items.length()) {
            val row = items.optJSONObject(i) ?: continue
            val title = row.optString("name").trim()
            val canonical = row.optString("canonical_url").trim()
            if (title.isEmpty() || canonical.isEmpty()) continue
            val value = row.optJSONObject("value")
            val thumb = value?.optJSONObject("thumbnail")?.optString("url").orEmpty()
            val seconds = value?.optJSONObject("video")?.optLong("duration") ?: 0L
            out.add(
                SimilarItem(
                    id = "lbry:" + row.optString("claim_id"),
                    title = title,
                    channel = "",
                    durationSec = seconds,
                    viewCount = 0L,
                    thumbnail = thumb,
                    link = "https://odysee.com/" + canonical.removePrefix("lbry://"),
                    source = "Odysee"
                )
            )
        }
        return out
    }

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
