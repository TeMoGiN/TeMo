package com.temoogin.temo

/**
 * The source registry behind «فيديوهات مشابهة».
 *
 * Every source the feature can ask is one row here, and the row says which category it
 * belongs to, what it can be queried by, and whether it has been shown to answer
 * without a key. Routing is data: a category is a list of rows, so adding a category
 * or a source is another row rather than another branch in the screen.
 */
enum class SimilarCategory { VIDEO, MUSIC, FILM, ADULT }

data class SimilarSource(
    val id: String,
    val label: String,
    val category: SimilarCategory,
    val byTitle: Boolean = true,
    val byActor: Boolean = false,
    val byYear: Boolean = false,
    /** True once the source has been shown to answer without a key. */
    val reachable: Boolean = false,
    /** What it returns: rows that can be downloaded, or only a match to search on. */
    val playable: Boolean = true
)

object SimilarSources {

    /** Domain families, as data. A link's host picks the category before any request. */
    private val MUSIC_HOSTS = listOf(
        "soundcloud.com", "bandcamp.com", "mixcloud.com", "audiomack.com", "spotify.com"
    )
    private val FILM_HOSTS = listOf("imdb.com", "letterboxd.com", "themoviedb.org")

    /**
     * The rows. YouTube's two searches and its channel page are the only video sources
     * that answered without a key; Deezer and iTunes answer for music; IMDb identifies
     * a film and its people but returns nothing playable.
     */
    val all: List<SimilarSource> = listOf(
        SimilarSource(
            id = "youtube-search",
            label = "YouTube — بحث بالاسم",
            category = SimilarCategory.VIDEO,
            byTitle = true, byActor = true, reachable = true
        ),
        SimilarSource(
            id = "youtube-channel",
            label = "YouTube — صفحة القناة",
            category = SimilarCategory.VIDEO,
            byTitle = false, byActor = false, reachable = true
        ),
        SimilarSource(
            id = "deezer",
            label = "Deezer",
            category = SimilarCategory.MUSIC,
            byTitle = true, byActor = true, reachable = true
        ),
        SimilarSource(
            id = "itunes",
            label = "iTunes",
            category = SimilarCategory.MUSIC,
            byTitle = true, byActor = true, reachable = true
        ),
        SimilarSource(
            id = "imdb",
            label = "IMDb",
            category = SimilarCategory.FILM,
            byTitle = true, byActor = true, byYear = true,
            reachable = true, playable = false
        )
    )

    /** The rows a category routes to, reachable ones first. */
    fun forCategory(category: SimilarCategory): List<SimilarSource> =
        all.filter { it.category == category }.sortedByDescending { it.reachable }

    /** The category a link belongs to, from its host first and its metadata second. */
    fun classify(
        webpageUrl: String,
        uploader: String,
        title: String
    ): SimilarCategory {
        val host = webpageUrl.substringAfter("://", webpageUrl)
            .substringBefore('/')
            .lowercase()
        if (MUSIC_HOSTS.any { host.endsWith(it) }) return SimilarCategory.MUSIC
        if (FILM_HOSTS.any { host.endsWith(it) }) return SimilarCategory.FILM
        // Nothing in the host: a topic channel or a VEVO upload is the only other
        // signal the app has without guessing at content.
        val text = (uploader + " " + title).lowercase()
        if (text.contains(" - topic") || text.contains("vevo")) return SimilarCategory.MUSIC
        return SimilarCategory.VIDEO
    }

    /** The line under the lists: what was routed to, and what could not answer. */
    fun statusLine(category: SimilarCategory): String {
        val rows = forCategory(category)
        val ok = rows.filter { it.reachable }.joinToString("، ") { it.label }
        val no = rows.filterNot { it.reachable }.joinToString("، ") { it.label }
        return when {
            rows.isEmpty() -> ""
            no.isEmpty() -> ok
            ok.isEmpty() -> no
            else -> ok + " · " + no
        }
    }
}
