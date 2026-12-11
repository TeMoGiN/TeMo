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
        const val EXTRA_FILE = "file"
        const val EXTRA_ERROR = "error"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var isDownloading = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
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
                val clipStart = intent.getLongExtra(EXTRA_CLIP_START, -1L).takeIf { it >= 0 }
                val clipEnd = intent.getLongExtra(EXTRA_CLIP_END, -1L).takeIf { it >= 0 }
                val title = intent.getStringExtra(EXTRA_TITLE) ?: url
                startDownload(url, formatSelector, audioOnly, audioFormat, clipStart, clipEnd, title)
            }
        }
        return START_NOT_STICKY
    }

    private fun startDownload(
        url: String,
        formatSelector: String,
        audioOnly: Boolean,
        audioFormat: String,
        clipStartSec: Long?,
        clipEndSec: Long?,
        title: String
    ) {
        isDownloading = true
        startForeground(NOTIF_ID, buildNotification(title, 0, -1))
        val startedAt = System.currentTimeMillis()

        scope.launch {
            try {
                val option = FormatOption(
                    key = "service",
                    label = title,
                    detail = "",
                    formatSelector = formatSelector,
                    audioOnly = audioOnly
                )
                val request = Downloader.buildRequest(
                    url, option, audioFormat, clipStartSec, clipEndSec
                )
                YoutubeDL.getInstance().execute(
                    request,
                    processId = PROCESS_ID,
                    callback = { progress, etaInSeconds, _ ->
                        val pct = progress.toInt().coerceIn(0, 100)
                        updateNotification(title, pct, etaInSeconds)
                        sendBroadcast(
                            Intent(BROADCAST_PROGRESS)
                                .setPackage(packageName)
                                .putExtra(EXTRA_PROGRESS, pct)
                                .putExtra(EXTRA_ETA, etaInSeconds)
                        )
                    }
                )
                val file = findNewestFile(startedAt)
                if (file != null) {
                    HistoryStore.add(
                        this@DownloadService,
                        HistoryItem(
                            title = title,
                            path = file.absolutePath,
                            sizeBytes = file.length(),
                            dateMs = System.currentTimeMillis()
                        )
                    )
                    updateNotificationDone(title)
                    sendBroadcast(
                        Intent(BROADCAST_DONE)
                            .setPackage(packageName)
                            .putExtra(EXTRA_FILE, file.absolutePath)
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
                        .putExtra(EXTRA_ERROR, e.message ?: e.toString())
                )
            } finally {
                isDownloading = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    /** Newest finished file in Downloads/Temo created after the download started. */
    private fun findNewestFile(sinceMs: Long): File? {
        val dir = Downloader.downloadDir
        if (!dir.exists()) return null
        return dir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    file.lastModified() >= sinceMs - 2000 &&
                    !file.name.endsWith(".part") &&
                    !file.name.endsWith(".ytdl") &&
                    !file.name.endsWith(".temp")
            }
            ?.maxByOrNull { it.lastModified() }
    }

    private fun buildNotification(title: String, progress: Int, etaSec: Long): Notification {
        val text = if (progress > 0) {
            val eta = if (etaSec > 0) " • ${getString(R.string.eta_seconds, etaSec)}" else ""
            "$progress%$eta"
        } else {
            getString(R.string.downloading)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(title: String, progress: Int, etaSec: Long) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(NOTIF_ID, buildNotification(title, progress, etaSec))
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
