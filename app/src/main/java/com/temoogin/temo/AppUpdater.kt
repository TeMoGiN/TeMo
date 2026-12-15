package com.temoogin.temo

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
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
    enum class Failure { NETWORK, DOWNLOAD, STORAGE, HANDOFF }

    class UpdateException(val failure: Failure, message: String, cause: Throwable? = null) : Exception(message, cause)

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
        val dir = ioAt(Failure.STORAGE) {
            File(context.cacheDir, "updates").also {
                if (!it.isDirectory && !it.mkdirs()) throw IOException()
            }
        }
        if (!versionName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,59}"))) {
            throw UpdateException(Failure.DOWNLOAD, "version")
        }
        val target = File(dir, "temo-" + versionName + ".apk")
        // A verified download remains usable after the user enables install permission.
        if (expectedSha256.isNotBlank() && ioAt(Failure.STORAGE) {
            target.isFile && (expectedSize <= 0 || target.length() == expectedSize) &&
                sha256(target).equals(expectedSha256, ignoreCase = true)
        }) {
            onProgress(100)
            return@withContext target
        }
        val partial = ioAt(Failure.STORAGE) { File.createTempFile("temo-", ".apk.part", dir) }
        var connection: HttpURLConnection? = null
        try {
            val response = ioAt(Failure.NETWORK) { openFollowingRedirects(url) }
            connection = response
            val code = ioAt(Failure.NETWORK) { response.responseCode }
            if (code !in 200..299) {
                throw UpdateException(Failure.NETWORK, "HTTP " + code)
            }
            val length = response.contentLengthLong
            val total = if (expectedSize > 0) expectedSize else length
            ioAt(Failure.NETWORK) {
                response.inputStream.use { input ->
                    ioAt(Failure.STORAGE) {
                        partial.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var read = 0L
                            var lastPercent = -1
                            while (true) {
                                val n = ioAt(Failure.NETWORK) { input.read(buffer) }
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                read += n
                                if (total > 0) {
                                    // Verification and the final rename still have to pass.
                                    val percent = ((read * 100) / total).coerceIn(0, 99).toInt()
                                    if (percent != lastPercent) {
                                        lastPercent = percent
                                        onProgress(percent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            ioAt(Failure.STORAGE) {
                val got = partial.length()
                if (got <= 0 || (total > 0 && got != total)) {
                    throw UpdateException(Failure.DOWNLOAD, "size")
                }
                if (expectedSha256.isNotBlank() && !sha256(partial).equals(expectedSha256, ignoreCase = true)) {
                    throw UpdateException(Failure.DOWNLOAD, "checksum")
                }
                if (!partial.renameTo(target)) throw IOException()
            }
            onProgress(100)
            target
        } finally {
            runCatching { connection?.disconnect() }
            // Never confuse a partial or failed file with an installable APK.
            runCatching { partial.delete() }
        }
    }

    private inline fun <T> ioAt(failure: Failure, block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw UpdateException(failure, e.javaClass.simpleName)
    } catch (e: SecurityException) {
        throw UpdateException(failure, e.javaClass.simpleName)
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
            val code = try { connection.responseCode } catch (e: IOException) {
                connection.disconnect()
                throw e
            }
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw UpdateException(Failure.NETWORK, "redirect without a location")
                }
                current = URL(current, location)
                return@repeat
            }
            return connection
        }
        throw UpdateException(Failure.NETWORK, "too many redirects")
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

    /** Hands a verified APK to the Android installer. Does not silently install it. */
    fun install(context: Context, apk: File): String? = try {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".provider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { clipData = ClipData.newRawUri("TeMo update", uri) }
        context.startActivity(intent)
        null
    } catch (e: Exception) {
        throw UpdateException(Failure.HANDOFF, e.javaClass.simpleName, e)
    }

    /** True when this phone lets Temo open the installer at all. */
    fun canInstall(context: Context): Boolean = try {
        android.os.Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()
    } catch (e: Exception) {
        throw UpdateException(Failure.HANDOFF, e.javaClass.simpleName, e)
    }
}
