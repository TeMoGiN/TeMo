package com.temoogin.temo

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.os.LocaleListCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.navigation.NavigationView
import com.google.android.material.slider.RangeSlider
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        /** Where feature requests and bug reports are filed. */
        private const val ISSUES_URL = "https://github.com/TeMoGiN/TeMo/issues/new"

        /** Small JSON file the app reads to find a newer build. */
        private const val VERSION_JSON_URL =
            "https://raw.githubusercontent.com/TeMoGiN/TeMo/main/version.json"
    }

    private lateinit var app: TemoApp

    /** Guards the engine updater so a launch attempt and a manual one never overlap. */
    @Volatile
    private var engineUpdateRunning = false

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navView: NavigationView
    private lateinit var toolbar: MaterialToolbar

    private lateinit var cardEngine: MaterialCardView
    private lateinit var tvEngineStatus: TextView
    private lateinit var etUrl: EditText

    /** The last shared intent handled, so a rotation does not fetch the same link twice. */
    private var handledIntentKey: String? = null
    private lateinit var btnPaste: Button
    private lateinit var btnFetch: Button
    private lateinit var tvVideoTitle: TextView
    private lateinit var tvVideoMeta: TextView
    private lateinit var cardPreview: MaterialCardView
    private lateinit var switchPreview: SwitchCompat
    private lateinit var previewBody: LinearLayout
    private lateinit var ivPreview: ImageView
    private lateinit var tvPreviewTitle: TextView
    private lateinit var tvPreviewMeta: TextView
    private lateinit var clipPreviewRow: LinearLayout
    private lateinit var ivClipPreview: ImageView
    private lateinit var tvClipPreviewTitle: TextView
    private lateinit var tvClipPreviewMeta: TextView
    private lateinit var switchAudioOnly: SwitchCompat
    private lateinit var layoutAudioFormat: View
    private lateinit var spinnerAudioFormat: Spinner
    private lateinit var rvFormats: RecyclerView
    private lateinit var switchClip: SwitchCompat
    private lateinit var clipContent: View
    private lateinit var sliderClip: RangeSlider
    private lateinit var tvClipRange: TextView
    private lateinit var tvClipHint: TextView
    private lateinit var switchListen: SwitchCompat
    private lateinit var switchFrame: SwitchCompat
    private lateinit var tvClipFrame: TextView
    private lateinit var btnWatch: Button
    private lateinit var clipFrameSpinner: ProgressBar
    private lateinit var clipRangeBar: CutRangeView
    private lateinit var previewPlayRow: View
    private lateinit var btnPreviewStart: Button
    private lateinit var btnPreviewEnd: Button
    private lateinit var previewStatusRow: View
    private lateinit var tvPreviewStatus: TextView
    private lateinit var previewSpinner: ProgressBar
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
                    val pct = intent.getIntExtra(DownloadService.EXTRA_PROGRESS, -1)
                    val eta = intent.getLongExtra(DownloadService.EXTRA_ETA, -1)
                    val text = intent.getStringExtra(DownloadService.EXTRA_TEXT).orEmpty()
                    showProgress(pct, eta, text)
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
        setupDrawer()
        setupLists()
        setupListeners()
        watchEngineStatus()
        autoUpdateEngine()
        refreshHistory()
        updateClipUi()
        restorePreviewSwitch()
        handleSharedIntent(intent)
        showPreviousCrashIfAny()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleSharedIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updateEngineStatusText()
        // A cut made in the player adds a new file; pick it up on the way back.
        refreshHistory()
    }

    override fun onStop() {
        super.onStop()
        // The clip preview must never keep playing behind another screen.
        PreviewAudio.stop()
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
        drawerLayout = findViewById(R.id.drawerLayout)
        navView = findViewById(R.id.navView)
        toolbar = findViewById(R.id.toolbar)
        cardEngine = findViewById(R.id.cardEngine)
        tvEngineStatus = findViewById(R.id.tvEngineStatus)
        etUrl = findViewById(R.id.etUrl)
        btnPaste = findViewById(R.id.btnPaste)
        btnFetch = findViewById(R.id.btnFetch)
        tvVideoTitle = findViewById(R.id.tvVideoTitle)
        tvVideoMeta = findViewById(R.id.tvVideoMeta)
        cardPreview = findViewById(R.id.cardPreview)
        switchPreview = findViewById(R.id.switchPreview)
        previewBody = findViewById(R.id.previewBody)
        ivPreview = findViewById(R.id.ivPreview)
        tvPreviewTitle = findViewById(R.id.tvPreviewTitle)
        tvPreviewMeta = findViewById(R.id.tvPreviewMeta)
        clipPreviewRow = findViewById(R.id.clipPreviewRow)
        ivClipPreview = findViewById(R.id.ivClipPreview)
        tvClipPreviewTitle = findViewById(R.id.tvClipPreviewTitle)
        tvClipPreviewMeta = findViewById(R.id.tvClipPreviewMeta)
        switchAudioOnly = findViewById(R.id.switchAudioOnly)
        layoutAudioFormat = findViewById(R.id.layoutAudioFormat)
        spinnerAudioFormat = findViewById(R.id.spinnerAudioFormat)
        rvFormats = findViewById(R.id.rvFormats)
        switchClip = findViewById(R.id.switchClip)
        clipContent = findViewById(R.id.clipContent)
        sliderClip = findViewById(R.id.sliderClip)
        tvClipRange = findViewById(R.id.tvClipRange)
        tvClipHint = findViewById(R.id.tvClipHint)
        switchListen = findViewById(R.id.switchListen)
        switchFrame = findViewById(R.id.switchFrame)
        tvClipFrame = findViewById(R.id.tvClipFrame)
        btnWatch = findViewById(R.id.btnWatch)
        clipFrameSpinner = findViewById(R.id.clipFrameSpinner)
        clipRangeBar = findViewById(R.id.clipRangeBar)
        previewPlayRow = findViewById(R.id.previewPlayRow)
        btnPreviewStart = findViewById(R.id.btnPreviewStart)
        btnPreviewEnd = findViewById(R.id.btnPreviewEnd)
        previewStatusRow = findViewById(R.id.previewStatusRow)
        tvPreviewStatus = findViewById(R.id.tvPreviewStatus)
        previewSpinner = findViewById(R.id.previewSpinner)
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

    private fun setupDrawer() {
        setSupportActionBar(toolbar)
        val toggle = ActionBarDrawerToggle(
            this,
            drawerLayout,
            toolbar,
            R.string.drawer_open,
            R.string.drawer_close
        )
        drawerLayout.addDrawerListener(toggle)
        toggle.syncState()

        navView.setNavigationItemSelectedListener { item ->
            drawerLayout.closeDrawer(GravityCompat.START)
            when (item.itemId) {
                R.id.nav_similar -> {
                    startActivity(SimilarActivity.intent(this, etUrl.text.toString().trim()))
                    true
                }
                R.id.nav_language -> {
                    showLanguageDialog()
                    true
                }
                R.id.nav_about -> {
                    showAboutDialog()
                    true
                }
                R.id.nav_engine_update -> {
                    runEngineUpdate(showFeedback = true)
                    true
                }
                R.id.nav_app_update -> {
                    checkAppUpdate()
                    true
                }
                R.id.nav_contact -> {
                    showContactDialog()
                    true
                }
                else -> false
            }
        }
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

        switchAudioOnly.setOnCheckedChangeListener { _, _ ->
            layoutAudioFormat.visibility =
                if (switchAudioOnly.isChecked) View.VISIBLE else View.GONE
            rebuildFormatList()
        }

        switchClip.setOnCheckedChangeListener { _, _ -> updateClipUi() }

        // Listening while cutting is opt-in and off until he asks for it.
        switchListen.isChecked = getSharedPreferences(TemoApp.PREFS, MODE_PRIVATE)
            .getBoolean(TemoApp.KEY_LISTEN_CUT, false)
        switchListen.setOnCheckedChangeListener { _, checked ->
            getSharedPreferences(TemoApp.PREFS, MODE_PRIVATE)
                .edit()
                .putBoolean(TemoApp.KEY_LISTEN_CUT, checked)
                .apply()
            if (!checked) {
                PreviewAudio.stop()
                PreviewAudio.cancelPrepare()
                previewStatusRow.visibility = View.GONE
            }
            updateClipUi()
        }

        // The frame at the mark: on out of the box, because it is the thing he
        // asked for, and remembered like the other two switches.
        switchFrame.isChecked = getSharedPreferences(TemoApp.PREFS, MODE_PRIVATE)
            .getBoolean(TemoApp.KEY_FRAME_MARK, true)
        switchFrame.setOnCheckedChangeListener { _, checked ->
            getSharedPreferences(TemoApp.PREFS, MODE_PRIVATE)
                .edit()
                .putBoolean(TemoApp.KEY_FRAME_MARK, checked)
                .apply()
            if (!checked) {
                FramePreview.cancel()
                SectionPreview.cancel()
                clipFrameSpinner.visibility = View.GONE
                tvClipFrame.text = ""
            }
            updateClipUi()
        }
        // Fires when a thumb is let go, never while it is being dragged.
        sliderClip.addOnSliderTouchListener(object : RangeSlider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: RangeSlider) {
                // Nothing to do until he lets go.
            }

            override fun onStopTrackingTouch(slider: RangeSlider) {
                scheduleFrame()
            }
        })

        switchPreview.setOnCheckedChangeListener { _, checked ->
            getSharedPreferences(TemoApp.PREFS, MODE_PRIVATE)
                .edit()
                .putBoolean(TemoApp.KEY_PREVIEW, checked)
                .apply()
            applyPreviewUi()
        }

        sliderClip.addOnChangeListener { _, _, _ -> updateClipLabels() }

        btnWatch.setOnClickListener { watchSelection() }
        btnPreviewStart.setOnClickListener {
            val values = sliderClip.values
            if (values.size >= 2) {
                playPreview(values[0].toDouble(), values[0].toDouble() + START_PREVIEW_SEC)
            }
        }
        btnPreviewEnd.setOnClickListener {
            val values = sliderClip.values
            if (values.size >= 2) {
                val end = values[1].toDouble()
                playPreview((end - END_PREVIEW_SEC).coerceAtLeast(0.0), end)
            }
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

    // ---------- drawer ----------

    private fun prefs() = getSharedPreferences(TemoApp.PREFS, Context.MODE_PRIVATE)

    private fun showLanguageDialog() {
        val tags = resources.getStringArray(R.array.language_tags)
        val labels = resources.getStringArray(R.array.language_labels)
        val saved = prefs().getString(TemoApp.KEY_LANG, TemoApp.DEFAULT_LANG)
            ?: TemoApp.DEFAULT_LANG
        var checked = tags.indexOfFirst { it.equals(saved, ignoreCase = true) }
        if (checked < 0) checked = 0

        AlertDialog.Builder(this)
            .setTitle(R.string.language_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                setAppLanguage(tags[which])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Saves the choice and applies it; AppCompat recreates the screens. */
    private fun setAppLanguage(tag: String) {
        prefs().edit().putString(TemoApp.KEY_LANG, tag).apply()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
    }

    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }

    private fun showAboutDialog() {
        val version = appVersion()
        val message = buildString {
            append(getString(R.string.about_body))
            append("\n\n")
            append(getString(R.string.about_version, version))
            append("\n")
            append(getString(R.string.about_created))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.about_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** Feature requests and bug reports go to the project's GitHub issues. */
    private fun showContactDialog() {
        val message = buildString {
            append(getString(R.string.contact_body))
            append("\n\n")
            append(getString(R.string.about_version, appVersion()))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.contact_title)
            .setMessage(message)
            .setPositiveButton(R.string.contact_open_issue) { _, _ -> openUrl(ISSUES_URL) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Opens a link in whatever browser the phone has, or shows the address if none. */
    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            // No browser on the phone: show the address so it can be typed or copied.
            Toast.makeText(
                this,
                getString(R.string.err_no_browser, url),
                Toast.LENGTH_LONG
            ).show()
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

    /**
     * The main screen carries no engine controls any more: updating lives in
     * the drawer. The card appears only for the two moments the status
     * matters, while the engine is preparing and when it failed.
     */
    private fun updateEngineStatusText() {
        cardEngine.visibility = if (!app.engineReady || app.engineError != null) {
            View.VISIBLE
        } else {
            View.GONE
        }
        when {
            app.engineReady -> tvEngineStatus.text = ""
            app.engineError != null ->
                tvEngineStatus.text = getString(R.string.engine_error, app.engineError ?: "")
            else -> tvEngineStatus.text = getString(R.string.engine_preparing)
        }
    }

    /**
     * Updates the engine. A manual request reports what happened; the startup
     * attempt stays silent, and the next launch simply tries again.
     */
    private fun runEngineUpdate(showFeedback: Boolean) {
        if (engineUpdateRunning) {
            if (showFeedback) {
                Toast.makeText(this, R.string.update_running, Toast.LENGTH_SHORT).show()
            }
            return
        }
        engineUpdateRunning = true
        lifecycleScope.launch(Dispatchers.IO) {
            var message = R.string.update_failed
            try {
                message = when (YoutubeDL.getInstance()
                    .updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)) {
                    YoutubeDL.UpdateStatus.DONE -> R.string.update_done
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> R.string.update_latest
                    null -> R.string.update_failed
                }
            } catch (t: Throwable) {
                // Includes Errors: a background engine update must never kill the app.
                message = R.string.update_failed
            } finally {
                engineUpdateRunning = false
                withContext(Dispatchers.Main) {
                    updateEngineStatusText()
                    if (showFeedback) {
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    /**
     * Silent engine update on every launch, once the engine has started up.
     * It has to be handed to the main thread: the updater disables the button,
     * and touching a view from a background thread kills the process.
     */
    private fun autoUpdateEngine() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                var waited = 0
                while (!app.engineReady && app.engineError == null && waited < 60_000) {
                    delay(1_000)
                    waited += 1_000
                }
                if (!app.engineReady) return@launch
                withContext(Dispatchers.Main) { runEngineUpdate(showFeedback = false) }
            } catch (t: Throwable) {
                // Silent by design: the next launch tries again.
            }
        }
    }

    /**
     * Fallback for a crash whose screen never appeared: the handler always
     * writes the report, so show it on the next launch.
     */
    private fun showPreviousCrashIfAny() {
        if (!CrashLogger.exists(this)) return
        val report = CrashLogger.read(this)
        if (report.isBlank()) {
            CrashLogger.clear(this)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.crash_prev_title)
            .setMessage(report.take(600))
            .setPositiveButton(R.string.crash_copy) { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Temo crash", report))
                Toast.makeText(this, R.string.crash_copied, Toast.LENGTH_SHORT).show()
                CrashLogger.clear(this)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> CrashLogger.clear(this) }
            .show()
    }

    // ---------- app updates ----------

    private data class LatestRelease(
        val versionCode: Int,
        val versionName: String,
        val url: String,
        val notes: String,
        val size: Long = 0L,
        val sha256: String = ""
    )

    private fun currentVersionCode(): Int = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
    } catch (e: Exception) {
        0
    }

    /** The one per-app setting Android needs before Temo may open the installer. */
    private fun openInstallSettings() {
        if (android.os.Build.VERSION.SDK_INT < 26) return
        try {
            startActivity(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:" + packageName)
                )
            )
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.update_no_permission_manual), Toast.LENGTH_LONG).show()
        }
    }

    /** Reads version.json off the project repo and offers a newer build if there is one. */
    private fun checkAppUpdate() {
        lifecycleScope.launch(Dispatchers.IO) {
            val latest = try {
                fetchLatestRelease()
            } catch (e: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                if (latest == null || latest.versionCode <= currentVersionCode()) {
                    Toast.makeText(this@MainActivity, R.string.app_latest, Toast.LENGTH_SHORT).show()
                } else {
                    showUpdateDialog(latest)
                }
            }
        }
    }

    private fun fetchLatestRelease(): LatestRelease? {
        val connection = (URL(VERSION_JSON_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (connection.responseCode !in 200..299) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val code = json.optInt("versionCode", 0)
            if (code <= 0) return null
            return LatestRelease(
                versionCode = code,
                versionName = json.optString("versionName").ifBlank { code.toString() },
                url = json.optString("url"),
                notes = json.optString("notes"),
                size = json.optLong("size", 0L),
                sha256 = json.optString("sha256")
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun showUpdateDialog(release: LatestRelease) {
        val message = buildString {
            append(getString(R.string.update_available_version, release.versionName))
            if (release.notes.isNotBlank()) {
                append("\n\n")
                append(release.notes)
            }
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.update_available_title)
            .setMessage(message)
        if (release.url.isNotBlank()) {
            builder.setPositiveButton(R.string.update_download) { _, _ -> downloadAndInstall(release) }
            builder.setNegativeButton(android.R.string.cancel, null)
        } else {
            builder.setPositiveButton(android.R.string.ok, null)
        }
        builder.show()
    }

    /**
     * Fetches the release file with real progress, then hands it to Android's installer.
     * The install tap is the user's, as the platform requires; if the phone has not
     * allowed Temo to install packages, the file's path is shown instead of failing.
     */
    private fun downloadAndInstall(release: LatestRelease) {
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.update_available_title)
            .setMessage(getString(R.string.update_downloading, 0))
            .setCancelable(false)
            .create()
        progress.show()
        lifecycleScope.launch {
            try {
                val file = AppUpdater.download(
                    this@MainActivity,
                    release.url,
                    release.versionName,
                    release.size,
                    release.sha256
                ) { percent ->
                    runOnUiThread {
                        progress.setMessage(getString(R.string.update_downloading, percent))
                    }
                }
                progress.setMessage(getString(R.string.update_preparing))
                val where = if (AppUpdater.canInstall(this@MainActivity)) {
                    AppUpdater.install(this@MainActivity, file)
                } else {
                    file.absolutePath
                }
                progress.dismiss()
                if (where != null) {
                    // The file is on the phone but this phone has not let Temo open the
                    // installer. Say what happens next, and open that one setting, so the
                    // button is a way forward rather than a dead end.
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage(getString(R.string.update_no_permission, where))
                        .setPositiveButton(R.string.update_allow_install) { _, _ ->
                            openInstallSettings()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            } catch (e: AppUpdater.UpdateException) {
                progress.dismiss()
                val text = when (e.failure) {
                    AppUpdater.Failure.NETWORK -> getString(R.string.app_update_network, e.message.orEmpty())
                    AppUpdater.Failure.DOWNLOAD -> getString(R.string.update_failed_download, e.message.orEmpty())
                    AppUpdater.Failure.STORAGE -> getString(R.string.app_update_storage, e.message.orEmpty())
                    AppUpdater.Failure.HANDOFF -> getString(R.string.update_failed_handoff, e.message.orEmpty())
                }
                AlertDialog.Builder(this@MainActivity)
                    .setMessage(text)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            } catch (e: kotlinx.coroutines.CancellationException) {
                progress.dismiss()
                throw e
            } catch (e: Exception) {
                progress.dismiss()
                AlertDialog.Builder(this@MainActivity)
                    .setMessage(getString(R.string.app_update_unexpected, e.javaClass.simpleName))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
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
        PreviewAudio.stop()
        PreviewAudio.cancelPrepare()
        previewStatusRow.visibility = View.GONE
        cardPreview.visibility = View.GONE
        clipPreviewRow.visibility = View.GONE
        tvVideoTitle.visibility = View.VISIBLE
        tvVideoTitle.text = getString(R.string.fetching)
        lifecycleScope.launch {
            try {
                val meta = withContext(Dispatchers.IO) {
                    Downloader.fetchFormats(this@MainActivity, url)
                }
                currentMeta = meta
                tvVideoTitle.text = meta.title
                val dur = if (meta.durationSec > 0) formatDuration(meta.durationSec) else "—"
                tvVideoMeta.text = if (meta.uploader.isNotBlank()) {
                    "${meta.uploader} • $dur"
                } else {
                    dur
                }
                showPreviewCard(meta)
                configureClipSlider(meta.durationSec)
                lastClipMarks = doubleArrayOf(-1.0, -1.0)
                tvClipFrame.text = ""
                clipFrameSpinner.visibility = View.GONE
                updateClipUi()
                rebuildFormatList()
            } catch (e: YoutubeDLException) {
                onFetchFailed(url, e.message)
            } catch (e: Exception) {
                onFetchFailed(url, e.message)
            } finally {
                btnFetch.isEnabled = true
            }
        }
    }

    private fun onFetchFailed(url: String, message: String?) {
        tvVideoTitle.visibility = View.GONE
        tvVideoMeta.visibility = View.GONE
        cardPreview.visibility = View.GONE
        clipPreviewRow.visibility = View.GONE
        currentMeta = null
        Toast.makeText(
            this,
            if (EpornerHandling.isMetadataReset(url, message)) getString(R.string.eporner_metadata_reset)
            else getString(R.string.err_fetch_failed, message ?: ""),
            Toast.LENGTH_LONG
        ).show()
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

    // ---------- preview ----------

    private fun restorePreviewSwitch() {
        val on = getSharedPreferences(TemoApp.PREFS, MODE_PRIVATE)
            .getBoolean(TemoApp.KEY_PREVIEW, true)
        switchPreview.isChecked = on
        applyPreviewUi()
    }

    /** Fills the preview card and reveals it; the switch decides how much of it shows. */
    private fun showPreviewCard(meta: VideoMeta) {
        cardPreview.visibility = View.VISIBLE
        tvPreviewTitle.text = meta.title
        val dur = if (meta.durationSec > 0) formatDuration(meta.durationSec) else "—"
        val metaLine = if (meta.uploader.isNotBlank()) {
            "${meta.uploader} • $dur"
        } else {
            dur
        }
        tvPreviewMeta.text = metaLine
        // The clip section shows the same video in a compact row next to the
        // range slider, so the preview is there while the user picks a range.
        tvClipPreviewTitle.text = meta.title
        tvClipPreviewMeta.text = metaLine
        loadThumbnail(meta.thumbnail)
        applyPreviewUi()
    }

    /**
     * With the switch off the card collapses to its switch row, so the link
     * card keeps the title in that case and hands it over when the preview shows.
     */
    private fun applyPreviewUi() {
        val on = switchPreview.isChecked
        if (!on) {
            FramePreview.cancel()
            SectionPreview.cancel()
            if (::clipFrameSpinner.isInitialized) clipFrameSpinner.visibility = View.GONE
        }
        previewBody.visibility = if (on) View.VISIBLE else View.GONE
        // Same switch for the compact row inside the clip section.
        clipPreviewRow.visibility =
            if (on && currentMeta != null) View.VISIBLE else View.GONE
        if (currentMeta == null) return
        val showInLinkCard = !on
        tvVideoTitle.visibility = if (showInLinkCard) View.VISIBLE else View.GONE
        tvVideoMeta.visibility = if (showInLinkCard) View.VISIBLE else View.GONE
    }

    private fun loadThumbnail(url: String) {
        ivPreview.setImageDrawable(null)
        ivClipPreview.setImageDrawable(null)
        if (url.isBlank()) return
        val density = resources.displayMetrics.density
        val targetWidth = if (ivPreview.width > 0) {
            ivPreview.width
        } else {
            resources.displayMetrics.widthPixels - (32 * density).toInt()
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = try {
                fetchBitmap(url, targetWidth)
            } catch (e: Exception) {
                // No thumbnail is fine: the card still shows title, channel and length.
                null
            }
            withContext(Dispatchers.Main) {
                if (bitmap != null) {
                    ivPreview.setImageBitmap(bitmap)
                    ivClipPreview.setImageBitmap(bitmap)
                }
            }
        }
    }

    /** Plain HTTP fetch, decoded and downscaled to the card width. No image library. */
    private fun fetchBitmap(url: String, targetWidth: Int): Bitmap? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
        }
        try {
            if (connection.responseCode !in 200..299) return null
            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > 5 * 1024 * 1024) break
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            if (bytes.isEmpty()) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2

            val decoded = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null
            if (decoded.width <= targetWidth) return decoded
            val height = (decoded.height.toFloat() * targetWidth / decoded.width)
                .toInt()
                .coerceAtLeast(1)
            return Bitmap.createScaledBitmap(decoded, targetWidth, height, true)
        } finally {
            connection.disconnect()
        }
    }

    // ---------- clip range ----------

    /**
     * Points the slider at the video's length. A duration of 0 means the site
     * did not report one, and the slider stays off.
     */
    private fun configureClipSlider(durationSec: Long) {
        if (durationSec < 1L) return
        // Park the thumbs inside the old bounds before changing them, otherwise
        // RangeSlider rejects a new maximum smaller than the current value.
        sliderClip.values = listOf(0f, 1f)
        sliderClip.stepSize = 0.1f
        sliderClip.valueFrom = 0f
        sliderClip.valueTo = durationSec.toFloat()
        // The selection starts as the whole video, so both thumbs sit at the
        // ends of the track and the two numbers match where the thumbs are.
        sliderClip.values = listOf(0f, durationSec.toFloat())
    }

    private fun updateClipUi() {
        val on = switchClip.isChecked
        clipContent.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) {
            PreviewAudio.stop()
            return
        }

        val duration = currentMeta?.durationSec ?: 0L
        if (duration < 1L) {
            sliderClip.isEnabled = false
            tvClipRange.text = ""
            tvClipHint.text = getString(
                if (currentMeta == null) R.string.clip_needs_video
                else R.string.clip_unknown_duration
            )
            return
        }
        sliderClip.isEnabled = true
        // Always re-point the slider at this video: a length left over from the
        // previous link is what put both thumbs at the far left of a long one.
        configureClipSlider(duration)
        tvClipHint.text = getString(R.string.clip_length, formatDuration(duration))
        previewPlayRow.visibility = if (switchListen.isChecked) View.VISIBLE else View.GONE
        btnWatch.visibility = if (switchFrame.isChecked) View.VISIBLE else View.GONE
        if (!switchListen.isChecked) previewStatusRow.visibility = View.GONE
        updateClipLabels()
    }

    /**
     * Fetches the part he selected and opens it in the player the app already
     * has, so a clip of any length up to the cap can be cut there. The section
     * starts at his start mark and ends at his end mark, with two seconds of
     * padding either side so a mark at the very edge is never clipped.
     *
     * A long selection is capped rather than silently downloaded: past the cap
     * the card says so and points at the part download, which is the right tool
     * for a long range.
     */
    private fun watchSelection() {
        if (!switchFrame.isChecked || !switchPreview.isChecked) return
        val meta = currentMeta ?: return
        val url = etUrl.text.toString().trim()
        if (url.isEmpty()) return
        val values = sliderClip.values
        if (values.size < 2) return
        val duration = meta.durationSec.toDouble().coerceAtLeast(0.0)
        val startMark = values[0].toDouble().coerceIn(0.0, duration)
        val endMark = values[1].toDouble().coerceIn(startMark, duration)
        if (endMark - startMark < 0.5) {
            tvClipFrame.text = getString(R.string.cut_too_short)
            return
        }
        val from = (startMark - SectionPreview.PAD_SEC).coerceAtLeast(0.0)
        var to = endMark + SectionPreview.PAD_SEC
        if (duration > 0.0) to = to.coerceAtMost(duration)
        val capped = (to - from) > SectionPreview.MAX_LENGTH_SEC
        if (capped) to = from + SectionPreview.MAX_LENGTH_SEC
        val label = formatTenths(startMark)
        tvClipFrame.text = if (capped) {
            getString(R.string.clip_watch_capped)
        } else {
            getString(R.string.clip_watch_loading, label)
        }
        clipFrameSpinner.visibility = View.VISIBLE
        SectionPreview.prepare(
            this,
            url,
            from,
            to,
            onLoading = {
                // The line and spinner are already up.
            },
            onReady = { file ->
                clipFrameSpinner.visibility = View.GONE
                // Never open the player on a file that cannot be read. When the
                // section is not readable, it is copied once more through the
                // system muxer, which rebuilds the index the player needs.
                val ready = ensurePlayable(file)
                if (ready == null) {
                    tvClipFrame.text = getString(
                        R.string.clip_watch_failed,
                        getString(R.string.clip_unreadable)
                    )
                    return@prepare
                }
                tvClipFrame.text = ""
                startActivity(
                    Intent(this, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_PATH, ready.absolutePath)
                        .putExtra(PlayerActivity.EXTRA_TITLE, "$label • ${meta.title}")
                )
            },
            onError = { reason ->
                clipFrameSpinner.visibility = View.GONE
                val why = if (reason.isBlank() || reason == "empty") {
                    getString(R.string.clip_unreadable)
                } else {
                    reason.take(120)
                }
                tvClipFrame.text = getString(R.string.clip_watch_failed, why)
            }
        )
    }

    /**
     * A file the player can really open. If the section does not read cleanly,
     * it is copied once more through MediaTrimmer's extractor and muxer, which
     * writes a fresh index, and the copy is checked in turn.
     */
    private fun ensurePlayable(file: java.io.File): java.io.File? {
        if (isPlayable(file)) return file
        val durationMs = durationMsOf(file)
        if (durationMs < 300L) return null
        val target = java.io.File(file.parentFile, file.nameWithoutExtension + "-play.mp4")
        if (target.exists()) target.delete()
        val fixed = MediaTrimmer.cut(file, target, 0L, durationMs) ?: return null
        return if (isPlayable(fixed)) fixed else null
    }

    private fun durationMsOf(file: java.io.File): Long {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
        } catch (t: Throwable) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (t: Throwable) {
                // Already released.
            }
        }
    }

    /** True when the player has a real chance of playing this file. */
    private fun isPlayable(file: java.io.File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
            duration > 0L && retriever.getFrameAtTime(0L) != null
        } catch (t: Throwable) {
            false
        } finally {
            try {
                retriever.release()
            } catch (t: Throwable) {
                // Already released.
            }
        }
    }

    // ---------- the frame at the mark ----------

    private val frameHandler = Handler(Looper.getMainLooper())
    private var lastClipMarks = doubleArrayOf(-1.0, -1.0)
    private val frameRunnable = Runnable { showFrameForMark() }

    /** One fetch per release, after the thumb has been still for a moment. */
    private fun scheduleFrame() {
        frameHandler.removeCallbacks(frameRunnable)
        frameHandler.postDelayed(frameRunnable, 250L)
    }

    /**
     * Fetches the picture at whichever thumb he just moved and puts it in the
     * card's thumbnail. The old picture stays until the new one is ready.
     */
    private fun showFrameForMark() {
        if (!switchFrame.isChecked || !switchPreview.isChecked) return
        val meta = currentMeta ?: return
        val url = etUrl.text.toString().trim()
        if (url.isEmpty()) return
        val values = sliderClip.values
        if (values.size < 2) return
        val marks = doubleArrayOf(values[0].toDouble(), values[1].toDouble())
        val moved = if (lastClipMarks[0] < 0.0) {
            0
        } else {
            val d0 = abs(marks[0] - lastClipMarks[0])
            val d1 = abs(marks[1] - lastClipMarks[1])
            if (d1 > d0) 1 else 0
        }
        lastClipMarks = marks
        val mark = marks[moved].coerceIn(0.0, meta.durationSec.toDouble().coerceAtLeast(0.0))
        val label = formatTenths(mark)
        tvClipFrame.text = getString(R.string.clip_frame_loading)
        clipFrameSpinner.visibility = View.VISIBLE
        FramePreview.request(
            this,
            url,
            mark,
            onLoading = {
                // The loading line and spinner are already showing.
            },
            onFrame = { bmp ->
                clipFrameSpinner.visibility = View.GONE
                ivClipPreview.setImageBitmap(bmp)
                tvClipFrame.text = getString(R.string.clip_frame_at, label)
            },
            onError = {
                clipFrameSpinner.visibility = View.GONE
                tvClipFrame.text = getString(R.string.clip_frame_failed)
            }
        )
    }

    private fun updateClipLabels() {
        val values = sliderClip.values
        if (values.size < 2) {
            tvClipRange.text = ""
            return
        }
        tvClipRange.text = getString(
            R.string.clip_range,
            formatTenths(values[0].toDouble()),
            formatTenths(values[1].toDouble())
        )
        btnPreviewStart.text = formatTenths(values[0].toDouble())
        btnPreviewEnd.text = formatTenths(values[1].toDouble())
        val durationMs = ((currentMeta?.durationSec ?: 0L) * 1000L)
        clipRangeBar.setRange(
            durationMs,
            (values[0] * 1000).toLong(),
            (values[1] * 1000).toLong()
        )
    }

    // ---------- preview sound before downloading ----------

    /**
     * Plays the sound at a mark. When the source has an audio-only stream the
     * whole track is fetched once and kept; when it only has a combined file a
     * short window around the mark is fetched instead.
     */
    private fun playPreview(fromSec: Double, toSec: Double) {
        val url = etUrl.text.toString().trim()
        if (url.isEmpty()) return
        if (!switchListen.isChecked) return
        PreviewAudio.stop()
        val length = (toSec - fromSec).coerceAtLeast(0.5)

        if (hasAudioOnlyStream()) {
            val cached = PreviewAudio.readyWhole(this, url)
            if (cached != null) {
                startPreviewPlayback(cached, fromSec - cached.startSec, length)
                return
            }
            setPreparing(true)
            PreviewAudio.prepareWhole(
                this,
                url,
                onProgress = { pct ->
                    tvPreviewStatus.text = getString(R.string.preview_preparing, pct)
                },
                onReady = { clip ->
                    setPreparing(false)
                    startPreviewPlayback(clip, fromSec - clip.startSec, length)
                },
                onError = { showPreviewError() }
            )
        } else {
            val winFrom = (fromSec - 1.0).coerceAtLeast(0.0)
            val winTo = toSec + 1.5
            val cached = PreviewAudio.readyWindow(this, url, winFrom, winTo)
            if (cached != null) {
                startPreviewPlayback(cached, fromSec - cached.startSec, length)
                return
            }
            setPreparing(true)
            PreviewAudio.prepareWindow(
                this,
                url,
                winFrom,
                winTo,
                onProgress = { pct ->
                    tvPreviewStatus.text = getString(R.string.preview_preparing, pct)
                },
                onReady = { clip ->
                    setPreparing(false)
                    startPreviewPlayback(clip, fromSec - clip.startSec, length)
                },
                onError = { showPreviewError() }
            )
        }
    }

    /** True when the source itself offers a stream with no video in it. */
    private fun hasAudioOnlyStream(): Boolean = currentMeta?.hasAudioOnly == true

    private fun showPreviewError() {
        setPreparing(false)
        tvPreviewStatus.text = getString(R.string.preview_failed)
        previewStatusRow.visibility = View.VISIBLE
        previewSpinner.visibility = View.GONE
    }

    private fun startPreviewPlayback(
        clip: PreviewAudio.Clip,
        offsetSec: Double,
        lengthSec: Double
    ) {
        previewStatusRow.visibility = View.GONE
        PreviewAudio.play(clip, offsetSec, lengthSec) {
            // Playback ended on its own; nothing to reset on screen.
        }
    }

    private fun setPreparing(preparing: Boolean) {
        previewSpinner.visibility = if (preparing) View.VISIBLE else View.GONE
        previewStatusRow.visibility = if (preparing) View.VISIBLE else View.GONE
        if (preparing) tvPreviewStatus.text = getString(R.string.preview_preparing_short)
        btnPreviewStart.isEnabled = !preparing
        btnPreviewEnd.isEnabled = !preparing
    }

    /**
     * The chosen clip, or null/null for the whole video. A range that covers
     * the whole video is downloaded as-is instead of being cut, which is what
     * broke downloads of very short videos.
     */
    private fun selectedClip(): Pair<Double?, Double?> {
        if (!switchClip.isChecked) return null to null
        val duration = currentMeta?.durationSec ?: 0L
        if (duration < 1L) return null to null
        val values = sliderClip.values
        if (values.size < 2) return null to null
        // Tenths of a second, which is what the marks are set in.
        val start = (values[0] * 10).roundToInt() / 10.0
        val end = (values[1] * 10).roundToInt() / 10.0
        if (start <= 0.0 && end >= duration) return null to null
        return start to end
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
        if (switchClip.isChecked && meta.durationSec > 0) {
            val values = sliderClip.values
            if (values.size < 2 || values[1] <= values[0]) {
                Toast.makeText(this, R.string.err_bad_clip, Toast.LENGTH_SHORT).show()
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

    private fun startDownloadService() {
        val meta = currentMeta ?: return
        val option = selectedFormat ?: return
        val (clipStart, clipEnd) = selectedClip()

        val intent = Intent(this, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_URL, etUrl.text.toString().trim())
            putExtra(DownloadService.EXTRA_FORMAT_SELECTOR, option.formatSelector)
            putExtra(DownloadService.EXTRA_AUDIO_ONLY, option.audioOnly)
            putExtra(
                DownloadService.EXTRA_AUDIO_FORMAT,
                spinnerAudioFormat.selectedItem?.toString() ?: "mp3"
            )
            putExtra(DownloadService.EXTRA_DURATION, currentMeta?.durationSec ?: 0L)
            putExtra(DownloadService.EXTRA_FORMAT_SIZE, selectedFormat?.sizeBytes ?: 0L)
            putExtra(DownloadService.EXTRA_MEDIA_URL, selectedFormat?.mediaUrl ?: "")
            putExtra(DownloadService.EXTRA_DIRECT, selectedFormat?.direct == true)
            putExtra(DownloadService.EXTRA_CLIP_START, clipStart ?: -1.0)
            putExtra(DownloadService.EXTRA_CLIP_END, clipEnd ?: -1.0)
            putExtra(DownloadService.EXTRA_TITLE, meta.title)
        }
        ContextCompat.startForegroundService(this, intent)
        registerDownloadReceiver()
        isDownloading = true
        setDownloadingUi(true)
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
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

    /**
     * The same numbers the notification shows. A percentage when the engine
     * knows the total, otherwise the bytes and the speed it does know, with a
     * bar that does not pretend to be a percentage.
     */
    private fun showProgress(pct: Int, etaSec: Long, text: String = "") {
        progressBar.visibility = View.VISIBLE
        if (pct < 0) {
            progressBar.isIndeterminate = true
            tvProgress.text = text.ifBlank { getString(R.string.downloading) }
            return
        }
        progressBar.isIndeterminate = false
        progressBar.progress = pct
        tvProgress.text = text.ifBlank {
            if (etaSec > 0) "$pct% • " + getString(R.string.eta_seconds, etaSec) else "$pct%"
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
        startActivity(
            Intent(this, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_PATH, item.path)
                putExtra(PlayerActivity.EXTRA_TITLE, item.title)
            }
        )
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

    /**
     * A link that arrives from the browser or another app's share sheet: the first
     * http(s) URL in the shared text, or the data URI of an "open with" intent, goes
     * straight into the field and the fetch starts, so the link never has to be pasted.
     * The same intent is not handled twice, which is what a rotation would otherwise do.
     */
    private fun handleSharedIntent(intent: Intent?) {
        if (intent == null) return
        val raw = when {
            intent.action == Intent.ACTION_SEND && intent.type == "text/plain" ->
                listOfNotNull(
                    intent.getStringExtra(Intent.EXTRA_TEXT),
                    intent.getStringExtra(Intent.EXTRA_TITLE)
                ).joinToString(" ")
            intent.action == Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
        if (raw.isNullOrBlank()) return
        val url = firstUrl(raw)
        val key = (intent.action ?: "") + "|" + (url ?: raw)
        if (key == handledIntentKey) return
        handledIntentKey = key
        if (url == null) {
            // Shared text without a link: put it in the field so he can see what came
            // through, but do not start a fetch on words.
            etUrl.setText(raw.trim())
            etUrl.setSelection(etUrl.text.length)
            return
        }
        etUrl.setText(url)
        etUrl.setSelection(etUrl.text.length)
        fetchFormats()
    }

    /** The first http(s) link in a piece of shared text, or null when there is none. */
    private fun firstUrl(text: String): String? {
        val match = Regex("""https?://[^\s"'<>]+""").find(text) ?: return null
        return match.value.trimEnd('.', ',', ')', ']', '}')
    }

    // ---------- helpers ----------

    private fun mimeFor(file: File): String = Mime.of(file)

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
            val card: MaterialCardView = view.findViewById(R.id.cardFormat)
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
            val selected = item.key == selectedKey
            holder.label.text = item.label
            holder.detail.text = item.detail
            holder.radio.isChecked = selected
            val context = holder.itemView.context
            holder.card.setStrokeColor(
                ContextCompat.getColor(
                    context,
                    if (selected) R.color.temo_primary else R.color.temo_outline
                )
            )
            holder.card.strokeWidth = if (selected) {
                (2 * context.resources.displayMetrics.density).toInt()
            } else {
                (1 * context.resources.displayMetrics.density).toInt()
            }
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

/** Time with tenths of a second: 1:07.4, or 1:02:07.4 for long files. */
fun formatTenths(sec: Double): String {
    val total = if (sec > 0) sec else 0.0
    val h = (total / 3600).toInt()
    val m = ((total % 3600) / 60).toInt()
    val rest = total % 60
    return if (h > 0) "%d:%02d:%04.1f".format(h, m, rest) else "%d:%04.1f".format(m, rest)
}

/** How much sound the two preview buttons play. */
private const val START_PREVIEW_SEC = 4.0
private const val END_PREVIEW_SEC = 2.5

fun formatDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
