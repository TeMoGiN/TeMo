package com.temoogin.temo

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the last crash report in app storage so it can be shown and copied
 * even when the app itself dies. Only one report is kept.
 */
object CrashLogger {

    private const val DIR = "crashes"
    private const val FILE = "last-crash.txt"

    private fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    fun file(context: Context): File = File(dir(context), FILE)

    fun exists(context: Context): Boolean = file(context).isFile

    fun read(context: Context): String = try {
        file(context).readText()
    } catch (e: Exception) {
        ""
    }

    fun clear(context: Context) {
        try {
            file(context).delete()
        } catch (e: Exception) {
            // Nothing to clean up.
        }
    }

    /** Writes the report; never throws, a crash handler must not fail. */
    fun record(context: Context, thread: Thread, error: Throwable) {
        try {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val version = try {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    info.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    info.versionCode.toLong()
                }
                "${info.versionName} ($code)"
            } catch (e: Exception) {
                "?"
            }
            val report = buildString {
                append("Temo Downloader crash report\n")
                append("Time: ").append(stamp).append('\n')
                append("App: ").append(version).append('\n')
                append("Android: ").append(Build.VERSION.RELEASE)
                append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
                append("Thread: ").append(thread.name).append('\n')
                append('\n')
                append(error.toString()).append('\n')
                append(error.stackTraceToString())
            }
            file(context).writeText(report)
        } catch (t: Throwable) {
            // Storage full or unreadable: nothing useful to do from a crash handler.
        }
    }
}
