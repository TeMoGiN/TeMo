package com.temoogin.temo

import android.content.Context
import android.os.Environment
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlin.math.ceil

/**
 * One downloadable stream shown in the quality picker.
 *
 * @param formatSelector the exact yt-dlp `-f` value to download this option.
 * @param audioOnly true when this option is an audio-only stream.
 */
data class FormatOption(
    val key: String,
    val label: String,
    val detail: String,
    val formatSelector: String,
    val audioOnly: Boolean,
    /** The size the source reported for this stream, or 0 when it said nothing. */
    val sizeBytes: Long = 0L,
    /** The resolved media URL for this stream, or "" when it has none. */
    val mediaUrl: String = "",
    /** True when [mediaUrl] is itself the file to download, not just a size hint. */
    val direct: Boolean = false
)

data class VideoMeta(
    val title: String,
    val uploader: String,
    val durationSec: Long,
    /** Thumbnail image URL from the same metadata, or "" when the site gives none. */
    val thumbnail: String,
    val formats: List<FormatOption>,
    /** True when the source offers a stream that carries audio and no video. */
    val hasAudioOnly: Boolean = false
)

/** What a link is, without touching its formats: title, channel and the text that may name the cast. */
data class VideoIdentity(
    val title: String,
    val uploader: String,
    val description: String,
    val channelId: String,
    val videoId: String,
    val webpageUrl: String,
    /** The engine's own name for the site, like "PornHub" or "Youtube". */
    val extractorKey: String = "",
    val durationSec: Long = 0L,
    val viewCount: Long = 0L,
    val thumbnail: String = "",
    val fallbackSiteMeta: SiteMeta? = null
)

object Downloader {

    /** Up to this long a clip keeps an exact cut; longer ones are copied fast. */
    private const val EXACT_CUT_MAX_SEC = 120.0

    /** How long all the container probes together may take. */
    private const val PROBE_BUDGET_MS = 8_000L

    /** A probe that cannot finish in this much time is not worth starting. */
    private const val MIN_PROBE_MS = 1_500L

    /** At most this many formats get measured; the rest say they are unknown. */
    private const val MAX_PROBES = 2

    /** Public Downloads/Temo — reachable by the user and other apps. */
    val downloadDir: File
        get() = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Temo"
        )

    /**
     * Fetches the video metadata and builds the quality list:
     * combined (video+audio) formats, video-only formats (auto-merged with
     * the best audio) and audio-only formats.
     */

    /**
     * Reads what the link is: title, channel and the description that may
     * carry a credit line. No format work, so it is quick, and the similar
     * screen can ask about a link before anything is downloaded.
     */
    fun identify(url: String): VideoIdentity {
        val info = YoutubeDL.getInstance().getInfo(url)
        return VideoIdentity(
            title = info.title?.takeIf { it.isNotBlank() } ?: url,
            uploader = info.uploader ?: "",
            description = info.description ?: "",
            channelId = info.uploaderId ?: "",
            videoId = info.id ?: "",
            webpageUrl = info.webpageUrl ?: url,
            extractorKey = info.extractorKey ?: "",
            durationSec = info.duration.toLong().coerceAtLeast(0),
            viewCount = info.viewCount?.toLongOrNull()?.coerceAtLeast(0) ?: 0L,
            thumbnail = info.thumbnail.orEmpty()
        )
    }

    fun fetchFormats(context: Context, url: String): VideoMeta {
        val info = try {
            YoutubeDL.getInstance().getInfo(url)
        } catch (e: Exception) {
            // One provider's own metadata request goes over plain HTTP inside the
            // engine. When that single request is reset, the same request over
            // HTTPS gives the same streams; anything else keeps the real error.
            if (EpornerHandling.isMetadataReset(url, e.message)) {
                EpornerHttps.meta(
                    url,
                    context.getString(R.string.fmt_best_quality),
                    context.getString(R.string.fmt_video_audio)
                )?.let { return it }
            }
            throw e
        }
        val title = info.title?.takeIf { it.isNotBlank() } ?: url
        val uploader = info.uploader ?: ""
        val thumbnail = info.thumbnail ?: ""
        // yt-dlp reports fractional seconds. Truncating made a 4.9 s video look
        // 4 s long, so a clip ending at 5 s was rejected as "past the end".
        val durationSec = (info.duration as? Number)?.toDouble()
            ?.takeIf { it > 0.0 }
            ?.let { ceil(it).toLong() }
            ?: 0L

        val raw = info.formats.orEmpty()
        val options = mutableListOf<FormatOption>()

        // The picture size, worked out once per format: the format's own field
        // first, then anything else the source said, then the file's own header.
        val heights = resolveHeights(info, raw)

        val combined = raw
            .filter { f -> f.vcodec != "none" && f.acodec != "none" }
            .sortedByDescending { heightOf(heights, it) }
        val videoOnly = raw
            .filter { f -> f.vcodec != "none" && f.acodec == "none" }
            .sortedByDescending { heightOf(heights, it) }
        val audioOnly = raw
            .filter { f -> f.vcodec == "none" && f.acodec != "none" }
            .sortedByDescending { bitrateOf(it) }

        // Best quality, let yt-dlp choose, but say what "best" actually means here.
        val bestHeight = (combined + videoOnly)
            .map { heightOf(heights, it) }
            .filter { it > 0 }
            .maxOrNull() ?: 0
        val bestSize = (combined + videoOnly).map { sizeOf(it) }.filter { it > 0 }.maxOrNull() ?: 0L
        options += FormatOption(
            key = "best",
            label = context.getString(R.string.fmt_best_quality),
            detail = listOfNotNull(
                context.getString(R.string.fmt_video_audio),
                if (bestHeight > 0) context.getString(R.string.fmt_upto, "${bestHeight}p") else null,
                if (bestSize > 0) "~" + formatSize(bestSize) else null
            ).joinToString(" • "),
            formatSelector = "bestvideo+bestaudio/best",
            audioOnly = false,
            sizeBytes = bestSize
        )

        // Combined video+audio in a single file.
        for (f in combined) {
            val id = f.formatId ?: continue
            val h = heightOf(heights, f)
            options += FormatOption(
                key = "c$id",
                label = videoLabel(context, f, h),
                detail = videoDetail(context, f, context.getString(R.string.fmt_with_audio), h),
                formatSelector = id,
                audioOnly = false,
                sizeBytes = sizeOf(f),
                mediaUrl = f.url ?: ""
            )
        }

        // Video-only streams (yt-dlp merges the best audio automatically).
        for (f in videoOnly) {
            val id = f.formatId ?: continue
            // Skip heights already offered as combined formats.
            val h = heightOf(heights, f)
            if (h > 0 && combined.any { heightOf(heights, it) == h }) continue
            options += FormatOption(
                key = "v$id",
                label = videoLabel(context, f, h),
                detail = videoDetail(context, f, context.getString(R.string.fmt_video_only_detail), h),
                formatSelector = "$id+bestaudio/best",
                audioOnly = false,
                sizeBytes = sizeOf(f)
            )
        }

        // Audio-only streams: bitrate and size, the same way video rows show theirs.
        for (f in audioOnly) {
            val id = f.formatId ?: continue
            options += FormatOption(
                key = "a$id",
                label = listOfNotNull(
                    context.getString(R.string.fmt_audio_only),
                    f.ext?.takeIf { it.isNotBlank() }
                ).joinToString(" • "),
                detail = audioDetail(f),
                formatSelector = id,
                audioOnly = true,
                sizeBytes = sizeOf(f),
                mediaUrl = f.url ?: ""
            )
        }

        // Generic "best audio" entry (used by the audio-only switch).
        val bestBitrate = audioOnly.map { bitrateOf(it) }.filter { it > 0 }.maxOrNull() ?: 0
        options += FormatOption(
            key = "bestaudio",
            label = context.getString(R.string.fmt_best_audio),
            detail = listOfNotNull(
                context.getString(R.string.fmt_audio_only),
                if (bestBitrate > 0) {
                    context.getString(R.string.fmt_upto, context.getString(R.string.fmt_bps, bestBitrate))
                } else null
            ).joinToString(" • "),
            formatSelector = "bestaudio",
            audioOnly = true
        )

        return VideoMeta(title, uploader, durationSec, thumbnail, options, audioOnly.isNotEmpty())
    }

    private fun heightOf(
        heights: Map<String, Int>,
        f: com.yausername.youtubedl_android.mapper.VideoFormat
    ): Int {
        val id = f.formatId ?: return 0
        return heights[id] ?: 0
    }

    /**
     * Works out the picture size of every video format, in the order that is
     * most likely to be right and least likely to be a guess:
     *
     * 1. the format's own height, which most extractors fill in;
     * 2. the same number written into format_note ("720p", "1280x720");
     * 3. the format id ("mp4-720p", "hls-1080");
     * 4. the file name in the stream URL ("..._720p.mp4");
     * 5. the top-level height, but only when the source offers one video format
     *    in total, because otherwise it describes only the best of them;
     * 6. the file itself, by reading the size out of the MP4 header;
     * 7. nothing, and the row says the source did not report it.
     *
     * Step 6 is the only one that costs a network request, so it runs last, for
     * at most two formats, inside one shared time budget.
     */
    private fun resolveHeights(
        info: com.yausername.youtubedl_android.mapper.VideoInfo,
        formats: List<com.yausername.youtubedl_android.mapper.VideoFormat>
    ): Map<String, Int> {
        val heights = HashMap<String, Int>()
        val video = formats.filter { f -> f.vcodec != "none" }

        for (f in video) {
            val id = f.formatId ?: continue
            val direct = (f.height as? Number)?.toInt() ?: 0
            if (direct > 0) {
                heights[id] = direct
                continue
            }
            val fromText = heightFromText(f.formatNote)
                ?: heightFromText(f.formatId)
                ?: heightFromText(pathOf(f.url))
            if (fromText != null) heights[id] = fromText
        }

        if (video.size == 1) {
            val only = video.first()
            val id = only.formatId
            if (id != null && heights[id] == null) {
                val top = (info.height as? Number)?.toInt()?.takeIf { it > 0 }
                    ?: heightFromText(info.resolution)
                if (top != null) heights[id] = top
            }
        }

        // Nothing said it, so read the container: only for the formats that
        // could be an MP4 at all, and only within one shared budget.
        val unknown = video.filter { f ->
            val id = f.formatId
            id != null && heights[id] == null && Mp4Probe.looksLikeMp4(f.url ?: "")
        }
        if (unknown.isNotEmpty()) {
            val deadline = System.currentTimeMillis() + PROBE_BUDGET_MS
            for (f in unknown.take(MAX_PROBES)) {
                val left = deadline - System.currentTimeMillis()
                if (left < MIN_PROBE_MS) break
                val id = f.formatId ?: continue
                val size = Mp4Probe.sizeOf(
                    f.url ?: continue,
                    f.httpHeaders ?: emptyMap(),
                    left
                ) ?: continue
                val h = size.second
                if (h > 0) heights[id] = h
            }
        }
        return heights
    }

    /**
     * The height written inside a piece of text, if there is one: "720p",
     * "720p60", "1280x720", "hd720". Bare numbers are ignored on purpose, since
     * an id like "137" says nothing about the picture size.
     */
    private fun heightFromText(raw: String?): Int? {
        val s = raw?.lowercase()?.trim() ?: return null
        if (s.isEmpty()) return null

        val dims = Regex("(\\d{3,4})\\s*[x×]\\s*(\\d{3,4})").find(s)
        if (dims != null) {
            val h = dims.groupValues[2].toIntOrNull()
            if (h != null && h in 144..4320) return h
        }
        val p = Regex("(\\d{3,4})\\s*p").find(s)
        if (p != null) {
            val h = p.groupValues[1].toIntOrNull()
            if (h != null && h in 144..4320) return h
        }
        val named = Regex("(?:hd|fhd|uhd|sd)\\s*(\\d{3,4})").find(s)
        if (named != null) {
            val h = named.groupValues[1].toIntOrNull()
            if (h != null && h in 144..4320) return h
        }
        return null
    }

    /** The path of a URL without its query string, for the name-based guess. */
    private fun pathOf(url: String?): String? {
        val u = url ?: return null
        if (u.isBlank()) return null
        return u.substringBefore('?')
    }

    private fun sizeOf(f: com.yausername.youtubedl_android.mapper.VideoFormat): Long =
        if (f.fileSize > 0) f.fileSize else f.fileSizeApproximate

    private fun bitrateOf(f: com.yausername.youtubedl_android.mapper.VideoFormat): Int {
        val tbr = (f.tbr as? Number)?.toInt() ?: 0
        if (tbr > 0) return tbr
        val abr = (f.abr as? Number)?.toInt() ?: 0
        return if (abr > 0) abr else 0
    }

    /** "1080p" or "1080p60"; blank when the size could not be established. */
    private fun resolutionText(
        f: com.yausername.youtubedl_android.mapper.VideoFormat,
        height: Int
    ): String {
        val fps = (f.fps as? Number)?.toInt() ?: 0
        if (height > 0) return if (fps >= 50) "${height}p$fps" else "${height}p"
        return ""
    }

    private fun videoLabel(
        context: Context,
        f: com.yausername.youtubedl_android.mapper.VideoFormat,
        height: Int
    ): String {
        val res = resolutionText(f, height)
        val ext = f.ext?.takeIf { it.isNotBlank() }
        return if (res.isNotBlank()) {
            listOfNotNull(res, ext).joinToString(" • ")
        } else {
            listOfNotNull(context.getString(R.string.fmt_video), ext).joinToString(" • ")
        }
    }

    /** Kind, codec, size, and a plain note when the source gave no resolution at all. */
    private fun videoDetail(
        context: Context,
        f: com.yausername.youtubedl_android.mapper.VideoFormat,
        kind: String,
        height: Int
    ): String {
        val parts = mutableListOf(kind)
        codecText(f).takeIf { it.isNotBlank() }?.let { parts.add(it) }
        val size = sizeOf(f)
        if (size > 0) {
            parts.add(if (f.fileSize > 0) formatSize(size) else "~" + formatSize(size))
        }
        if (resolutionText(f, height).isBlank()) {
            parts.add(context.getString(R.string.fmt_quality_unknown))
        }
        return parts.joinToString(" • ")
    }

    private fun audioDetail(f: com.yausername.youtubedl_android.mapper.VideoFormat): String {
        val parts = mutableListOf<String>()
        val bitrate = bitrateOf(f)
        if (bitrate > 0) parts.add("$bitrate kbps")
        shortCodec(f.acodec).takeIf { it.isNotBlank() }?.let { parts.add(it) }
        val size = sizeOf(f)
        if (size > 0) {
            parts.add(if (f.fileSize > 0) formatSize(size) else "~" + formatSize(size))
        }
        if (parts.isEmpty()) parts.add("-")
        return parts.joinToString(" • ")
    }

    private fun codecText(f: com.yausername.youtubedl_android.mapper.VideoFormat): String {
        val v = shortCodec(f.vcodec)
        val a = shortCodec(f.acodec)
        return when {
            v.isNotBlank() && a.isNotBlank() -> "$v/$a"
            v.isNotBlank() -> v
            else -> a
        }
    }

    private fun shortCodec(raw: String?): String {
        val c = raw?.trim().orEmpty()
        if (c.isEmpty() || c.equals("none", ignoreCase = true)) return ""
        return when {
            c.startsWith("avc1") || c.startsWith("avc3") -> "h264"
            c.startsWith("hvc1") || c.startsWith("hev1") -> "hevc"
            c.startsWith("av01") -> "av1"
            c.startsWith("vp09") || c.startsWith("vp9") -> "vp9"
            c.startsWith("vp08") || c.startsWith("vp8") -> "vp8"
            c.startsWith("mp4a") -> "aac"
            c.startsWith("opus") -> "opus"
            c.startsWith("vorbis") -> "vorbis"
            else -> c.substringBefore('.')
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        return "%.2f GB".format(mb / 1024.0)
    }

    /**
     * Builds the yt-dlp request for the chosen option.
     *
     * @param audioFormat "mp3" or "m4a" (used only for audio-only downloads).
     * @param clipStartSec / clipEndSec seconds; null = whole video.
     * @param outputDir where yt-dlp writes; the service passes a per-download
     *        staging folder so a re-download never collides with an old file.
     */
    fun buildRequest(
        url: String,
        option: FormatOption,
        audioFormat: String,
        clipStartSec: Double?,
        clipEndSec: Double?,
        outputDir: File = downloadDir
    ): YoutubeDLRequest {
        if (!outputDir.exists()) outputDir.mkdirs()
        val request = YoutubeDLRequest(url)
        request.addOption("--no-playlist")
        request.addOption("--no-mtime")
        request.addOption("-o", File(outputDir, "%(title)s.%(ext)s").absolutePath)

        if (option.audioOnly) {
            request.addOption("-f", option.formatSelector)
            request.addOption("-x")
            request.addOption("--audio-format", audioFormat)
            request.addOption("--audio-quality", "0")
        } else {
            request.addOption("-f", option.formatSelector)
            // Remux to mp4 when possible so the file plays everywhere.
            request.addOption("--remux-video", "mp4")
        }

        if (clipStartSec != null && clipEndSec != null && clipEndSec > clipStartSec) {
            // yt-dlp takes fractional seconds: *60.4-120.9
            val from = "%.1f".format(java.util.Locale.US, clipStartSec)
            val to = "%.1f".format(java.util.Locale.US, clipEndSec)
            request.addOption("--download-sections", "*$from-$to")
            // Forcing a keyframe at the cut re-encodes the whole section, which
            // runs at about real time: fine for a short clip, a twenty minute
            // wait for a long one. Long ranges are copied instead, so they finish
            // at network speed and start at the nearest keyframe before the mark.
            if (clipEndSec - clipStartSec <= EXACT_CUT_MAX_SEC) {
                request.addOption("--force-keyframes-at-cuts")
            }
        }
        return request
    }

    /**
     * A free path in [dir] for [name]: "Title.mp4", then "Title (2).mp4" and so
     * on, so downloading the same video again at another quality keeps both files.
     */
    fun uniqueTarget(dir: File, name: String): File {
        if (!dir.exists()) dir.mkdirs()
        var target = File(dir, name)
        if (!target.exists()) return target
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (target.exists()) {
            target = File(dir, "$base ($n)$ext")
            n++
        }
        return target
    }
}
