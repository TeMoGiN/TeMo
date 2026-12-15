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
            .filter { it.category == category && !it.id.equals("eporner", ignoreCase = true) }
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

    /**
     * Host markers for the adult sites the engine names generically, so a link the
     * engine calls "Generic" still lands on the right branch. They are matched against
     * a host label, never against a URL, and in two classes: a marker short enough to
     * sit inside an innocent word must be the whole label (xxx is a label, xxxl.com is
     * a clothing shop), while a site name long enough to be unambiguous only has to
     * start the label (pornhub, porn300, hentaihaven).
     */
    private val ADULT_EXACT_LABELS = setOf("xxx", "sexu", "xnxx", "beeg")

    private val ADULT_LABEL_PREFIXES = listOf(
        "porn", "xvideo", "xhamster", "redtube", "youporn", "spankbang", "eporner",
        "tnaflix", "tube8", "porntrex", "hclips", "txxx", "drtuber", "sunporno",
        "motherless", "empflix", "hentai", "erotic", "onlyfans", "manyvids",
        "chaturbate", "brazzers"
    )

    /**
     * The category a link belongs to.
     *
     * Adult comes first and is decided by the engine's own name for the site: the
     * table's ADULT rows are keyed by extractor, so "PornHub" and
     * "PornHubPagedVideoList" both land on the adult branch without a host list to
     * maintain. The host markers are the fallback for a site the engine calls
     * Generic. Everything else is read from the host and then from the metadata.
     */
    fun classify(
        context: Context,
        webpageUrl: String,
        uploader: String,
        title: String,
        extractorKey: String = ""
    ): SimilarCategory {
        val host = webpageUrl.substringAfter("://", webpageUrl)
            .substringBefore('/')
            .substringBefore('?')
            .lowercase(Locale.ROOT)
        val key = extractorKey.lowercase(Locale.ROOT)
        val adultIds = load(context)
            .filter { it.category == SimilarCategory.ADULT }
            .map { it.id }
        if (key.isNotEmpty() && adultIds.any { key == it || key.startsWith(it) }) {
            return SimilarCategory.ADULT
        }
        val labels = host.split('.').filter { it.isNotEmpty() }
        if (labels.any { label ->
                label in ADULT_EXACT_LABELS ||
                    ADULT_LABEL_PREFIXES.any { label.startsWith(it) }
            }
        ) {
            return SimilarCategory.ADULT
        }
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
