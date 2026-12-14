package com.temoogin.temo

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * The source table behind «فيديوهات مشابهة», read from the generated asset
 * `similar_sources.json`. That file is produced by tools/gen_similar_sources.py out of
 * the download engine the app ships: every extractor the engine carries, which of them
 * advertise a search, and a live probe of each search so a row's reachability is what
 * answered at generation time rather than a claim. Adding a source is a row there, not
 * a branch here.
 */
enum class SimilarCategory { VIDEO, MUSIC, FILM, ADULT, AUDIO }

data class SimilarSource(
    val id: String,
    val label: String,
    val category: SimilarCategory,
    val kind: String,
    val prefix: String? = null,
    val searchable: Boolean = true,
    val reachable: Boolean = false,
    val playable: Boolean = true,
    val note: String = ""
)

object SimilarSources {

    private var cached: List<SimilarSource>? = null
    private var engineVersion: String = ""
    private var extractorCount: Int = 0
    private var adultCount: Int = 0

    private val MUSIC_HOSTS = listOf(
        "soundcloud.com", "bandcamp.com", "mixcloud.com", "audiomack.com", "spotify.com",
        "deezer.com", "music.apple.com"
    )
    private val FILM_HOSTS = listOf("imdb.com", "letterboxd.com", "themoviedb.org")

    private fun load(context: Context): List<SimilarSource> {
        cached?.let { return it }
        val rows = ArrayList<SimilarSource>()
        val text = runCatching {
            context.assets.open("similar_sources.json").bufferedReader().use { it.readText() }
        }.getOrNull()
        if (text != null) {
            val root = runCatching { JSONObject(text) }.getOrNull()
            if (root != null) {
                engineVersion = root.optString("engine_version")
                extractorCount = root.optInt("extractor_count")
                adultCount = root.optInt("adult_extractor_count")
                val array = root.optJSONArray("sources")
                if (array != null) {
                    for (i in 0 until array.length()) {
                        val row = array.optJSONObject(i) ?: continue
                        val category = runCatching {
                            SimilarCategory.valueOf(row.optString("category"))
                        }.getOrDefault(SimilarCategory.VIDEO)
                        val prefix = row.optString("prefix").takeIf { it.isNotBlank() && it != "null" }
                        rows.add(
                            SimilarSource(
                                id = row.optString("id"),
                                label = row.optString("label").ifBlank { row.optString("id") },
                                category = category,
                                kind = row.optString("kind"),
                                prefix = prefix,
                                searchable = row.optBoolean("searchable", true),
                                reachable = row.optBoolean("reachable", false),
                                playable = row.optBoolean("playable", true),
                                note = row.optString("probe_error")
                            )
                        )
                    }
                }
            }
        }
        cached = rows
        return rows
    }

    /** The rows a category routes to, reachable ones first, adult always last. */
    fun forCategory(context: Context, category: SimilarCategory): List<SimilarSource> =
        load(context)
            .filter { it.category == category }
            .sortedWith(compareByDescending<SimilarSource> { it.reachable }.thenBy { it.label })

    fun engineSummary(context: Context): String {
        load(context)
        if (extractorCount == 0) return ""
        return "محرك " + engineVersion + " · " + extractorCount + " مصدرًا"
    }

    fun adultCount(context: Context): Int {
        load(context)
        return adultCount
    }

    /** The category a link belongs to, from its host first and its metadata second. */
    fun classify(webpageUrl: String, uploader: String, title: String): SimilarCategory {
        val host = webpageUrl.substringAfter("://", webpageUrl).substringBefore('/').lowercase()
        if (MUSIC_HOSTS.any { host.endsWith(it) }) return SimilarCategory.MUSIC
        if (FILM_HOSTS.any { host.endsWith(it) }) return SimilarCategory.FILM
        val text = (uploader + " " + title).lowercase(Locale.ROOT)
        if (text.contains(" - topic") || text.contains("vevo")) return SimilarCategory.MUSIC
        return SimilarCategory.VIDEO
    }

    /** What was routed to and answered, and what could not answer, in one line. */
    fun statusLine(context: Context, category: SimilarCategory): String {
        val rows = forCategory(context, category)
        val ok = rows.filter { it.reachable && it.searchable }.joinToString("، ") { it.label }
        val no = rows.filterNot { it.reachable && it.searchable }.joinToString("، ") { it.label }
        return when {
            rows.isEmpty() -> ""
            no.isEmpty() -> ok
            ok.isEmpty() -> no
            else -> ok + " · بدون إجابة: " + no
        }
    }
}
