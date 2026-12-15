package com.temoogin.temo

import java.io.File
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/**
 * Fetches one stream the provider listed, in the app, so the address policy is
 * enforced on every hop instead of only on the first one.
 *
 * The engine follows redirects on its own and would not apply this rule, so a
 * provider file is copied here: HTTPS only, always on the provider's own media
 * hosts, at most [MAX_HOPS] hops, and any hop that breaks the rule stops the
 * download. Nothing is retried through another route afterwards.
 */
internal object DirectMedia {
    private const val MAX_HOPS = 5
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val BUFFER = 64 * 1024

    /** A file name the user will recognise, taken from the provider's own title. */
    fun fileName(title: String): String {
        val cleaned = title.replace(Regex("[/\\:*?\"<>|\u0000-\u001f]"), "_").trim().take(80)
        return cleaned.ifBlank { "video" } + ".mp4"
    }

    /**
     * The next address to fetch: [location] resolved against [current], and only
     * when it still passes the provider-media rule. Null means "do not go there".
     */
    fun resolveHop(current: String, location: String?): String? {
        val header = location?.trim().orEmpty()
        if (header.isEmpty()) return null
        val next = try { URI(current).resolve(header).toString() } catch (_: Exception) { return null }
        return next.takeIf { EpornerHttps.isProviderMedia(it) }
    }

    /**
     * Copies [startUrl] into [out]. [onProgress] gets the bytes written and the
     * rate since the last call. Throws when the provider refuses, the chain
     * leaves the allowed hosts, or the transfer stops early.
     */
    fun copy(
        startUrl: String,
        out: File,
        cancelled: () -> Boolean = { false },
        onProgress: (bytes: Long, perSecond: Long) -> Unit = { _, _ -> }
    ) {
        var current = startUrl
        var hop = 0
        var written = 0L
        var lastAt = System.currentTimeMillis()
        var lastBytes = 0L
        while (true) {
            if (!EpornerHttps.isProviderMedia(current)) {
                throw IllegalStateException("Refused a media address outside the provider")
            }
            var conn: HttpsURLConnection? = null
            try {
                conn = (URI(current).toURL().openConnection() as HttpsURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("User-Agent", "Temo/1.1 (Android)")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val next = resolveHop(current, conn.getHeaderField("Location"))
                        ?: throw IllegalStateException("Refused a redirect outside the provider")
                    hop += 1
                    if (hop > MAX_HOPS) throw IllegalStateException("Too many redirects")
                    current = next
                    continue
                }
                if (code !in 200..299) throw IllegalStateException("The provider answered HTTP $code")
                out.outputStream().use { sink ->
                    conn.inputStream.use { source ->
                        val buffer = ByteArray(BUFFER)
                        while (true) {
                            if (cancelled()) throw InterruptedException("cancelled")
                            val read = source.read(buffer)
                            if (read < 0) break
                            sink.write(buffer, 0, read)
                            written += read
                            val now = System.currentTimeMillis()
                            val elapsed = ((now - lastAt) / 1000.0).coerceAtLeast(0.001)
                            if (now - lastAt >= 500) {
                                onProgress(written, ((written - lastBytes) / elapsed).toLong().coerceAtLeast(0L))
                                lastAt = now
                                lastBytes = written
                            }
                        }
                        sink.flush()
                    }
                }
                onProgress(written, 0L)
                if (out.length() <= 0L) throw IllegalStateException("The provider sent no data")
                return
            } finally {
                conn?.disconnect()
            }
        }
    }
}
