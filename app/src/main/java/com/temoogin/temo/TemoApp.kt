package com.temoogin.temo

import android.app.Application
import android.content.Intent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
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

    companion object {
        /** Settings prefs, also used for the chosen app language. */
        const val PREFS = "temo_settings"

        /** BCP 47 tag of the language the user picked, or absent for the default. */
        const val KEY_LANG = "app_language"

        /** English is the app's default language. */
        const val DEFAULT_LANG = "en"

        /** Whether the video preview card is shown; on by default. */
        const val KEY_PREVIEW = "show_preview"

        /** Off by default: the listen buttons only exist when he turns them on. */
        const val KEY_LISTEN_CUT = "listen_cut"

        /** On by default: the frame at the mark is the thing he asked for. */
        const val KEY_FRAME_MARK = "frame_mark"
    }

    @Volatile
    var engineReady = false

    @Volatile
    var engineError: String? = null

    override fun onCreate() {
        super.onCreate()
        installCrashHandler()
        applySavedLanguage()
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

    /**
     * Writes any uncaught crash to a file and opens the crash screen, which
     * runs in its own process so it survives this one dying.
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                CrashLogger.record(this, thread, error)
            } catch (t: Throwable) {
                // A crash handler must never fail.
            }
            try {
                startActivity(
                    Intent(this, CrashActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            } catch (t: Throwable) {
                // Next launch still shows the report.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /**
     * Applies the language saved by the drawer picker before the first activity
     * is created, so the choice survives restarts on every Android version.
     */
    private fun applySavedLanguage() {
        val tag = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_LANG, DEFAULT_LANG) ?: DEFAULT_LANG
        val current = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (!current.equals(tag, ignoreCase = true)) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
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
