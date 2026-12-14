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

    /** Which half of the update failed, so the message can say something true. */
    enum class Failure { DOWNLOAD, HANDOFF }

    class UpdateException(val failure: Failure, message: String) : Exception(message)

    /**
     * Downloads [url] into the app's cache and reports whole-percent progress.
     *
     * GitHub release assets answer with a redirect to another host, so the redirects
     * are followed here by hand and the total is taken from the last response: reading
     * the length off the first one is how a complete download gets rejected as broken.
     * When the host sends no length at all, the file is checked against the size and
     * the sha256 published in version.json instead.
     */
    suspend fun download(
        context: Context,
        url: String,
        versionName: String,
        expectedSize: Long = 0L,
        expectedSha256: String = "",
        onProgress: (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "temo-" + versionName + ".apk")
        val partial = File(dir, "temo-" + versionName + ".apk.part")
        val connection = openFollowingRedirects(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw UpdateException(Failure.DOWNLOAD, "HTTP " + code + " from " + connection.url.host)
            }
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
            val got = partial.length()
            val wanted = if (total > 0) total else expectedSize
            if (wanted > 0 && got != wanted) {
                throw UpdateException(
                    Failure.DOWNLOAD,
                    "incomplete: " + got + " of " + wanted + " bytes"
                )
            }
            if (got <= 0L) throw UpdateException(Failure.DOWNLOAD, "empty file")
            if (expectedSha256.isNotBlank()) {
                val actual = sha256(partial)
                if (!actual.equals(expectedSha256, ignoreCase = true)) {
                    throw UpdateException(
                        Failure.DOWNLOAD,
                        "hash " + actual.take(12) + " is not " + expectedSha256.take(12)
                    )
                }
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                throw UpdateException(Failure.DOWNLOAD, "could not finish the file")
            }
            target
        } finally {
            connection.disconnect()
        }
    }

    /** Follows the host's redirects by hand and returns the connection that holds the file. */
    private fun openFollowingRedirects(url: String): HttpURLConnection {
        var current = URL(url)
        repeat(6) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 45000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "*/*")
                setRequestProperty("User-Agent", "Temo/1.1 (Android)")
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw UpdateException(Failure.DOWNLOAD, "redirect without a location")
                }
                current = URL(current, location)
                return@repeat
            }
            return connection
        }
        throw UpdateException(Failure.DOWNLOAD, "too many redirects")
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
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
            throw UpdateException(Failure.HANDOFF, e.message ?: e.javaClass.simpleName)
        }
    }

    /** True when this phone lets Temo open the installer at all. */
    fun canInstall(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 26 ||
            context.packageManager.canRequestPackageInstalls()
}
