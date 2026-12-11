package com.temoogin.temo

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the picture size out of an MP4 file without downloading it.
 *
 * Most extractors hand yt-dlp a width and height per format, but some leave
 * them out and then the file itself is the only place the number exists. In an
 * MP4 the size sits in the movie header: moov -> trak -> tkhd, whose last eight
 * bytes are the track width and height as 16.16 fixed point. Only the head of
 * the file is fetched, plus the tail when the header sits at the end (which is
 * where it lives unless the file was written "faststart"), plus the header
 * itself when it straddles both.
 *
 * WebM is EBML rather than a box tree, and is left alone on purpose: the row
 * says the source did not report the size instead of showing a guess.
 *
 * Nothing here touches Android, so the same code runs and is tested on a plain
 * JVM as well as on the phone.
 */
object Mp4Probe {

    /** Enough of the start of a file to hold ftyp plus a faststart moov. */
    private const val HEAD_BYTES = 1_000_000L

    /** Enough of the end of a file to find a moov that was written last. */
    private const val TAIL_BYTES = 600_000L

    /** How much of a movie header to ask for at a time. */
    private const val CHUNK_BYTES = 262_144L

    /** A movie header bigger than this is not worth fetching for one number. */
    private const val MAX_MOOV_BYTES = 8_000_000L

    /** Everything a probe may do, start to finish, in one call. */
    private const val DEFAULT_BUDGET_MS = 9_000L

    /**
     * The size of the first video track in [url], or null when it cannot be
     * read: not an MP4, a server that ignores range requests, a header that is
     * larger than the budget, or a track with no picture in it.
     */
    fun sizeOf(
        url: String,
        headers: Map<String, String> = emptyMap(),
        budgetMs: Long = DEFAULT_BUDGET_MS
    ): Pair<Int, Int>? {
        if (!looksLikeMp4(url)) return null
        val deadline = System.currentTimeMillis() + budgetMs
        return try {
            probe(url, headers, deadline)
        } catch (t: Throwable) {
            // A probe is a nicety; a failure must never break the format list.
            null
        }
    }

    /**
     * True for the containers this parser understands, judged by the URL.
     *
     * The trailing slashes matter: sites serve ".../clip_hq.mp4/?d=2234", where
     * the extension is followed by a slash and then the query. Checking only
     * for a path that ends with ".mp4" skipped the probe on exactly those.
     */
    fun looksLikeMp4(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').trimEnd('/').lowercase()
        return path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".m4a") ||
            path.endsWith(".mov") || path.endsWith(".3gp")
    }

    private fun probe(
        url: String,
        headers: Map<String, String>,
        deadline: Long
    ): Pair<Int, Int>? {
        val head = fetchRange(url, headers, 0L, HEAD_BYTES - 1L, deadline) ?: return null
        val total = head.total

        // Case 1: the movie header is inside the part we already have.
        val inHead = findMoovInHead(head.bytes, 0L, total)
        if (inHead != null && inHead.second <= head.bytes.size.toLong()) {
            return trackSize(head.bytes.copyOfRange(inHead.first.toInt(), (inHead.first + inHead.second).toInt()))
        }

        // Case 2: it was the box that ran past our window, so read it in pieces.
        if (inHead != null) return readMoov(url, headers, inHead.first, inHead.second, deadline)

        // Case 3: the header is at the end of the file.
        if (total > 0L) {
            val tailLen = minOf(TAIL_BYTES, total)
            val tailStart = total - tailLen
            val tail = fetchRange(url, headers, tailStart, total - 1L, deadline) ?: return null
            val inTail = findMoovInTail(tail.bytes, tailStart)
            if (inTail != null) {
                val moovStart = inTail.first
                val moovSize = inTail.second
                if (moovStart >= tailStart && moovStart + moovSize <= tailStart + tail.bytes.size) {
                    val from = (moovStart - tailStart).toInt()
                    return trackSize(tail.bytes.copyOfRange(from, from + moovSize.toInt()))
                }
                if (moovSize >= 8L) {
                    return readMoov(url, headers, moovStart, moovSize, deadline)
                }
            }
        }
        return null
    }

    /**
     * Reads a movie header in chunks and stops as soon as a track with a picture
     * has been parsed. The header carries the full sample tables, so on a long
     * video it can be megabytes; the first track's size words sit near its start,
     * which is why the first chunk is usually the only one needed.
     */
    private fun readMoov(
        url: String,
        headers: Map<String, String>,
        start: Long,
        size: Long,
        deadline: Long
    ): Pair<Int, Int>? {
        if (size < 8L) return null
        val limit = minOf(size, MAX_MOOV_BYTES)
        var collected = ByteArray(0)
        var read = 0L
        while (read < limit) {
            val to = minOf(start + read + CHUNK_BYTES - 1L, start + limit - 1L)
            val part = fetchRange(url, headers, start + read, to, deadline) ?: break
            if (part.bytes.isEmpty()) break
            collected += part.bytes
            read += part.bytes.size
            val dims = trackSize(collected)
            if (dims != null) return dims
        }
        return trackSize(collected)
    }

    // ---------- box tree ----------

    /**
     * Walks the top-level boxes of a window that starts at the beginning of the
     * file and returns the position and size of moov, even when moov is only
     * partly inside the window.
     */
    private fun findMoovInHead(bytes: ByteArray, base: Long, total: Long): Pair<Long, Long>? {
        var pos = 0
        while (pos + 8 <= bytes.size) {
            var size = readUInt32(bytes, pos).toLong()
            val type = fourCC(bytes, pos + 4)
            var header = 8L
            if (size == 1L) {
                if (pos + 16 > bytes.size) return null
                size = readUInt64(bytes, pos + 8)
                header = 16L
            } else if (size == 0L) {
                // Runs to the end of the file.
                size = if (total > 0L) total - (base + pos) else bytes.size - pos.toLong()
            }
            if (size < header) return null
            if (type == "moov") return (base + pos) to size
            if (pos + size > bytes.size) return null
            pos += size.toInt()
        }
        return null
    }

    /**
     * Finds moov in a window taken from the end of the file, by looking for the
     * box name and checking the size word in front of it.
     */
    private fun findMoovInTail(bytes: ByteArray, base: Long): Pair<Long, Long>? {
        var i = bytes.size - 8
        while (i >= 4) {
            if (fourCC(bytes, i) == "moov") {
                val start = i - 4
                var size = readUInt32(bytes, start).toLong()
                if (size == 1L && start + 16 <= bytes.size) {
                    size = readUInt64(bytes, start + 8)
                } else if (size == 0L) {
                    size = bytes.size - start.toLong()
                }
                if (size >= 8L && start + size <= bytes.size) {
                    return (base + start) to size
                }
                if (size in 8L..MAX_MOOV_BYTES) {
                    return (base + start) to size
                }
            }
            i--
        }
        return null
    }

    /**
     * Walks moov for the first track with a picture and returns its size. A box
     * that runs past the end of what we have read is walked as far as it goes
     * rather than abandoned, which is what lets the first chunk answer.
     */
    private fun trackSize(moov: ByteArray): Pair<Int, Int>? {
        if (moov.size < 16) return null
        var pos = 8
        while (pos + 8 <= moov.size) {
            val size = readUInt32(moov, pos).toLong()
            val type = fourCC(moov, pos + 4)
            if (size < 8L) return null
            val ends = pos + size
            val end = if (ends > moov.size) moov.size else ends.toInt()
            if (type == "trak") {
                val dims = trakSize(moov, pos + 8, end)
                if (dims != null) return dims
            }
            if (ends > moov.size) return null
            pos = ends.toInt()
        }
        return null
    }

    /** Walks one trak for tkhd and reads the 16.16 width and height. */
    private fun trakSize(buf: ByteArray, from: Int, to: Int): Pair<Int, Int>? {
        var pos = from
        while (pos + 8 <= to) {
            val size = readUInt32(buf, pos).toLong()
            val type = fourCC(buf, pos + 4)
            if (size < 8L) return null
            val ends = pos + size
            val end = if (ends > to) to else ends.toInt()
            if (type == "tkhd") {
                val dims = tkhdSize(buf, pos + 8, end)
                if (dims != null) return dims
            }
            if (ends > to) return null
            pos = ends.toInt()
        }
        return null
    }

    /**
     * tkhd layout: version and flags, times, track id, then reserved words and
     * a transform matrix, then width and height. Version 1 uses 64-bit times,
     * which moves the size words twelve bytes further in.
     */
    private fun tkhdSize(buf: ByteArray, from: Int, to: Int): Pair<Int, Int>? {
        if (to - from < 84) return null
        val version = buf[from].toInt()
        val sizeAt = if (version == 1) from + 88 else from + 76
        if (sizeAt + 8 > to) return null
        val w = fixed1616(buf, sizeAt)
        val h = fixed1616(buf, sizeAt + 4)
        if (w <= 0 || h <= 0) return null
        return w to h
    }

    // ---------- bytes ----------

    private fun readUInt32(b: ByteArray, at: Int): Long {
        if (at < 0 || at + 4 > b.size) return -1L
        return ((b[at].toLong() and 0xFF) shl 24) or
            ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or
            (b[at + 3].toLong() and 0xFF)
    }

    private fun readUInt64(b: ByteArray, at: Int): Long {
        if (at < 0 || at + 8 > b.size) return -1L
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
        return v
    }

    private fun fixed1616(b: ByteArray, at: Int): Int {
        val raw = readUInt32(b, at)
        if (raw < 0) return 0
        return (raw / 65536L).toInt()
    }

    private fun fourCC(b: ByteArray, at: Int): String {
        if (at < 0 || at + 4 > b.size) return ""
        return String(byteArrayOf(b[at], b[at + 1], b[at + 2], b[at + 3]), Charsets.ISO_8859_1)
    }

    // ---------- http ----------

    private class Fetched(val bytes: ByteArray, val total: Long)

    /**
     * Reads [from]..[to] of a remote file. Servers that ignore the range header
     * are handled by reading what they send and stopping at the cap; a server
     * that ignores it when we ask for a middle slice gives up instead, which
     * leaves the row saying the size is unknown rather than a wrong number.
     */
    private fun fetchRange(
        url: String,
        headers: Map<String, String>,
        from: Long,
        to: Long,
        deadline: Long
    ): Fetched? {
        var current = url
        var hops = 0
        while (hops < 5) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining < 500L) return null
            val conn = (URL(current).openConnection() as? HttpURLConnection) ?: return null
            try {
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = true
                conn.connectTimeout = minOf(remaining, 4_000L).toInt()
                conn.readTimeout = minOf(remaining, 6_000L).toInt()
                conn.setRequestProperty("Range", "bytes=$from-$to")
                for ((k, v) in headers) {
                    if (k.isBlank() || v.isBlank()) continue
                    if (k.equals("Range", ignoreCase = true)) continue
                    try {
                        conn.setRequestProperty(k, v)
                    } catch (t: Throwable) {
                        // A header the platform refuses is not worth failing over.
                    }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location") ?: return null
                    current = location
                    hops++
                    continue
                }
                if (code != 200 && code != 206) return null
                // A server that ignores the range header sends the file from
                // byte zero, which would put our window at the wrong offset and
                // could turn into a wrong number. Only a whole-file answer to a
                // request that starts at zero is usable.
                if (code == 200 && from > 0L) return null
                val cap = (to - from + 1L).coerceAtMost(64L * 1024L * 1024L).toInt()
                val stream = conn.inputStream
                val out = ByteArrayOutputStream(minOf(cap, 1 shl 20))
                val buf = ByteArray(64 * 1024)
                var read = 0L
                while (read < cap) {
                    val n = stream.read(buf, 0, minOf(buf.size.toLong(), cap - read).toInt())
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    read += n
                }
                try {
                    stream.close()
                } catch (t: Throwable) {
                    // Nothing to do.
                }
                if (read <= 0L) return null
                var total = parseTotal(conn.getHeaderField("Content-Range"))
                if (total <= 0L && code == 200) {
                    val declared = conn.getHeaderField("Content-Length")?.trim()?.toLongOrNull() ?: 0L
                    total = if (declared > 0L) declared else read
                }
                return Fetched(out.toByteArray(), total)
            } catch (t: Throwable) {
                return null
            } finally {
                try {
                    conn.disconnect()
                } catch (t: Throwable) {
                    // Nothing to do.
                }
            }
        }
        return null
    }

    /** "bytes 0-999/12345678" -> 12345678. */
    private fun parseTotal(contentRange: String?): Long {
        val cr = contentRange ?: return 0L
        val slash = cr.lastIndexOf('/')
        if (slash < 0 || slash + 1 >= cr.length) return 0L
        val total = cr.substring(slash + 1).trim()
        if (total == "*") return 0L
        return total.toLongOrNull() ?: 0L
    }
}
