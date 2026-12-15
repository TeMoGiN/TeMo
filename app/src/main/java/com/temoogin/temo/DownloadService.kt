package com.temoogin.temo

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Runs a yt-dlp download as a foreground service so it keeps going while
 * the app is in the background, with a progress notification.
 * Progress / completion / errors are reported to the UI via broadcasts.
 */
class DownloadService : Service() {

    companion object {

        /** Four notification updates a second at most. */
        private const val PUBLISH_INTERVAL_MS = 250L

        /** How often the bytes on disk are counted when the engine says nothing. */
        private const val BYTES_POLL_MS = 700L

        /** How long the server gets to answer with its own file size. */
        private const val SIZE_PROBE_TIMEOUT_MS = 4_000
        const val CHANNEL_ID = "temo_downloads"
        const val NOTIF_ID = 1001
        const val PROCESS_ID = "temo-download"

        const val ACTION_START = "com.temoogin.temo.action.START"
        const val ACTION_CANCEL = "com.temoogin.temo.action.CANCEL"

        const val EXTRA_URL = "url"
        const val EXTRA_FORMAT_SELECTOR = "format_selector"
        const val EXTRA_AUDIO_ONLY = "audio_only"
        const val EXTRA_AUDIO_FORMAT = "audio_format"
        const val EXTRA_CLIP_START = "clip_start"
        const val EXTRA_CLIP_END = "clip_end"
        const val EXTRA_TITLE = "title"

        const val BROADCAST_PROGRESS = "com.temoogin.temo.broadcast.PROGRESS"
        const val BROADCAST_DONE = "com.temoogin.temo.broadcast.DONE"
        const val BROADCAST_ERROR = "com.temoogin.temo.broadcast.ERROR"

        const val EXTRA_PROGRESS = "progress"
        const val EXTRA_ETA = "eta"
        const val EXTRA_TEXT = "progress_text"
        const val EXTRA_DURATION = "duration_sec"
        const val EXTRA_FORMAT_SIZE = "format_size"
        const val EXTRA_MEDIA_URL = "media_url"

        /**
         * The address the engine fetches: the stream's own file only when the app
         * itself produced it and it is still a provider media address over HTTPS,
         * otherwise the page link exactly as before.
         */
        internal fun downloadTarget(pageUrl: String, mediaUrl: String, direct: Boolean): String =
            if (direct && EpornerHttps.isProviderMedia(mediaUrl)) mediaUrl else pageUrl
        /** The chosen stream's own URL is the file to fetch, not a size hint. */
        const val EXTRA_DIRECT = "direct"
        const val EXTRA_FILE = "file"
        const val EXTRA_ERROR = "error"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var isDownloading = false

    /** Set by a cancel tap so a copy the engine is not running also stops. */
    @Volatile
    private var cancelRequested = false
    private var lastPublishMs = 0L
    private var mediaDurationSec = 0L
    private var currentTitle = ""
    private var enginePercentSeen = false
    private var estimatedTotal = 0L
    private var mediaUrlForSize = ""
    private var sectionShare = 1.0
    @Volatile
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelRequested = true
                YoutubeDL.getInstance().destroyProcessById(PROCESS_ID)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (isDownloading) return START_NOT_STICKY
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val formatSelector = intent.getStringExtra(EXTRA_FORMAT_SELECTOR) ?: "best"
                val audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false)
                val audioFormat = intent.getStringExtra(EXTRA_AUDIO_FORMAT) ?: "mp3"
                val clipStart = intent.getDoubleExtra(EXTRA_CLIP_START, -1.0).takeIf { it >= 0.0 }
                val clipEnd = intent.getDoubleExtra(EXTRA_CLIP_END, -1.0).takeIf { it >= 0.0 }
                val title = intent.getStringExtra(EXTRA_TITLE) ?: url
                val durationSec = intent.getLongExtra(EXTRA_DURATION, 0L)
                val formatSize = intent.getLongExtra(EXTRA_FORMAT_SIZE, 0L)
                val mediaUrl = intent.getStringExtra(EXTRA_MEDIA_URL) ?: ""
                val direct = intent.getBooleanExtra(EXTRA_DIRECT, false)
                startDownload(
                    url, formatSelector, audioOnly, audioFormat, clipStart, clipEnd, title,
                    durationSec, formatSize, mediaUrl, direct
                )
            }
        }
        return START_NOT_STICKY
    }

    private fun startDownload(
        url: String,
        formatSelector: String,
        audioOnly: Boolean,
        audioFormat: String,
        clipStartSec: Double?,
        clipEndSec: Double?,
        title: String,
        mediaDurationSecIn: Long,
        formatSize: Long,
        mediaUrl: String,
        direct: Boolean
    ) {
        isDownloading = true
        mediaDurationSec = mediaDurationSecIn
        // The total is only ever a number the server itself stated: the size the
        // extractor reported, or the Content-Length of the media file, which is
        // asked for below. Nothing is inferred from how fast bytes are arriving.
        sectionShare = if (mediaDurationSecIn > 0L &&
            clipStartSec != null && clipEndSec != null && clipEndSec > clipStartSec
        ) {
            (clipEndSec - clipStartSec) / mediaDurationSecIn.toDouble()
        } else {
            1.0
        }
        estimatedTotal = if (formatSize > 0L) (formatSize * sectionShare).toLong() else 0L
        mediaUrlForSize = mediaUrl
        startForeground(NOTIF_ID, buildNotification(title, null))

        scope.launch {
            if (estimatedTotal <= 0L) {
                val stated = serverFileSize(mediaUrlForSize)
                if (stated > 0L) estimatedTotal = (stated * sectionShare).toLong()
            }
            // Each download writes into its own folder. Downloading the same
            // video again at another quality therefore never lands on the file
            // the previous run left behind, and the finished file is known
            // exactly instead of being guessed by timestamp.
            val staging = File(Downloader.downloadDir, ".staging-${System.currentTimeMillis()}")
            currentTitle = title
            enginePercentSeen = false
            // The engine does not always report a percentage: an ffmpeg-driven
            // transfer prints elapsed media time instead. The bytes landing in
            // the staging folder are real progress, so they are watched too and
            // the screen never sits on a dead "Downloading…".
            watching = true
            val watcher = launch(kotlinx.coroutines.Dispatchers.IO) {
                var lastBytes = 0L
                var lastAt = System.currentTimeMillis()
                while (watching) {
                    kotlinx.coroutines.delay(BYTES_POLL_MS)
                    val bytes = staging.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    val now = System.currentTimeMillis()
                    val seconds = ((now - lastAt) / 1000.0).coerceAtLeast(0.001)
                    val perSecond = ((bytes - lastBytes) / seconds).toLong().coerceAtLeast(0L)
                    lastBytes = bytes
                    lastAt = now
                    if (bytes > 0L && !enginePercentSeen) publishBytes(bytes, perSecond)
                }
            }
            try {
                staging.mkdirs()
                val option = FormatOption(
                    key = "service",
                    label = title,
                    detail = "",
                    formatSelector = formatSelector,
                    audioOnly = audioOnly
                )
                // A stream the provider handed us directly is fetched here, not by
                // the engine: the engine follows redirects on its own, and this
                // narrow fallback has to keep the same address rule on every hop.
                // It is never retried through the page link afterwards.
                val target = downloadTarget(url, mediaUrl, direct)
                if (target != url) {
                    DirectMedia.copy(
                        target,
                        File(staging, DirectMedia.fileName(title)),
                        cancelled = { cancelRequested }
                    ) { bytes, perSecond -> publishBytes(bytes, perSecond) }
                } else {
                    val request = Downloader.buildRequest(
                        target, option, audioFormat, clipStartSec, clipEndSec, staging
                    )
                    YoutubeDL.getInstance().execute(
                        request,
                        processId = PROCESS_ID,
                        callback = { _, etaInSeconds, line ->
                            val info = ProgressLine.parse(line)
                            if (info != null) {
                                if (info.percent >= 0 || info.elapsedSec > 0.0) enginePercentSeen = true
                                publish(title, info, etaInSeconds)
                            }
                        }
                    )
                }
                val preferredExt = if (audioOnly) audioFormat else "mp4"
                val produced = producedFile(staging, preferredExt)
                if (produced != null) {
                    val target = Downloader.uniqueTarget(Downloader.downloadDir, produced.name)
                    val moved = produced.renameTo(target) ||
                        runCatching {
                            produced.copyTo(target, overwrite = true)
                            produced.delete()
                        }.getOrDefault(false)
                    if (!moved) {
                        throw IllegalStateException("Could not move ${produced.name}")
                    }
                    HistoryStore.add(
                        this@DownloadService,
                        HistoryItem(
                            title = title,
                            path = target.absolutePath,
                            sizeBytes = target.length(),
                            dateMs = System.currentTimeMillis()
                        )
                    )
                    updateNotificationDone(title)
                    sendBroadcast(
                        Intent(BROADCAST_DONE)
                            .setPackage(packageName)
                            .putExtra(EXTRA_FILE, target.absolutePath)
                            .putExtra(EXTRA_TITLE, title)
                    )
                } else {
                    sendBroadcast(
                        Intent(BROADCAST_ERROR)
                            .setPackage(packageName)
                            .putExtra(EXTRA_ERROR, getString(R.string.err_file_not_found))
                    )
                }
            } catch (e: YoutubeDL.CanceledException) {
                sendBroadcast(
                    Intent(BROADCAST_ERROR)
                        .setPackage(packageName)
                        .putExtra(EXTRA_ERROR, getString(R.string.download_cancelled))
                )
            } catch (e: Exception) {
                sendBroadcast(
                    Intent(BROADCAST_ERROR)
                        .setPackage(packageName)
                        .putExtra(EXTRA_ERROR, if (EpornerHandling.isMetadataReset(url, e.message))
                            getString(R.string.eporner_metadata_reset) else e.message ?: e.toString())
                )
            } finally {
                watching = false
                watcher.cancel()
                runCatching { staging.deleteRecursively() }
                isDownloading = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    /**
     * The finished file yt-dlp left in its own staging folder, if any.
     * Prefers the expected container (mp4 after a remux, the chosen audio
     * format for audio-only) in case a pre-conversion original is still there.
     */
    private fun producedFile(staging: File, preferredExt: String): File? {
        if (!staging.exists()) return null
        val finished = staging.listFiles()
            ?.filter { file ->
                file.isFile &&
                    file.length() > 0L &&
                    !file.name.endsWith(".part") &&
                    !file.name.endsWith(".ytdl") &&
                    !file.name.endsWith(".temp")
            }
            .orEmpty()
        if (finished.isEmpty()) return null
        return finished.filter { it.extension.equals(preferredExt, ignoreCase = true) }
            .maxByOrNull { it.length() }
            ?: finished.maxByOrNull { it.length() }
    }

    /**
     * Sends the current state to the notification and the screen, at most four
     * times a second so a chatty engine cannot make the bar flicker.
     */
    private fun publish(title: String, info: ProgressLine.Info, etaInSeconds: Long) {
        val now = System.currentTimeMillis()
        if (now - lastPublishMs < PUBLISH_INTERVAL_MS && info.percent < 100) return
        lastPublishMs = now
        // When the engine hands the transfer to ffmpeg there is no percentage in
        // its line, but its elapsed time against the length we know is a real
        // percentage, and it moves.
        val fromClock = if (info.percent < 0 && info.elapsedSec > 0.0 && mediaDurationSec > 0L) {
            (info.elapsedSec / mediaDurationSec.toDouble() * 100.0).toInt().coerceIn(0, 99)
        } else {
            info.percent
        }
        val shown = info.copy(percent = fromClock)
        val eta = if (info.etaSec > 0) info.etaSec else etaInSeconds
        val text = progressText(shown, eta)
        val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(NOTIF_ID, buildNotification(title, shown, text))
        sendBroadcast(
            Intent(BROADCAST_PROGRESS)
                .setPackage(packageName)
                .putExtra(EXTRA_PROGRESS, shown.percent)
                .putExtra(EXTRA_ETA, eta)
                .putExtra(EXTRA_TEXT, text)
        )
    }

    /**
     * The media file's own size, as the server states it: Content-Length from a
     * HEAD, or the total in a one byte range response when HEAD is refused. Zero
     * when the server will not say, or when the URL is a playlist rather than a
     * file, in which case no total is shown at all.
     */
    private fun serverFileSize(url: String): Long {
        if (url.isBlank()) return 0L
        val lower = url.lowercase()
        if (lower.contains(".m3u8") || lower.contains(".mpd")) return 0L
        return try {
            var current = url
            var hops = 0
            while (hops < 5) {
                val conn = java.net.URL(current).openConnection() as? java.net.HttpURLConnection
                    ?: return 0L
                try {
                    conn.requestMethod = "HEAD"
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = SIZE_PROBE_TIMEOUT_MS
                    conn.readTimeout = SIZE_PROBE_TIMEOUT_MS
                    val code = conn.responseCode
                    if (code in 300..399) {
                        current = conn.getHeaderField("Location") ?: return 0L
                        hops++
                        continue
                    }
                    if (code !in 200..299) return 0L
                    val type = conn.contentType?.lowercase() ?: ""
                    if (type.contains("mpegurl") || type.contains("dash+xml") ||
                        type.contains("text/html")
                    ) {
                        return 0L
                    }
                    val length = conn.getHeaderField("Content-Length")?.trim()?.toLongOrNull() ?: 0L
                    if (length > 0L) return length
                    return 0L
                } finally {
                    try {
                        conn.disconnect()
                    } catch (t: Throwable) {
                        // Nothing to close.
                    }
                }
            }
            0L
        } catch (t: Throwable) {
            0L
        }
    }

    /**
     * Publishes what is actually on disk: bytes so far and the rate they are
     * arriving at. Used when the engine gives no percentage, so the line and the
     * notification still say something true and moving.
     */
    private fun publishBytes(bytes: Long, perSecond: Long) {
        val now = System.currentTimeMillis()
        if (now - lastPublishMs < PUBLISH_INTERVAL_MS) return
        lastPublishMs = now
        val size = Downloader.formatSize(bytes)
        val speed = if (perSecond > 0L) " • " + Downloader.formatSize(perSecond) + "/s" else ""
        val total = estimatedTotal
        val percent = if (total > 0L) {
            (bytes * 100L / total).toInt().coerceIn(0, 99)
        } else {
            -1
        }
        val text = if (total > 0L) {
            getString(
                R.string.dl_size_of_total,
                size,
                Downloader.formatSize(total)
            ) + speed
        } else {
            getString(R.string.dl_size, size) + speed
        }
        val shown = ProgressLine.Info(percent, "", "", "", -1L)
        val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(NOTIF_ID, buildNotification(currentTitle, shown, text))
        sendBroadcast(
            Intent(BROADCAST_PROGRESS)
                .setPackage(packageName)
                .putExtra(EXTRA_PROGRESS, percent)
                .putExtra(EXTRA_ETA, -1L)
                .putExtra(EXTRA_TEXT, text)
        )
    }

    /** "Downloading… 42% • 1.20MiB/s", or the size form when there is no total. */
    private fun progressText(info: ProgressLine.Info, etaSec: Long): String {
        val head = if (info.percent >= 0) {
            getString(R.string.dl_pct, info.percent)
        } else {
            val size = info.done.ifBlank { info.total }
            if (size.isBlank()) getString(R.string.downloading)
            else getString(R.string.dl_size, size)
        }
        val speed = if (info.speed.isNotBlank()) " • ${info.speed}" else ""
        val eta = if (etaSec > 0) " • ${getString(R.string.eta_seconds, etaSec)}" else ""
        return head + speed + eta
    }

    private fun buildNotification(
        title: String,
        info: ProgressLine.Info?,
        text: String? = null
    ): Notification {
        val body = text ?: getString(R.string.downloading)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (info != null && info.percent >= 0) {
            // A real percentage: a bar with a real max behind it.
            builder.setProgress(100, info.percent, false)
        } else {
            // No total to divide by: a bar that does not pretend, and the bytes
            // and speed in the text instead.
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun updateNotificationDone(title: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.download_done))
            .setContentText(title)
            .setOngoing(false)
            .setAutoCancel(true)
            .build()
        val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(NOTIF_ID, notification)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
