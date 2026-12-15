package com.temoogin.temo

import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.util.Locale

/** One row in the «فيديوهات مشابهة» list. */
/** What a site says about one video: its category field apart from its looser tags. */
data class SiteMeta(val categories: String = "", val tags: String = "")

data class SimilarItem(
    val id: String,
    val title: String,
    val channel: String,
    val durationSec: Long,
    val viewCount: Long,
    val thumbnail: String,
    /** The link this row downloads from, when the source gave one of its own. */
    val link: String = "",
    /** Which source answered with this row, shown beside the creator. */
    val source: String = "",
    /** The site's own line for the row, like "7.9 مليون · قبل 6 سنوات", when it gave one. */
    val extra: String = "",
    /** The site's explicit category field for the row, when it has one. Never shown. */
    val categories: String = "",
    /** The site's secondary tags or keywords for the row. Never shown. */
    val tags: String = ""
) {
    /** The link the main screen downloads from. */
    val url: String get() = link.ifBlank { "https://www.youtube.com/watch?v=" + id }
}

/** One titled group of rows: «بنفس الاسم», «بنفس الممثل» or «من نفس القناة». */
data class SimilarGroup(val label: String, val items: List<SimilarItem>)

/**
 * Finds videos like the one the user pasted.
 *
 * yt-dlp is the only search engine the app has, and the only site it can
 * search is YouTube (`ytsearchN:query`). Everything happens on the device:
 * no key, no account, no server, the same as the rest of the app.
 */
object SimilarVideos {

    /** One process id for the whole screen, so a running search can be stopped. */
    private const val PROCESS_ID = "temo-similar"

    /** Rows asked for per query. Twenty is what YouTube's own search page shows. */
    const val LIMIT = 20

    /** Words that describe the upload rather than the video. */
    private val NOISE = listOf(
        "1080p", "720p", "480p", "360p", "2160p", "4k", "8k", "hd", "full hd", "fhd", "uhd",
        "x264", "x265", "h264", "h265", "hevc", "aac", "mp4", "mkv", "web-dl", "webdl",
        "webrip", "hdcam", "bluray", "bdrip", "hdtv", "official video", "official audio",
        "lyrics video", "lyric video", "كلمات", "جودة عالية", "جودة", "أون لاين", "اون لاين",
        "مترجم", "مترجمة", "مدبلج", "حصري", "youtube", "يوتيوب", "تحميل", "تنزيل", "download"
    )

    /** Segments of a title that name people rather than the video. */
    private val CREDIT_WORDS = listOf(
        "بطولة", "تمثيل", "إخراج", "اخراج", "تأليف", "قصة", "سيناريو", "حوار",
        "starring", "cast", "directed by", "director", "written by", "produced by"
    )

    /**
     * The search text for a title: links, brackets and quality words out,
     * credit segments dropped, twelve words at most.
     */
    fun cleanTitle(raw: String): String {
        var text = raw
        text = text.replace(Regex("""https?://\S+"""), " ")
        text = text.replace(Regex("""[\[\(\{][^\]\)\}]*[\]\)\}]"""), " ")
        val segments = text.split('|', '•', '·', '\n', '/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { segment ->
                val lower = segment.lowercase(Locale.ROOT)
                CREDIT_WORDS.none { lower.contains(it) }
            }
        var joined = if (segments.isEmpty()) text else segments.joinToString(" ")
        for (word in NOISE) {
            joined = joined.replace(
                Regex(
                    """(?<![\p{L}\p{N}])""" + Regex.escape(word) + """(?![\p{L}\p{N}])""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
        }
        joined = joined.replace(Regex("""[_\-–—]+"""), " ")
        joined = joined.replace(Regex("""\s+"""), " ").trim().trim('.', ',', ':', ';')
        return joined.split(' ').filter { it.isNotBlank() }.take(12).joinToString(" ")
    }

    /**
     * Names that read like a credit line in the title or the description, so
     * the actor field can open with something instead of nothing. He can
     * always type over it.
     */
    fun suggestActors(title: String, description: String): List<String> {
        val text = title + "\n" + description
        val found = LinkedHashSet<String>()
        val pattern = Regex(
            """(?:بطولة|تمثيل|يشارك في البطولة|starring|cast)\s*[:\-]?\s*([^\n|•]{3,160})""",
            RegexOption.IGNORE_CASE
        )
        for (match in pattern.findAll(text)) {
            val names = match.groupValues[1]
                .split(Regex("""\s*[,،&+/]\s*|\s+و\s+|\s+and\s+"""))
                .map { it.trim().trim('.', '-', ':', '"', '\'', '«', '»') }
                .filter { it.length in 3..40 }
                .filter { name -> name.split(' ').size in 1..4 }
                .filter { name -> name.any { it.isLetter() } }
            found.addAll(names)
            if (found.size >= 6) break
        }
        return found.take(6)
    }

    /**
     * Why the last lookup came back empty, in the engine's own words, or null when
     * the engine simply found nothing. Without this a failing search page and a
     * genuine "no matches" looked the same on the screen.
     */
    var lastError: String? = null
        private set

    /** Runs one YouTube search through yt-dlp and returns the rows it found. */
    fun search(query: String, limit: Int = LIMIT): List<SimilarItem> =
        searchWith("ytsearch", query, limit)

    /**
     * Runs any search the engine advertises, by its own prefix (`ytsearch`, `scsearch`
     * and the rest of the table's engine rows). Each call carries its own process id so
     * two searches can run at once without cancelling each other.
     */
    fun searchWith(
        prefix: String,
        query: String,
        limit: Int = LIMIT,
        processId: String = PROCESS_ID
    ): List<SimilarItem> {
        lastError = null
        if (query.isBlank() || prefix.isBlank()) return emptyList()
        val request = YoutubeDLRequest(prefix + limit + ":" + query)
        addSearchOptions(request)
        val response = YoutubeDL.getInstance().execute(request, processId)
        val rows = parseEntries(response.out, "")
        if (rows.isEmpty()) {
            val said = response.err.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .filterNot { it.startsWith("WARNING") }
                .lastOrNull()
            lastError = said
                ?: if (response.exitCode != 0) "exit " + response.exitCode else null
        }
        return rows
    }

    // ---------- category ----------

    /**
     * The categories that say what a scene is about. Only these can be the video's
     * category: body type, hair, tattoos, "HD" and the like describe a performer or a
     * file and would promote unrelated rows, so they are never a category here.
     * Each entry: the label to search, the words a title uses, the tags a site uses.
     */
    private class Subject(val label: String, val titleRx: Regex, val tags: Set<String>)

    private val SUBJECTS = listOf(
        Subject("step mother", Regex("\\bstep[ -]?(mother|mom|mommy|mama)\\b", RegexOption.IGNORE_CASE),
            setOf("stepmom", "stepmother", "step mom", "step mother", "step mommy", "stepmommy", "step mama")),
        Subject("milf", Regex("\\bmilf\\b", RegexOption.IGNORE_CASE), setOf("milf")),
        Subject("stepsister", Regex("\\bstep[ -]?(sister|sis)\\b", RegexOption.IGNORE_CASE),
            setOf("stepsister", "step sister")),
        Subject("teen", Regex("\\bteen\\b", RegexOption.IGNORE_CASE), setOf("teen")),
        Subject("massage", Regex("\\bmassage\\b", RegexOption.IGNORE_CASE), setOf("massage")),
        Subject("lesbian", Regex("\\blesbian\\b", RegexOption.IGNORE_CASE), setOf("lesbian")),
        Subject("anal", Regex("\\banal\\b", RegexOption.IGNORE_CASE), setOf("anal")),
        Subject("threesome", Regex("\\bthreesome\\b", RegexOption.IGNORE_CASE), setOf("threesome")),
        Subject("creampie", Regex("\\bcreampie\\b", RegexOption.IGNORE_CASE), setOf("creampie")),
        Subject("compilation", Regex("\\bcompilation\\b", RegexOption.IGNORE_CASE), setOf("compilation")),
        Subject("interracial", Regex("\\binterracial\\b", RegexOption.IGNORE_CASE), setOf("interracial")),
        Subject("lingerie", Regex("\\blingerie\\b", RegexOption.IGNORE_CASE), setOf("lingerie")),
        Subject("pov", Regex("\\bpov\\b", RegexOption.IGNORE_CASE), setOf("pov")),
        Subject("bdsm", Regex("\\bbdsm\\b", RegexOption.IGNORE_CASE), setOf("bdsm"))
    )

    private fun tagSet(text: String): Set<String> =
        text.split(',').map { it.trim().replace('-', ' ').lowercase() }.filter { it.isNotEmpty() }.toSet()

    private fun subjectsIn(fields: String): Set<String> {
        val values = tagSet(fields)
        return SUBJECTS.filter { subject -> subject.tags.any { it in values } }.map { it.label }.toSet()
    }

    internal data class CategoryMatch(val subject: String, val titleFallback: Boolean = false) {
        val queryTerms: List<String> get() = when {
            titleFallback && subject == "step mother" -> listOf(subject, "stepmom")
            else -> listOf(subject)
        }
    }

    private fun titleSubjects(title: String): Set<String> = SUBJECTS
        .filter { it.titleRx.containsMatchIn(title) }.map { it.label }.toSet()

    private fun broadContext(subject: String): Set<String> = when (subject) {
        "step mother" -> setOf(subject, "milf")
        else -> setOf(subject)
    }

    private fun matchesExactTitleSubject(title: String, subject: String): Boolean {
        val found = titleSubjects(title)
        return subject in found && (found - broadContext(subject)).isEmpty()
    }

    /** Use the original title as evidence if genuinely missing specific metadata. */
    internal fun resolveCategory(title: String, meta: SiteMeta): CategoryMatch? {
        verifiedCategory(title, meta)?.let { return CategoryMatch(it) }
        val found = titleSubjects(title)
        val specific = if ("step mother" in found) "step mother" else found.singleOrNull() ?: return null
        if (specific in setOf("milf", "compilation", "lingerie", "pov")) return null
        if (!matchesExactTitleSubject(title, specific)) return null
        if ((subjectsIn(meta.categories) - broadContext(specific)).isNotEmpty()) return null
        return CategoryMatch(specific, titleFallback = true)
    }

    /** Choose at most one subject, or leave the strict section empty. */
    internal fun verifiedCategory(title: String, meta: SiteMeta): String? {
        val titleSubjects = titleSubjects(title)
        val primary = subjectsIn(meta.categories)
        val secondary = subjectsIn(meta.tags)
        // The broad genre can coexist with the specific subject, but cannot stand in for it.
        if ("step mother" in titleSubjects) {
            val specific = "step mother"
            val broad = setOf("milf", specific)
            if ((titleSubjects - broad).isNotEmpty() || (primary - broad).isNotEmpty()) return null
            return specific.takeIf { it in primary || it in secondary }
        }
        if (titleSubjects.size > 1) return null
        val titleCategory = titleSubjects.singleOrNull()
        if (titleCategory != null) {
            if (primary.any { it != titleCategory }) return null
            return titleCategory.takeIf { it in primary || it in secondary }
        }
        return primary.singleOrNull()
    }

    private fun hasPerformer(item: SimilarItem, performer: String): Boolean {
        val name = performer.trim().replace(Regex("\\s+"), " ")
        if (name.isEmpty()) return false
        val title = item.title.replace(Regex("\\s+"), " ")
        val explicitCredit = performerFromTitle(title)
        if (explicitCredit.isNotBlank()) return explicitCredit.equals(name, ignoreCase = true)
        val wholeName = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(name) + "(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE)
        val channel = item.channel.removePrefix(item.source + " — ").trim()
        return wholeName.containsMatchIn(title) || channel.equals(name, ignoreCase = true)
    }

    /** No source, rank, or search term can put an unverified row in the strict group. */
    internal fun splitPerformerRows(
        rows: List<SimilarItem>, performer: String, category: CategoryMatch?, selfId: String = "", selfUrl: String = ""
    ): Pair<List<SimilarItem>, List<SimilarItem>> {
        val strict = ArrayList<SimilarItem>()
        val other = ArrayList<SimilarItem>()
        fun canonicalHost(url: String): String = try {
            java.net.URI(url).host.orEmpty().lowercase().removePrefix("www.")
        } catch (_: Exception) { "" }
        val originalHost = canonicalHost(selfUrl)
        rows.filterNot {
            it.id == selfId || it.id == "dm:$selfId" || it.url == selfUrl ||
                (selfId.isNotBlank() && originalHost.isNotBlank() && it.id.substringAfterLast(':') == selfId &&
                    canonicalHost(it.url) == originalHost)
        }
            .groupBy { it.url }.values.forEach { variants ->
                val verified = category != null && variants.all {
                    hasPerformer(it, performer) && if (category.titleFallback) {
                        matchesExactTitleSubject(it.title, category.subject) &&
                            (subjectsIn(it.categories) - broadContext(category.subject)).isEmpty()
                    } else {
                        verifiedCategory(it.title, SiteMeta(it.categories, it.tags)) == category.subject
                    }
                }
                (if (verified) strict else other).add(variants.first())
            }
        return strict to other
    }

    internal fun rankStrict(items: List<SimilarItem>, sourceSeconds: Long): List<SimilarItem> {
        fun distance(item: SimilarItem): Long = when {
            sourceSeconds <= 0 -> 0L
            item.durationSec <= 0 -> Long.MAX_VALUE
            else -> kotlin.math.abs(item.durationSec - sourceSeconds)
        }
        return items.sortedWith(compareBy<SimilarItem>(::distance).thenByDescending { it.viewCount.coerceAtLeast(0) })
    }

    private val COPY_WORDS = Regex("[\\p{L}\\p{N}]+")
    private fun copyWords(title: String) = COPY_WORDS.findAll(title.lowercase(java.util.Locale.ROOT))
        .map { it.value }.toList()
    private fun imageIdentity(src: String): String? = try {
        val u = java.net.URI(src)
        val path = u.path.orEmpty()
        val host = u.host.orEmpty().lowercase(java.util.Locale.ROOT)
        if (u.scheme !in setOf("http", "https") || host.isBlank() || path.length < 12 ||
            !path.any { it.isDigit() } || path.contains("default", ignoreCase = true) ||
            path.contains("placeholder", ignoreCase = true)) null else {
            val displayParams = setOf("size", "w", "h", "width", "height", "quality")
            val identityParams = u.rawQuery.orEmpty().split('&').filter {
                it.isNotBlank() && it.substringBefore('=').lowercase(java.util.Locale.ROOT) !in displayParams
            }.sorted().joinToString("&")
            host + path + if (identityParams.isEmpty()) "" else "?" + identityParams
        }
    } catch (_: Exception) { null }

    /** A name, a generic thumbnail, or a similar running time alone is not a duplicate. */
    internal fun sameCrossSiteClip(a: SimilarItem, b: SimilarItem): Boolean {
        fun domain(row: SimilarItem) = try {
            java.net.URI(row.url).host.orEmpty().lowercase(java.util.Locale.ROOT).removePrefix("www.")
        } catch (_: Exception) { "" }
        val host = domain(a)
        if (host.isBlank() || domain(b).isBlank() || host == domain(b)) return false
        val left = copyWords(a.title)
        if (left.size < 5 || left != copyWords(b.title)) return false
        if (a.durationSec <= 0 || b.durationSec <= 0 || kotlin.math.abs(a.durationSec - b.durationSec) > 1) return false
        val image = imageIdentity(a.thumbnail) ?: return false
        return image == imageIdentity(b.thumbnail)
    }

    internal fun withoutCrossSiteCopies(rows: List<SimilarItem>, preferred: List<SimilarItem> = emptyList()): List<SimilarItem> {
        val seen = preferred.toMutableList()
        val output = ArrayList<SimilarItem>()
        for (row in rows) {
            if (seen.none { sameCrossSiteClip(it, row) }) {
                seen.add(row)
                output.add(row)
            }
        }
        return output
    }

    /**
     * The performer an adult title names before its first dash: «Alison Tyler - It's
     * Step mother's day» gives her. Two to four words, no digits, each starting a
     * capital or in Arabic script, so a studio name or a sentence does not pass.
     */
    fun performerFromTitle(title: String): String {
        val parts = title.split(" - ", " – ", " — ")
        if (parts.size < 2) return ""
        val head = parts.first().trim()
        if (head.length !in 3..40) return ""
        if (head.any { it.isDigit() }) return ""
        val words = head.split(' ').filter { it.isNotBlank() }
        if (words.size !in 2..4) return ""
        val looksLikeName = words.all { word ->
            val first = word.first()
            first.isUpperCase() || first in '؀'..'ۿ'
        }
        return if (looksLikeName) head else ""
    }

    /** The source channel's own videos, used when no actor name was given. */
    fun channelVideos(channelId: String, channelName: String, limit: Int = 15): List<SimilarItem> {
        if (!channelId.startsWith("UC")) return emptyList()
        val request = YoutubeDLRequest("https://www.youtube.com/channel/" + channelId + "/videos")
        addSearchOptions(request)
        request.addOption("--playlist-end", limit.toString())
        return parseEntries(YoutubeDL.getInstance().execute(request, PROCESS_ID).out, channelName)
    }

    /** Stops a search that is still running: back, or a second tap. */
    fun cancel() {
        try {
            YoutubeDL.getInstance().destroyProcessById(PROCESS_ID)
        } catch (t: Throwable) {
            // Nothing was running: that is the normal case.
        }
    }

    /** Keeps one row per video id, earlier lists winning, the source video out. */
    fun merge(lists: List<List<SimilarItem>>, excludeId: String): List<SimilarItem> {
        val seen = HashSet<String>()
        if (excludeId.isNotBlank()) seen.add(excludeId)
        val out = ArrayList<SimilarItem>()
        for (list in lists) {
            for (item in list) {
                if (!seen.add(item.id)) continue
                out.add(item)
            }
        }
        return out
    }

    private fun addSearchOptions(request: YoutubeDLRequest) {
        request.addOption("--flat-playlist")
        // --dump-json, not --dump-single-json: one object per line, and it is
        // the option the engine wrapper needs to tolerate a failed entry.
        request.addOption("--dump-json")
        request.addOption("--skip-download")
        request.addOption("--no-warnings")
        request.addOption("--ignore-errors")
        request.addOption("--socket-timeout", "15")
    }

    /**
     * Reads the rows yt-dlp printed: one JSON object per line. A single object
     * that carries an entries array is accepted too, so the parser does not
     * depend on which dump mode the engine chose.
     */
    private fun parseEntries(raw: String, channelFallback: String): List<SimilarItem> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val items = ArrayList<SimilarItem>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("{")) continue
            val entry = try {
                JSONObject(trimmed)
            } catch (e: Exception) {
                continue
            }
            val entries = entry.optJSONArray("entries")
            if (entries != null) {
                for (i in 0 until entries.length()) {
                    val row = entries.optJSONObject(i) ?: continue
                    addRow(items, row, channelFallback)
                }
                continue
            }
            addRow(items, entry, channelFallback)
        }
        return items
    }

    private fun addRow(items: MutableList<SimilarItem>, entry: JSONObject, channelFallback: String) {
        val id = entry.optString("id").trim()
        if (id.isEmpty()) return
        val title = entry.optString("title").ifBlank { entry.optString("fulltitle") }.trim()
        if (title.isEmpty()) return
        val channel = entry.optString("channel").ifBlank {
            entry.optString("uploader").ifBlank {
                // Some search pages name the creator only here.
                entry.optJSONArray("creators")?.optString(0).orEmpty().ifBlank { channelFallback }
            }
        }
        items.add(
            SimilarItem(
                id = id,
                title = title,
                channel = channel,
                durationSec = number(entry, "duration"),
                viewCount = number(entry, "view_count"),
                thumbnail = thumbnailOf(entry, id)
            )
        )
    }

    private fun number(entry: JSONObject, key: String): Long =
        (entry.opt(key) as? Number)?.toLong() ?: 0L

    private fun thumbnailOf(entry: JSONObject, id: String): String {
        val thumbs = entry.optJSONArray("thumbnails")
        if (thumbs != null) {
            for (i in thumbs.length() - 1 downTo 0) {
                val url = thumbs.optJSONObject(i)?.optString("url").orEmpty()
                if (url.startsWith("http")) return url
            }
        }
        val single = entry.optString("thumbnail")
        if (single.startsWith("http")) return single
        // YouTube's own still for the id: always there, always the same size.
        return "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg"
    }
}
