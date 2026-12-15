package com.temoogin.temo

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * «فيديوهات مشابهة»: paste a link and the screen shows what is similar to it.
 *
 * The first list is the related list of the video's own page on its own site, read
 * from that site's endpoint (YouTube's watch-next data, Dailymotion's /related). The
 * second is every other site of the same kind, asked with the title and collected
 * into one list. When neither answers, the screen falls back to the name-and-actor
 * search it started with. A tapped row goes back to the main screen with the link
 * filled in and its qualities fetched, so downloading is one tap.
 */
class SimilarActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_URL = "similar_url"
        private const val PREFS = "temo_similar"
        private const val KEY_STATE = "state"
        private const val SEARCH_TIMEOUT_MS = 30_000L
        private const val FANOUT_LIMIT = 15
        private const val RELATED_LIMIT = 20
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1

        /** Opens the screen with the link the main screen already holds. */
        fun intent(context: Context, url: String): Intent =
            Intent(context, SimilarActivity::class.java).putExtra(EXTRA_URL, url)
    }

    private var sourceNote: String = ""

    /** What each source answered, kept for the empty state only: it explains a list
     *  that came back empty. It is never printed under a count. */
    private var sourceFigures: String = ""

    private sealed class Row {
        class Header(val text: String) : Row()
        class Item(val item: SimilarItem) : Row()
    }

    private lateinit var app: TemoApp
    private lateinit var etLink: EditText
    private lateinit var etTitle: EditText
    private lateinit var etActor: EditText
    private lateinit var btnSearch: Button
    private lateinit var btnPaste: Button
    private lateinit var btnBrowser: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvNote: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var searchSpinner: ProgressBar
    private lateinit var rvSimilar: RecyclerView

    private val rows = ArrayList<Row>()
    private val adapter = SimilarAdapter()
    private val thumbs = ConcurrentHashMap<String, Bitmap>()
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_similar)
        app = application as TemoApp

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        etLink = findViewById(R.id.etLink)
        etTitle = findViewById(R.id.etTitle)
        etActor = findViewById(R.id.etActor)
        btnSearch = findViewById(R.id.btnSearch)
        btnPaste = findViewById(R.id.btnPaste)
        btnBrowser = findViewById(R.id.btnBrowser)
        tvStatus = findViewById(R.id.tvStatus)
        tvNote = findViewById(R.id.tvNote)
        tvEmpty = findViewById(R.id.tvEmpty)
        searchSpinner = findViewById(R.id.searchSpinner)
        rvSimilar = findViewById(R.id.rvSimilar)
        rvSimilar.layoutManager = LinearLayoutManager(this)
        rvSimilar.adapter = adapter

        val incoming = intent.getStringExtra(EXTRA_URL).orEmpty().trim()
        etLink.setText(incoming)
        if (incoming.isBlank()) {
            restoreState()
        } else {
            // Opened with a link: show what is similar to it at once, without a tap.
            etTitle.setText("")
            etActor.setText("")
            searchWhenReady()
        }

        btnPaste.setOnClickListener { pasteLink() }
        btnSearch.setOnClickListener { startSearch() }
        btnBrowser.setOnClickListener { openYouTubeSearch() }
    }

    override fun onDestroy() {
        searchJob?.cancel()
        SimilarVideos.cancel()
        super.onDestroy()
    }

    // ---------- search ----------

    private fun startSearch() {
        val link = etLink.text.toString().trim()
        if (link.isEmpty()) {
            toast(getString(R.string.err_empty_url))
            return
        }
        if (!app.engineReady) {
            toast(getString(R.string.similar_engine))
            return
        }
        if (searchJob?.isActive == true) return
        val enteredActor = etActor.text.toString().trim()
        SimilarVideos.cancel()
        setBusy(true)
        rows.clear()
        adapter.notifyDataSetChanged()
        sourceNote = ""
        sourceFigures = ""

        searchJob = lifecycleScope.launch {
            try {
                val identity = withContext(Dispatchers.IO) { EpornerHandling.identifyForSimilarity(link) }
                if (identity.fallbackSiteMeta != null) sourceNote = getString(R.string.similar_eporner_public_metadata)
                if (etTitle.text.isNullOrBlank()) etTitle.setText(identity.title)
                if (etActor.text.isNullOrBlank()) {
                    SimilarVideos.suggestActors(identity.title, identity.description)
                        .firstOrNull()
                        ?.let { etActor.setText(it) }
                }
                val title = etTitle.text.toString()
                val base = SimilarVideos.cleanTitle(title)
                val actor = etActor.text.toString().trim()
                if (base.isBlank()) {
                    setBusy(false)
                    toast(getString(R.string.similar_no_title))
                    return@launch
                }
                val original = SimilarItem(
                    id = identity.videoId.ifBlank { "original" }, title = identity.title,
                    channel = identity.uploader, durationSec = identity.durationSec,
                    viewCount = identity.viewCount, thumbnail = identity.thumbnail, link = identity.webpageUrl
                )
                val category = SimilarSources.classify(
                    this@SimilarActivity,
                    identity.webpageUrl,
                    identity.uploader,
                    identity.title,
                    identity.extractorKey
                )
                // An adult link is answered by adult sites only: the general sites
                // have nothing to do with it, and their results were the noise.
                val adult = category == SimilarCategory.ADULT

                // Derive the strict performer from the linked video, not an edited query.
                // A name the user enters still chooses which performer to search for.
                val fromTitle = if (adult) SimilarVideos.performerFromTitle(identity.title) else ""
                val sitePerformer = if (adult && fromTitle.isBlank() &&
                    identity.extractorKey.lowercase(Locale.ROOT).startsWith("pornhub")) {
                    withContext(Dispatchers.IO) { SimilarHttp.pornhubPerformers(identity.videoId).singleOrNull().orEmpty() }
                } else ""
                val originalPerformer = fromTitle.ifBlank { sitePerformer }
                val performer = if (adult) enteredActor.ifBlank { originalPerformer } else actor
                // The strict section means the performer of this link. A manual search can show
                // other results, but cannot redefine who the linked video credits.
                val strictPerformer = originalPerformer
                var matchedCategory: SimilarVideos.CategoryMatch? = null
                if (adult && performer.isBlank()) {
                    val said = getString(R.string.similar_no_performer)
                    sourceNote = if (sourceNote.isBlank()) said else said + " · " + sourceNote
                }

                // 1. The video's own page, on its own site. This is the list the page
                //    itself shows beside the video, not a search for its name.
                val site = SimilarRelated.siteOf(identity.webpageUrl)
                val related = if (site != null) {
                    withContext(Dispatchers.IO) {
                        withTimeout(SEARCH_TIMEOUT_MS) {
                            SimilarRelated.fetch(site, identity.videoId, RELATED_LIMIT)
                        }
                    }
                } else {
                    emptyList()
                }

                // 2. The performer's own videos first, by her name and kept only where
                //    the site puts her name on the row.
                val byPerformer = if (performer.isNotBlank()) {
                    withContext(Dispatchers.IO) {
                        if (adult) {
                            // Her name plus the video's category first, then her name alone.
                            // Every adult site that answers is asked, and each row is kept
                            // only where it carries her name.
                            val host = identity.webpageUrl.substringAfter("://", identity.webpageUrl)
                                .substringBefore('/').removePrefix("www.")
                            val siteTags = identity.fallbackSiteMeta ?: SimilarHttp.categoriesOf(
                                identity.extractorKey, host, identity.videoId, identity.title
                            )
                            matchedCategory = SimilarVideos.resolveCategory(identity.title, siteTags)
                            val both = ArrayList<SimilarItem>()
                            for (term in matchedCategory?.queryTerms.orEmpty()) {
                                both.addAll(
                                    mergeOutcomes(
                                        SimilarFanout.run(
                                            this@SimilarActivity,
                                            SimilarCategory.ADULT,
                                            performer + " " + term,
                                            FANOUT_LIMIT,
                                            emptySet(),
                                            performer
                                        )
                                    )
                                )
                            }
                            val alone = mergeOutcomes(
                                SimilarFanout.run(
                                    this@SimilarActivity,
                                    SimilarCategory.ADULT,
                                    performer,
                                    FANOUT_LIMIT,
                                    emptySet(),
                                    performer
                                )
                            )
                            both + alone
                        } else {
                            withTimeout(SEARCH_TIMEOUT_MS) {
                                SimilarVideos.searchWith(
                                    "ytsearch",
                                    SimilarVideos.cleanTitle(performer),
                                    FANOUT_LIMIT,
                                    "temo-similar-lead"
                                )
                            }
                        }
                    }
                } else {
                    emptyList()
                }

                if (adult && performer.isNotBlank()) {
                    val said = when {
                        matchedCategory == null -> getString(R.string.similar_no_category)
                        matchedCategory?.titleFallback == true -> getString(R.string.similar_title_category)
                        else -> null
                    }
                    if (said != null) {
                        sourceNote = if (sourceNote.isBlank()) said else said + " · " + sourceNote
                    }
                }

                // 3. Every other site of the same kind, asked at once with the title,
                //    collected into one list. The source's own site is left out here:
                //    its list is the one above.
                val skip = if (site != null) setOf(site.rowId) else emptySet()
                val outcomes = withContext(Dispatchers.IO) {
                    SimilarFanout.run(this@SimilarActivity, category, base, FANOUT_LIMIT, skip)
                }
                val others = mergeOutcomes(outcomes)
                sourceFigures = sourceSummary(outcomes)
                if (site == null) {
                    val host = identity.webpageUrl.substringAfter("://", identity.webpageUrl)
                        .substringBefore('/')
                    if (host.isNotBlank()) {
                        val said = getString(R.string.similar_no_related_site, host)
                        sourceNote = if (sourceNote.isBlank()) said else said + " · " + sourceNote
                    }
                }

                // 3. Nothing similar anywhere: the name and actor search, as before.
                val fellBack = related.isEmpty() && others.isEmpty()
                var byName: List<SimilarItem> = emptyList()
                var second: List<SimilarItem> = emptyList()
                if (fellBack && !adult) {
                    val all = withContext(Dispatchers.IO) {
                        SimilarFanout.run(this@SimilarActivity, category, base, FANOUT_LIMIT)
                    }
                    byName = mergeOutcomes(all)
                    sourceFigures = sourceSummary(all)
                    // The performer's list already ran above; the channel is the other
                    // thing worth showing when the type search found nothing.
                    second = channelGroup(identity)
                }

                if (original.title.isBlank() && byPerformer.isEmpty() && related.isEmpty() && others.isEmpty() &&
                    byName.isEmpty() && second.isEmpty()) {
                    val reason = if (adult) {
                        null
                    } else {
                        outcomes.firstOrNull { it.error != null }?.error ?: SimilarVideos.lastError
                    }
                    setBusy(false)
                    when {
                        reason != null -> showError(reason)
                        adult -> showAdultEmpty()
                        else -> showEmptyState(category)
                    }
                    return@launch
                }

                val sections = ArrayList<Pair<String, List<SimilarItem>>>()
                sections.add(getString(R.string.similar_group_original) to listOf(original))
                val seen = hashSetOf(original.url)
                val selected = arrayListOf(original)
                val selfIds = setOf(identity.videoId, "dm:" + identity.videoId)
                fun addSection(label: String, items: List<SimilarItem>) {
                    val fresh = ArrayList<SimilarItem>()
                    for (item in items) {
                        val key = item.url.ifBlank { item.id }
                        if (key in selfIds || item.id in selfIds) continue
                        if (!seen.add(key)) continue
                        if (selected.any { SimilarVideos.sameCrossSiteClip(it, item) }) continue
                        fresh.add(item)
                        selected.add(item)
                    }
                    if (fresh.isNotEmpty()) sections.add(label to fresh)
                }
                if (adult) {
                    sections.addAll(adultSections(byPerformer + related + others, strictPerformer,
                        matchedCategory, identity.videoId, identity.webpageUrl, original))
                } else {
                    if (performer.isNotBlank()) {
                        addSection(getString(R.string.similar_group_actor, performer), byPerformer)
                    }
                    addSection(
                        if (site != null) getString(R.string.similar_group_site, site.label)
                        else getString(R.string.similar_group_related),
                        related
                    )
                    addSection(getString(R.string.similar_group_other), others)
                    if (fellBack) {
                        addSection(getString(R.string.similar_group_title), byName)
                        addSection(getString(R.string.similar_group_channel), second)
                    }
                }

                render(sections, category)
                saveState(link, title, actor, sections, category)
                setBusy(false)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Exception) {
                setBusy(false)
                showError(if (EpornerHandling.isMetadataReset(link, e.message))
                    getString(R.string.eporner_metadata_reset) else e.message ?: e.toString())
            }
        }
    }

    /** Rows from every source, each carrying the source that answered, nothing twice. */
    private fun mergeOutcomes(outcomes: List<SourceOutcome>): List<SimilarItem> {
        val seen = HashSet<String>()
        val out = ArrayList<SimilarItem>()
        for (outcome in outcomes) {
            for (item in outcome.items) {
                if (EpornerHandling.excludeSuggestion(item)) continue
                val key = item.url.ifBlank { item.id }
                if (!seen.add(key)) continue
                val named = if (item.source.isBlank()) item.copy(source = outcome.label) else item
                out.add(
                    when {
                        named.source.isBlank() -> named
                        named.channel.isBlank() -> named.copy(channel = named.source)
                        else -> named.copy(channel = named.source + " — " + named.channel)
                    }
                )
            }
        }
        return out
    }

    /**
     * One line naming what answered with rows, and what failed. A source that
     * answered with nothing is left out: on a phone line the zeros crowd out the
     * counts that mean something.
     */
    private fun sourceSummary(outcomes: List<SourceOutcome>): String =
        outcomes.filter { it.error != null || it.items.isNotEmpty() }
            .joinToString(" · ") { outcome ->
                if (outcome.error != null) outcome.label + " تعذّر"
                else outcome.label + " " + outcome.items.size
            }

    private suspend fun searchGroup(query: String): List<SimilarItem> =
        withContext(Dispatchers.IO) {
            withTimeout(SEARCH_TIMEOUT_MS) { SimilarVideos.search(query) }
        }

    private suspend fun channelGroup(identity: VideoIdentity): List<SimilarItem> =
        withContext(Dispatchers.IO) {
            withTimeout(SEARCH_TIMEOUT_MS) {
                SimilarVideos.channelVideos(identity.channelId, identity.uploader)
            }
        }

    internal fun adultSections(rows: List<SimilarItem>, performer: String, subject: SimilarVideos.CategoryMatch?,
        selfId: String = "", selfUrl: String = "", original: SimilarItem? = null): List<Pair<String, List<SimilarItem>>> {
        val (matched, rest) = SimilarVideos.splitPerformerRows(rows.filterNot(EpornerHandling::excludeSuggestion),
            performer, subject, selfId, selfUrl)
        val sourceRow = listOfNotNull(original)
        val strict = SimilarVideos.withoutCrossSiteCopies(matched, sourceRow)
        val other = SimilarVideos.withoutCrossSiteCopies(rest, sourceRow + strict)
        return listOf(
            getString(if (strict.isEmpty()) R.string.similar_group_strict_empty
                else R.string.similar_group_strict) to strict,
            getString(R.string.similar_group_unverified) to other
        )
    }

    /** One list of labelled sections: same site, other sites, and the fallback. */
    private fun render(
        sections: List<Pair<String, List<SimilarItem>>>,
        category: SimilarCategory
    ) {
        rows.clear()
        var total = 0
        val originalLabel = getString(R.string.similar_group_original)
        val strictLabel = getString(R.string.similar_group_strict)
        val emptyStrictLabel = getString(R.string.similar_group_strict_empty)
        for ((label, items) in sections) {
            val originalSection = label == originalLabel
            val visible = if (originalSection) items else items.filterNot(EpornerHandling::excludeSuggestion)
            if (visible.isEmpty() && label !in setOf(strictLabel, emptyStrictLabel)) continue
            rows.add(Row.Header(if (label == strictLabel && visible.isEmpty()) emptyStrictLabel else label))
            visible.forEach { rows.add(Row.Item(it)) }
            if (!originalSection) total += visible.size
        }
        adapter.notifyDataSetChanged()

        tvEmpty.setText(R.string.similar_empty)
        tvEmpty.visibility = if (total == 0) View.VISIBLE else View.GONE
        // The count and nothing else. The names and figures of the sources that
        // answered used to trail it, and on a phone line they crowded out the one
        // number that matters. A source that could not answer is not worth a name
        // here either: the list already shows what did answer.
        tvStatus.text = if (total == 0) {
            if (sourceNote.isNotBlank()) {
                sourceNote
            } else {
                SimilarSources.statusLine(this, category)
            }
        } else {
            getString(R.string.similar_count, total)
        }
        showNote(if (total == 0) "" else sourceNote)
        // The browser button offers the YouTube search, which is no help on an
        // adult link: that branch has its own sites and no YouTube list.
        btnBrowser.visibility = if (category == SimilarCategory.ADULT) View.GONE else View.VISIBLE
    }

    /** A short line under the count: what happened, never which sources answered. */
    private fun showNote(text: String) {
        tvNote.text = text
        tvNote.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    /** An adult link, and no adult source answered: say so, offer no YouTube detour. */
    private fun showAdultEmpty() {
        rows.clear()
        adapter.notifyDataSetChanged()
        tvEmpty.setText(R.string.similar_adult_empty)
        tvEmpty.visibility = View.VISIBLE
        tvStatus.text = sourceNote
        showNote("")
        btnBrowser.visibility = View.GONE
    }

    /** Nothing came back at all, and no source said why: the plain empty state. */
    private fun showEmptyState(category: SimilarCategory) {
        rows.clear()
        adapter.notifyDataSetChanged()
        tvEmpty.setText(R.string.similar_empty)
        tvEmpty.visibility = View.VISIBLE
        tvStatus.text = if (sourceNote.isNotBlank()) {
            sourceNote
        } else if (sourceFigures.isNotBlank()) {
            sourceFigures
        } else {
            SimilarSources.statusLine(this, category)
        }
        showNote("")
        btnBrowser.visibility = View.VISIBLE
    }

    private fun showError(message: String) {
        rows.clear()
        adapter.notifyDataSetChanged()
        tvEmpty.visibility = View.GONE
        tvStatus.text = getString(R.string.similar_error, message)
        showNote("")
        btnBrowser.visibility = View.VISIBLE
    }

    private fun setBusy(busy: Boolean) {
        btnSearch.isEnabled = !busy
        btnPaste.isEnabled = !busy
        etLink.isEnabled = !busy
        searchSpinner.visibility = if (busy) View.VISIBLE else View.GONE
        if (busy) {
            tvEmpty.visibility = View.GONE
            tvStatus.text = getString(R.string.similar_searching)
            showNote("")
        }
    }

    // ---------- actions ----------

    private fun pasteLink() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        if (text.isNullOrBlank()) {
            toast(getString(R.string.clipboard_empty))
        } else {
            etLink.setText(text.trim())
            etLink.setSelection(etLink.text.length)
            etTitle.setText("")
            etActor.setText("")
            searchWhenReady()
        }
    }

    /**
     * A search needs the engine, and on a cold start it is still unpacking. Wait for
     * it rather than dropping the link the user just pasted, then run once.
     */
    private fun searchWhenReady() {
        if (app.engineReady) {
            startSearch()
            return
        }
        lifecycleScope.launch {
            var waited = 0
            while (!app.engineReady && app.engineError == null && waited < 30_000) {
                kotlinx.coroutines.delay(500)
                waited += 500
            }
            if (app.engineReady && !isFinishing && !isDestroyed) startSearch()
        }
    }

    /** The same search, in the browser, for when YouTube refuses the engine. */
    private fun openYouTubeSearch() {
        val query = etTitle.text.toString().trim().ifBlank { etLink.text.toString().trim() }
        val url = "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast(getString(R.string.err_no_browser, url))
        }
    }

    /** Hands the chosen link to the main screen, which fetches its qualities. */
    private fun openItem(item: SimilarItem) {
        try {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = Uri.parse(item.url)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            )
            finish()
        } catch (e: Exception) {
            toast(getString(R.string.err_no_browser, item.url))
        }
    }

    private fun copyLink(item: SimilarItem) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(item.title, item.url))
        toast(getString(R.string.similar_copied))
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    // ---------- saved list ----------

    private fun saveState(
        link: String,
        title: String,
        actor: String,
        sections: List<Pair<String, List<SimilarItem>>>,
        category: SimilarCategory
    ) {
        val array = JSONArray()
        for ((label, items) in sections) {
            array.put(
                JSONObject().apply {
                    put("label", label)
                    put("items", toJson(items))
                }
            )
        }
        val state = JSONObject().apply {
            put("link", link)
            put("title", title)
            put("actor", actor)
            put("sections", array)
            if (category == SimilarCategory.ADULT) put("strictAdultSections", true)
        }
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit().putString(KEY_STATE, state.toString()).apply()
    }

    private fun restoreState() {
        val raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_STATE, null) ?: return
        try {
            val state = JSONObject(raw)
            if (etLink.text.isNullOrBlank()) etLink.setText(state.optString("link"))
            etTitle.setText(state.optString("title"))
            etActor.setText(state.optString("actor"))
            val sections = ArrayList<Pair<String, List<SimilarItem>>>()
            val array = state.optJSONArray("sections")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val row = array.optJSONObject(i) ?: continue
                    val items = fromJson(row.optJSONArray("items"))
                    if (items.isNotEmpty() || state.optBoolean("strictAdultSections"))
                        sections.add(row.optString("label") to items)
                }
            } else {
                // A list saved before sections existed: the two lists it had.
                val byName = fromJson(state.optJSONArray("byName"))
                val second = fromJson(state.optJSONArray("second"))
                if (byName.isNotEmpty()) {
                    sections.add(getString(R.string.similar_group_title) to byName)
                }
                if (second.isNotEmpty()) {
                    sections.add(getString(R.string.similar_group_channel) to second)
                }
            }
            val category = SimilarSources.classify(this, state.optString("link"), "", state.optString("title"))
            val strictSession = state.optBoolean("strictAdultSections")
            // Old sessions had mixed sections and omitted evidence. Keep those rows below an
            // empty strict section until a new search can confirm them.
            render(when {
                category != SimilarCategory.ADULT -> sections
                !strictSession -> adultSections(sections.flatMap { it.second }, "", null)
                else -> sections
            }, category)

        } catch (e: Exception) {
            // A saved list that will not parse is not worth a crash.
        }
    }

    private fun toJson(items: List<SimilarItem>): JSONArray {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("channel", item.channel)
                    put("duration", item.durationSec)
                    put("views", item.viewCount)
                    put("thumb", item.thumbnail)
                    put("link", item.link)
                    put("source", item.source)
                    put("extra", item.extra)
                }
            )
        }
        return arr
    }

    private fun fromJson(arr: JSONArray?): List<SimilarItem> {
        if (arr == null) return emptyList()
        val items = ArrayList<SimilarItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            items.add(
                SimilarItem(
                    id = id,
                    title = o.optString("title"),
                    channel = o.optString("channel"),
                    durationSec = o.optLong("duration"),
                    viewCount = o.optLong("views"),
                    thumbnail = o.optString("thumb"),
                    link = o.optString("link"),
                    source = o.optString("source"),
                    extra = o.optString("extra")
                )
            )
        }
        return items
    }

    // ---------- formatting and images ----------

    private fun durationText(seconds: Long): String {
        if (seconds <= 0L) return ""
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val rest = seconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, rest)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, rest)
        }
    }

    private fun statsText(item: SimilarItem): String {
        val duration = durationText(item.durationSec)
        val views = if (item.viewCount > 0) {
            java.text.NumberFormat.getIntegerInstance(resources.configuration.locales[0]).format(item.viewCount)
        } else ""
        val unavailable = getString(R.string.similar_metadata_unknown)
        return getString(R.string.similar_stats, duration.ifBlank { unavailable }, views.ifBlank { unavailable })
    }

    /** Small thumbnail loader: the app carries no image library. */
    private fun loadThumb(image: ImageView, url: String) {
        image.tag = url
        val cached = thumbs[url]
        if (cached != null) {
            image.setImageBitmap(cached)
            return
        }
        image.setImageDrawable(null)
        if (url.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = try {
                fetch(url)
            } catch (e: Exception) {
                null
            }
            if (bitmap != null) {
                thumbs[url] = bitmap
                withContext(Dispatchers.Main) {
                    if (image.tag == url) image.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun fetch(url: String): Bitmap? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            instanceFollowRedirects = true
        }
        try {
            if (connection.responseCode !in 200..299) return null
            val bytes = connection.inputStream.use { it.readBytes() }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } finally {
            connection.disconnect()
        }
    }

    // ---------- list ----------

    private inner class SimilarAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        override fun getItemCount(): Int = rows.size

        override fun getItemViewType(position: Int): Int =
            if (rows[position] is Row.Header) TYPE_HEADER else TYPE_ITEM

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_HEADER) {
                HeaderHolder(inflater.inflate(R.layout.item_similar_header, parent, false))
            } else {
                ItemHolder(inflater.inflate(R.layout.item_similar, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is Row.Header -> (holder as HeaderHolder).bind(row.text)
                is Row.Item -> (holder as ItemHolder).bind(row.item)
            }
        }
    }

    private class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val label: TextView = view.findViewById(R.id.tvHeader)

        fun bind(text: String) {
            label.text = text
        }
    }

    private inner class ItemHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumb: ImageView = view.findViewById(R.id.ivThumb)
        private val title: TextView = view.findViewById(R.id.tvTitle)
        private val meta: TextView = view.findViewById(R.id.tvMeta)
        private val stats: TextView = view.findViewById(R.id.tvStats)

        fun bind(item: SimilarItem) {
            title.text = item.title
            meta.text = item.channel
            meta.visibility = if (item.channel.isBlank()) View.GONE else View.VISIBLE
            stats.text = statsText(item)
            loadThumb(thumb, item.thumbnail)
            itemView.setOnClickListener { openItem(item) }
            itemView.setOnLongClickListener {
                copyLink(item)
                true
            }
        }
    }
}
