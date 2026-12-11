package com.temoogin.temo

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.Spinner
import androidx.appcompat.widget.SwitchCompat
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var app: TemoApp

    private lateinit var tvEngineStatus: TextView
    private lateinit var btnUpdateEngine: Button
    private lateinit var etUrl: EditText
    private lateinit var btnPaste: Button
    private lateinit var btnFetch: Button
    private lateinit var tvVideoTitle: TextView
    private lateinit var tvVideoMeta: TextView
    private lateinit var switchAudioOnly: SwitchCompat
    private lateinit var layoutAudioFormat: View
    private lateinit var spinnerAudioFormat: Spinner
    private lateinit var rvFormats: RecyclerView
    private lateinit var switchClip: SwitchCompat
    private lateinit var etClipStart: EditText
    private lateinit var etClipEnd: EditText
    private lateinit var btnDownload: Button
    private lateinit var btnCancel: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var tvProgress: TextView
    private lateinit var tvHistoryEmpty: TextView
    private lateinit var rvHistory: RecyclerView
    private lateinit var btnClearHistory: Button

    private var currentMeta: VideoMeta? = null
    private var displayedFormats: List<FormatOption> = emptyList()
    private var selectedFormat: FormatOption? = null
    private var isDownloading = false

    private val formatAdapter = FormatAdapter { option ->
        selectedFormat = option
    }
    private val historyAdapter = HistoryAdapter(
        onOpen = { openFile(it) },
        onShare = { shareFile(it) },
        onDelete = {
            HistoryStore.remove(this, it.path)
            refreshHistory()
        }
    )

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Start the download either way; the foreground service still runs,
        // only its notification may stay hidden without the permission.
        startDownloadService()
    }

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                DownloadService.BROADCAST_PROGRESS -> {
                    val pct = intent.getIntExtra(DownloadService.EXTRA_PROGRESS, 0)
                    val eta = intent.getLongExtra(DownloadService.EXTRA_ETA, -1)
                    showProgress(pct, eta)
                }
                DownloadService.BROADCAST_DONE -> {
                    val file = intent.getStringExtra(DownloadService.EXTRA_FILE)
                    val title = intent.getStringExtra(DownloadService.EXTRA_TITLE)
                    isDownloading = false
                    showProgress(100, -1)
                    setDownloadingUi(false)
                    refreshHistory()
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.download_done) + ": " + (title ?: file),
                        Toast.LENGTH_LONG
                    ).show()
                }
                DownloadService.BROADCAST_ERROR -> {
                    val err = intent.getStringExtra(DownloadService.EXTRA_ERROR)
                    isDownloading = false
                    setDownloadingUi(false)
                    progressBar.visibility = View.GONE
                    tvProgress.text = getString(R.string.err_download_failed, err ?: "")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        app = application as TemoApp
        bindViews()
        setupLists()
        setupListeners()
        watchEngineStatus()
        refreshHistory()
        handleSharedIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleSharedIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updateEngineStatusText()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(downloadReceiver)
        } catch (e: Exception) {
            // Receiver was never registered.
        }
        super.onDestroy()
    }

    // ---------- setup ----------

    private fun bindViews() {
        tvEngineStatus = findViewById(R.id.tvEngineStatus)
        btnUpdateEngine = findViewById(R.id.btnUpdateEngine)
        etUrl = findViewById(R.id.etUrl)
        btnPaste = findViewById(R.id.btnPaste)
        btnFetch = findViewById(R.id.btnFetch)
        tvVideoTitle = findViewById(R.id.tvVideoTitle)
        tvVideoMeta = findViewById(R.id.tvVideoMeta)
        switchAudioOnly = findViewById(R.id.switchAudioOnly)
        layoutAudioFormat = findViewById(R.id.layoutAudioFormat)
        spinnerAudioFormat = findViewById(R.id.spinnerAudioFormat)
        rvFormats = findViewById(R.id.rvFormats)
        switchClip = findViewById(R.id.switchClip)
        etClipStart = findViewById(R.id.etClipStart)
        etClipEnd = findViewById(R.id.etClipEnd)
        btnDownload = findViewById(R.id.btnDownload)
        btnCancel = findViewById(R.id.btnCancel)
        progressBar = findViewById(R.id.progressBar)
        tvProgress = findViewById(R.id.tvProgress)
        tvHistoryEmpty = findViewById(R.id.tvHistoryEmpty)
        rvHistory = findViewById(R.id.rvHistory)
        btnClearHistory = findViewById(R.id.btnClearHistory)

        val audioFormats = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("mp3", "m4a")
        )
        spinnerAudioFormat.adapter = audioFormats
    }

    private fun setupLists() {
        rvFormats.layoutManager = LinearLayoutManager(this)
        rvFormats.adapter = formatAdapter
        rvHistory.layoutManager = LinearLayoutManager(this)
        rvHistory.adapter = historyAdapter
    }

    private fun setupListeners() {
        btnPaste.setOnClickListener { pasteFromClipboard() }
        btnFetch.setOnClickListener { fetchFormats() }
        btnUpdateEngine.setOnClickListener { updateEngine() }

        switchAudioOnly.setOnCheckedChangeListener { _, _ ->
            layoutAudioFormat.visibility =
                if (switchAudioOnly.isChecked) View.VISIBLE else View.GONE
            rebuildFormatList()
        }

        switchClip.setOnCheckedChangeListener { _, checked ->
            etClipStart.visibility = if (checked) View.VISIBLE else View.GONE
            etClipEnd.visibility = if (checked) View.VISIBLE else View.GONE
        }

        btnDownload.setOnClickListener { onDownloadClicked() }
        btnCancel.setOnClickListener {
            val intent = Intent(this, DownloadService::class.java)
                .setAction(DownloadService.ACTION_CANCEL)
            startService(intent)
            isDownloading = false
            setDownloadingUi(false)
            progressBar.visibility = View.GONE
            tvProgress.text = getString(R.string.download_cancelled)
        }
        btnClearHistory.setOnClickListener {
            HistoryStore.clear(this)
            refreshHistory()
        }
    }

    // ---------- engine ----------

    private fun watchEngineStatus() {
        updateEngineStatusText()
        lifecycleScope.launch {
            repeat(60) {
                if (app.engineReady || app.engineError != null) return@launch
                delay(500)
                updateEngineStatusText()
            }
            updateEngineStatusText()
        }
    }

    private fun updateEngineStatusText() {
        tvEngineStatus.text = when {
            app.engineReady -> {
                val v = try {
                    YoutubeDL.getInstance().version(applicationContext)
                } catch (e: Exception) {
                    null
                }
                if (v != null) getString(R.string.engine_ready_version, v)
                else getString(R.string.engine_ready)
            }
            app.engineError != null -> getString(R.string.engine_error, app.engineError ?: "")
            else -> getString(R.string.engine_preparing)
        }
    }

    private fun updateEngine() {
        btnUpdateEngine.isEnabled = false
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val status = YoutubeDL.getInstance()
                    .updateYoutubeDL(this@MainActivity, YoutubeDL.UpdateChannel.STABLE)
                withContext(Dispatchers.Main) {
                    val msg = when (status) {
                        YoutubeDL.UpdateStatus.DONE -> getString(R.string.update_done)
                        YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> getString(R.string.update_latest)
                        null -> getString(R.string.update_failed)
                    }
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    updateEngineStatusText()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.update_failed),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                withContext(Dispatchers.Main) { btnUpdateEngine.isEnabled = true }
            }
        }
    }

    // ---------- fetch ----------

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!text.isNullOrBlank()) {
            etUrl.setText(text)
            etUrl.setSelection(text.length)
        } else {
            Toast.makeText(this, R.string.clipboard_empty, Toast.LENGTH_SHORT).show()
        }
    }

    private fun fetchFormats() {
        val url = etUrl.text.toString().trim()
        if (url.isEmpty()) {
            Toast.makeText(this, R.string.err_empty_url, Toast.LENGTH_SHORT).show()
            return
        }
        if (!app.engineReady) {
            Toast.makeText(this, R.string.engine_not_ready, Toast.LENGTH_SHORT).show()
            return
        }
        btnFetch.isEnabled = false
        tvVideoTitle.text = getString(R.string.fetching)
        lifecycleScope.launch {
            try {
                val meta = withContext(Dispatchers.IO) { Downloader.fetchFormats(url) }
                currentMeta = meta
                tvVideoTitle.text = meta.title
                val dur = if (meta.durationSec > 0) formatDuration(meta.durationSec) else "—"
                tvVideoMeta.text = if (meta.uploader.isNotBlank()) {
                    "${meta.uploader} • $dur"
                } else {
                    dur
                }
                rebuildFormatList()
            } catch (e: YoutubeDLException) {
                tvVideoTitle.text = ""
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.err_fetch_failed, e.message ?: ""),
                    Toast.LENGTH_LONG
                ).show()
            } catch (e: Exception) {
                tvVideoTitle.text = ""
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.err_fetch_failed, e.message ?: ""),
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                btnFetch.isEnabled = true
            }
        }
    }

    /** Shows video formats, or audio-only formats when the switch is on. */
    private fun rebuildFormatList() {
        val meta = currentMeta ?: return
        displayedFormats = if (switchAudioOnly.isChecked) {
            meta.formats.filter { it.audioOnly }
        } else {
            meta.formats.filter { !it.audioOnly }
        }
        selectedFormat = displayedFormats.firstOrNull()
        formatAdapter.submit(displayedFormats, selectedFormat)
    }

    // ---------- download ----------

    private fun onDownloadClicked() {
        val meta = currentMeta
        val option = selectedFormat
        if (meta == null || option == null) {
            Toast.makeText(this, R.string.err_no_format, Toast.LENGTH_SHORT).show()
            return
        }
        if (isDownloading) {
            Toast.makeText(this, R.string.err_already_downloading, Toast.LENGTH_SHORT).show()
            return
        }
        if (switchClip.isChecked) {
            val (start, end) = readClipRange()
            if (start == null || end == null || end <= start) {
                Toast.makeText(this, R.string.err_bad_clip, Toast.LENGTH_SHORT).show()
                return
            }
            if (meta.durationSec > 0 && end > meta.durationSec) {
                Toast.makeText(this, R.string.err_clip_too_long, Toast.LENGTH_SHORT).show()
                return
            }
        }
        // Android 13+ needs the notification permission for the progress notification.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startDownloadService()
        }
    }

    private fun readClipRange(): Pair<Long?, Long?> {
        return parseTime(etClipStart.text.toString()) to parseTime(etClipEnd.text.toString())
    }

    private fun startDownloadService() {
        val meta = currentMeta ?: return
        val option = selectedFormat ?: return
        val (clipStart, clipEnd) = if (switchClip.isChecked) readClipRange() else (null to null)

        val intent = Intent(this, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_URL, etUrl.text.toString().trim())
            putExtra(DownloadService.EXTRA_FORMAT_SELECTOR, option.formatSelector)
            putExtra(DownloadService.EXTRA_AUDIO_ONLY, option.audioOnly)
            putExtra(
                DownloadService.EXTRA_AUDIO_FORMAT,
                spinnerAudioFormat.selectedItem?.toString() ?: "mp3"
            )
            putExtra(DownloadService.EXTRA_CLIP_START, clipStart ?: -1L)
            putExtra(DownloadService.EXTRA_CLIP_END, clipEnd ?: -1L)
            putExtra(DownloadService.EXTRA_TITLE, meta.title)
        }
        ContextCompat.startForegroundService(this, intent)
        registerDownloadReceiver()
        isDownloading = true
        setDownloadingUi(true)
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        tvProgress.text = getString(R.string.downloading)
    }

    private var receiverRegistered = false

    private fun registerDownloadReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(DownloadService.BROADCAST_PROGRESS)
            addAction(DownloadService.BROADCAST_DONE)
            addAction(DownloadService.BROADCAST_ERROR)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(downloadReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun setDownloadingUi(downloading: Boolean) {
        btnDownload.isEnabled = !downloading
        btnFetch.isEnabled = !downloading
        btnCancel.visibility = if (downloading) View.VISIBLE else View.GONE
    }

    private fun showProgress(pct: Int, etaSec: Long) {
        progressBar.progress = pct
        tvProgress.text = if (etaSec > 0) {
            "$pct% • " + getString(R.string.eta_seconds, etaSec)
        } else {
            "$pct%"
        }
    }

    // ---------- history ----------

    private fun refreshHistory() {
        val items = HistoryStore.load(this)
            .filter { File(it.path).exists() }
        historyAdapter.submit(items)
        tvHistoryEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        rvHistory.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openFile(item: HistoryItem) {
        val file = File(item.path)
        if (!file.exists()) {
            Toast.makeText(this, R.string.err_file_gone, Toast.LENGTH_SHORT).show()
            HistoryStore.remove(this, item.path)
            refreshHistory()
            return
        }
        val uri: Uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeFor(file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.err_no_app_to_open, Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareFile(item: HistoryItem) {
        val file = File(item.path)
        if (!file.exists()) {
            Toast.makeText(this, R.string.err_file_gone, Toast.LENGTH_SHORT).show()
            HistoryStore.remove(this, item.path)
            refreshHistory()
            return
        }
        val uri: Uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeFor(file)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_file)))
    }

    // ---------- shared intent ----------

    private fun handleSharedIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!shared.isNullOrBlank()) {
                etUrl.setText(shared)
                fetchFormats()
            }
        } else if (intent?.action == Intent.ACTION_VIEW) {
            val shared = intent.dataString?.trim()
            if (!shared.isNullOrBlank()) {
                etUrl.setText(shared)
                fetchFormats()
            }
        }
    }

    // ---------- helpers ----------

    private fun mimeFor(file: File): String = when (file.extension.lowercase(Locale.US)) {
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "opus" -> "audio/ogg"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        else -> "*/*"
    }

    // ---------- adapters ----------

    private class FormatAdapter(
        private val onSelect: (FormatOption) -> Unit
    ) : RecyclerView.Adapter<FormatAdapter.Holder>() {

        private var items: List<FormatOption> = emptyList()
        private var selectedKey: String? = null

        fun submit(list: List<FormatOption>, selected: FormatOption?) {
            items = list
            selectedKey = selected?.key
            notifyDataSetChanged()
        }

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val radio: RadioButton = view.findViewById(R.id.rbFormat)
            val label: TextView = view.findViewById(R.id.tvFormatLabel)
            val detail: TextView = view.findViewById(R.id.tvFormatDetail)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_format, parent, false)
            return Holder(view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.label.text = item.label
            holder.detail.text = item.detail
            holder.radio.isChecked = item.key == selectedKey
            holder.itemView.setOnClickListener {
                selectedKey = item.key
                notifyDataSetChanged()
                onSelect(item)
            }
            holder.radio.setOnClickListener {
                selectedKey = item.key
                notifyDataSetChanged()
                onSelect(item)
            }
        }

        override fun getItemCount(): Int = items.size
    }

    private class HistoryAdapter(
        private val onOpen: (HistoryItem) -> Unit,
        private val onShare: (HistoryItem) -> Unit,
        private val onDelete: (HistoryItem) -> Unit
    ) : RecyclerView.Adapter<HistoryAdapter.Holder>() {

        private var items: List<HistoryItem> = emptyList()
        private val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

        fun submit(list: List<HistoryItem>) {
            items = list
            notifyDataSetChanged()
        }

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.tvHistoryTitle)
            val meta: TextView = view.findViewById(R.id.tvHistoryMeta)
            val btnOpen: Button = view.findViewById(R.id.btnHistoryOpen)
            val btnShare: Button = view.findViewById(R.id.btnHistoryShare)
            val btnDelete: Button = view.findViewById(R.id.btnHistoryDelete)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_history, parent, false)
            return Holder(view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            holder.meta.text = "${Downloader.formatSize(item.sizeBytes)} • ${
                dateFormat.format(Date(item.dateMs))
            }"
            holder.btnOpen.setOnClickListener { onOpen(item) }
            holder.btnShare.setOnClickListener { onShare(item) }
            holder.btnDelete.setOnClickListener { onDelete(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}

/** Parses "mm:ss", "hh:mm:ss" or plain seconds. Returns null on bad input. */
fun parseTime(input: String): Long? {
    val t = input.trim()
    if (t.isEmpty()) return null
    if (t.contains(":")) {
        val parts = t.split(":")
        val nums = parts.map { it.toLongOrNull() ?: return null }
        return when (nums.size) {
            2 -> nums[0] * 60 + nums[1]
            3 -> nums[0] * 3600 + nums[1] * 60 + nums[2]
            else -> null
        }
    }
    return t.toLongOrNull()
}

fun formatDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
