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
 * «فيديوهات مشابهة»: paste a link, name the video and the actor, and get the
 * videos YouTube offers for both. A tapped row goes back to the main screen
 * with the link filled in and its qualities fetched, so downloading is one tap.
 */
class SimilarActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_URL = "similar_url"
        private const val PREFS = "temo_similar"
        private const val KEY_STATE = "state"
        private const val SEARCH_TIMEOUT_MS = 30_000L
        private const val FANOUT_LIMIT = 15
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1

        /** Opens the screen with the link the main screen already holds. */
        fun intent(context: Context, url: String): Intent =
            Intent(context, SimilarActivity::class.java).putExtra(EXTRA_URL, url)
    }

    private var sourceNote: String = ""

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
        tvEmpty = findViewById(R.id.tvEmpty)
        searchSpinner = findViewById(R.id.searchSpinner)
        rvSimilar = findViewById(R.id.rvSimilar)
        rvSimilar.layoutManager = LinearLayoutManager(this)
        rvSimilar.adapter = adapter

        etLink.setText(intent.getStringExtra(EXTRA_URL).orEmpty())
        restoreState()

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
        SimilarVideos.cancel()
        setBusy(true)
        rows.clear()
        adapter.notifyDataSetChanged()

        searchJob = lifecycleScope.launch {
            try {
                val identity = withContext(Dispatchers.IO) { Downloader.identify(link) }
                if (etTitle.text.isNullOrBlank()) etTitle.setText(identity.title)
                if (etActor.text.isNullOrBlank()) {
                    SimilarVideos.suggestActors(identity.title, identity.description)
                        .firstOrNull()
                        ?.let { etActor.setText(it) }
                }
                val category = SimilarSources.classify(
                    identity.webpageUrl, identity.uploader, identity.title
                )
                val base = SimilarVideos.cleanTitle(etTitle.text.toString())
                val actor = etActor.text.toString().trim()
                if (base.isBlank()) {
                    setBusy(false)
                    toast(getString(R.string.similar_no_title))
                    return@launch
                }
                // Every reachable source for this category, asked at once, each with
                // its own deadline: one slow site cannot hold the screen and one
                // failing site cannot empty it.
                val outcomes = withContext(Dispatchers.IO) {
                    SimilarFanout.run(this@SimilarActivity, category, base, FANOUT_LIMIT)
                }
                val byName = mergeOutcomes(outcomes)
                sourceNote = sourceSummary(outcomes)
                val second = if (actor.isNotBlank()) {
                    searchGroup(SimilarVideos.cleanTitle(base + " " + actor))
                } else {
                    channelGroup(identity)
                }
                val reason = if (byName.isEmpty() && second.isEmpty()) {
                    outcomes.firstOrNull { it.error != null }?.error ?: SimilarVideos.lastError
                } else {
                    null
                }
                if (reason != null) {
                    // Nothing came back and the engine said why: say it, instead of
                    // showing the empty state as if there were simply no matches.
                    setBusy(false)
                    showError(reason)
                    return@launch
                }
                render(byName, second, actor, identity, category)
                saveState(link, etTitle.text.toString(), etActor.text.toString(), byName, second)
                setBusy(false)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Exception) {
                setBusy(false)
                showError(e.message ?: e.toString())
            }
        }
    }

    /** Rows from every source, each carrying the source that answered, nothing twice. */
    private fun mergeOutcomes(outcomes: List<SourceOutcome>): List<SimilarItem> {
        val seen = HashSet<String>()
        val out = ArrayList<SimilarItem>()
        for (outcome in outcomes) {
            for (item in outcome.items) {
                val key = item.url.ifBlank { item.id }
                if (!seen.add(key)) continue
                val named = if (item.source.isBlank()) item.copy(source = outcome.label) else item
                out.add(
                    if (named.source.isBlank()) named
                    else named.copy(channel = named.source + " — " + named.channel)
                )
            }
        }
        return out
    }

    /** One line naming what answered and with how many rows, and what did not. */
    private fun sourceSummary(outcomes: List<SourceOutcome>): String =
        outcomes.joinToString(" · ") { outcome ->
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

    /** Two lists, the source video out of both and nothing shown twice. */
    private fun render(
        byName: List<SimilarItem>,
        second: List<SimilarItem>,
        actor: String,
        identity: VideoIdentity,
        category: SimilarCategory
    ) {
        val first = SimilarVideos.merge(listOf(byName), identity.videoId)
        val firstIds = first.map { it.id }.toHashSet()
        val other = SimilarVideos.merge(listOf(second), identity.videoId)
            .filter { it.id !in firstIds }

        rows.clear()
        if (first.isNotEmpty()) {
            rows.add(Row.Header(getString(R.string.similar_group_title)))
            first.forEach { rows.add(Row.Item(it)) }
        }
        if (other.isNotEmpty()) {
            val label = if (actor.isNotBlank()) {
                getString(R.string.similar_group_actor, actor)
            } else {
                getString(R.string.similar_group_channel)
            }
            rows.add(Row.Header(label))
            other.forEach { rows.add(Row.Item(it)) }
        }
        adapter.notifyDataSetChanged()

        val total = first.size + other.size
        tvEmpty.visibility = if (total == 0) View.VISIBLE else View.GONE
        // What was routed to, and what could not answer: a source that returns nothing
        // shows up here instead of vanishing from the screen.
        val routed = if (sourceNote.isBlank()) {
            SimilarSources.statusLine(this, category)
        } else {
            sourceNote
        }
        tvStatus.text = when {
            total == 0 -> routed
            routed.isBlank() -> getString(R.string.similar_count, total)
            else -> getString(R.string.similar_count, total) + " · " + routed
        }
        btnBrowser.visibility = View.VISIBLE
    }

    private fun showError(message: String) {
        rows.clear()
        adapter.notifyDataSetChanged()
        tvEmpty.visibility = View.GONE
        tvStatus.text = getString(R.string.similar_error, message)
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
        byName: List<SimilarItem>,
        second: List<SimilarItem>
    ) {
        val state = JSONObject().apply {
            put("link", link)
            put("title", title)
            put("actor", actor)
            put("byName", toJson(byName))
            put("second", toJson(second))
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
            render(
                fromJson(state.optJSONArray("byName")),
                fromJson(state.optJSONArray("second")),
                state.optString("actor"),
                VideoIdentity(
                    title = state.optString("title"),
                    uploader = "",
                    description = "",
                    channelId = "",
                    videoId = "",
                    webpageUrl = state.optString("link")
                ),
                SimilarSources.classify(
                    state.optString("link"), "", state.optString("title")
                )
            )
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
                    thumbnail = o.optString("thumb")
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

    private fun viewsText(views: Long): String {
        if (views <= 0L) return ""
        val short = when {
            views >= 1_000_000 -> String.format(Locale.US, "%.1fM", views / 1_000_000.0)
            views >= 1_000 -> String.format(Locale.US, "%.0fK", views / 1_000.0)
            else -> views.toString()
        }
        return getString(R.string.similar_views, short)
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

        fun bind(item: SimilarItem) {
            title.text = item.title
            meta.text = listOf(item.channel, durationText(item.durationSec), viewsText(item.viewCount))
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            loadThumb(thumb, item.thumbnail)
            itemView.setOnClickListener { openItem(item) }
            itemView.setOnLongClickListener {
                copyLink(item)
                true
            }
        }
    }
}
