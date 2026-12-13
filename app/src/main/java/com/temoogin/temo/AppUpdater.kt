package com.temoogin.temo

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The in-app update: fetch the release APK, show real progress, then hand the file to
 * Android's own installer. Android does not allow a silent self-install, so the last
 * step is always the system prompt; when the phone has not allowed Temo to install
 * packages, the caller is told where the file is instead of the tap doing nothing.
 */
object AppUpdater {

    /** Downloads [url] into the app's cache and reports whole-percent progress. */
    suspend fun download(
        context: Context,
        url: String,
        versionName: String,
        onProgress: (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "temo-" + versionName + ".apk")
        val partial = File(dir, "temo-" + versionName + ".apk.part")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP " + code)
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read = 0L
                    var lastPercent = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        read += n
                        if (total > 0) {
                            val percent = ((read * 100) / total).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            if (total > 0 && partial.length() != total) {
                throw IllegalStateException("short file: " + partial.length() + " of " + total)
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) throw IllegalStateException("could not finish the file")
            target
        } finally {
            connection.disconnect()
        }
    }

    /** Hands the downloaded APK to the system installer, or says where it is. */
    fun install(context: Context, apk: File): String? {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".provider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            null
        } catch (e: Exception) {
            apk.absolutePath
        }
    }

    /** True when this phone lets Temo open the installer at all. */
    fun canInstall(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 26 ||
            context.packageManager.canRequestPackageInstalls()
}
