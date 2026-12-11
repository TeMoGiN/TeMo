package com.temoogin.temo

import android.os.Environment
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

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
    val audioOnly: Boolean
)

data class VideoMeta(
    val title: String,
    val uploader: String,
    val durationSec: Long,
    val formats: List<FormatOption>
)

object Downloader {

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
    fun fetchFormats(url: String): VideoMeta {
        val info = YoutubeDL.getInstance().getInfo(url)
        val title = info.title?.takeIf { it.isNotBlank() } ?: url
        val uploader = info.uploader ?: ""
        val durationSec = (info.duration as? Number)?.toLong() ?: 0L

        val raw = info.formats.orEmpty()
        val options = mutableListOf<FormatOption>()

        // Best quality, let yt-dlp choose.
        options += FormatOption(
            key = "best",
            label = "أفضل جودة",
            detail = "فيديو + صوت",
            formatSelector = "bestvideo+bestaudio/best",
            audioOnly = false
        )

        // Combined video+audio in a single file.
        val combined = raw
            .filter { it.vcodec != "none" && it.acodec != "none" }
            .sortedByDescending { (it.height as? Number)?.toInt() ?: 0 }
        for (f in combined) {
            val h = (f.height as? Number)?.toInt() ?: 0
            val id = f.formatId ?: continue
            options += FormatOption(
                key = "c$id",
                label = if (h > 0) "${h}p • ${f.ext ?: ""}" else "فيديو • ${f.ext ?: ""}",
                detail = "فيديو وصوت في ملف واحد" + sizeSuffix(f),
                formatSelector = id,
                audioOnly = false
            )
        }

        // Video-only streams (yt-dlp merges the best audio automatically).
        val videoOnly = raw
            .filter { it.vcodec != "none" && it.acodec == "none" }
            .sortedByDescending { (it.height as? Number)?.toInt() ?: 0 }
        for (f in videoOnly) {
            val h = (f.height as? Number)?.toInt() ?: 0
            val id = f.formatId ?: continue
            // Skip heights already offered as combined formats.
            if (h > 0 && combined.any { (it.height as? Number)?.toInt() == h }) continue
            options += FormatOption(
                key = "v$id",
                label = if (h > 0) "${h}p • ${f.ext ?: ""}" else "فيديو • ${f.ext ?: ""}",
                detail = "فيديو + صوت (دمج تلقائي)" + sizeSuffix(f),
                formatSelector = "$id+bestaudio/best",
                audioOnly = false
            )
        }

        // Audio-only streams.
        val audioOnly = raw
            .filter { it.vcodec == "none" && it.acodec != "none" }
            .sortedByDescending { (it.tbr as? Number)?.toInt() ?: 0 }
        for (f in audioOnly) {
            val id = f.formatId ?: continue
            val bitrate = (f.tbr as? Number)?.toInt() ?: 0
            options += FormatOption(
                key = "a$id",
                label = "صوت فقط • ${f.ext ?: ""}",
                detail = if (bitrate > 0) "$bitrate kbps • ${f.acodec ?: ""}" else (f.acodec ?: "صوت"),
                formatSelector = id,
                audioOnly = true
            )
        }

        // Generic "best audio" entry (used by the audio-only switch).
        options += FormatOption(
            key = "bestaudio",
            label = "أفضل صوت",
            detail = "صوت فقط بأعلى جودة متاحة",
            formatSelector = "bestaudio",
            audioOnly = true
        )

        return VideoMeta(title, uploader, durationSec, options)
    }

    private fun sizeSuffix(f: com.yausername.youtubedl_android.mapper.VideoFormat): String {
        // yt-dlp often reports only the approximate size.
        val bytes = if (f.fileSize > 0) f.fileSize else f.fileSizeApproximate
        return if (bytes > 0) " • " + formatSize(bytes) else ""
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
     */
    fun buildRequest(
        url: String,
        option: FormatOption,
        audioFormat: String,
        clipStartSec: Long?,
        clipEndSec: Long?
    ): YoutubeDLRequest {
        if (!downloadDir.exists()) downloadDir.mkdirs()
        val request = YoutubeDLRequest(url)
        request.addOption("--no-playlist")
        request.addOption("--no-mtime")
        request.addOption("-o", File(downloadDir, "%(title)s.%(ext)s").absolutePath)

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
            // yt-dlp accepts plain seconds: *60-120
            request.addOption("--download-sections", "*$clipStartSec-$clipEndSec")
            request.addOption("--force-keyframes-at-cuts")
        }
        return request
    }
}
