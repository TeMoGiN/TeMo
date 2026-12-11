package com.temoogin.temo

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Initializes the on-device yt-dlp engine (bundled Python + yt-dlp binary
 * shipped inside the ytdlp-android library) once, in the background.
 * First launch extracts the Python runtime, which takes a few seconds.
 */
class TemoApp : Application() {

    @Volatile
    var engineReady = false

    @Volatile
    var engineError: String? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                YoutubeDL.getInstance().init(this@TemoApp)
                FFmpeg.getInstance().init(this@TemoApp)
                engineReady = true
            } catch (e: Exception) {
                engineError = e.message ?: e.toString()
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                DownloadService.CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
            }
            getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(channel)
        }
    }
}
