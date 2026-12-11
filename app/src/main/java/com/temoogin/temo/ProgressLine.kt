package com.temoogin.temo

/**
 * What one line of the engine's own download output says.
 *
 * yt-dlp writes its progress as "[download]  42.3% of  12.34MiB at  1.20MiB/s
 * ETA 00:07", and when the source gives no total size the same line comes out
 * as "[download]  1.23MiB at 1.20MiB/s (00:07)". The second shape has no
 * percentage, which is why a percentage-only reader sits at zero forever on
 * those sources. This parses both, and says so with [percent] = -1 when there
 * is genuinely no total to divide by.
 */
object ProgressLine {

    private val percentRe = Regex("(\\d{1,3}(?:\\.\\d)?)%")
    private val totalRe = Regex("of\\s+~?\\s*([\\d.]+\\s*[KMGT]?i?B)", RegexOption.IGNORE_CASE)
    private val speedRe = Regex("at\\s+~?\\s*([\\d.]+\\s*[KMGT]?i?B/s)", RegexOption.IGNORE_CASE)
    private val etaRe = Regex("ETA\\s+(\\d+):(\\d+)")
    private val bareEtaRe = Regex("\\((\\d+):(\\d+)\\)")
    private val doneRe = Regex("^\\[download\\]\\s+([\\d.]+\\s*[KMGT]?i?B)\\s+at", RegexOption.IGNORE_CASE)

    /** ffmpeg's own line, which is what yt-dlp's downloader prints for some sites. */
    private val ffTimeRe = Regex("time=(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)")
    private val ffSpeedRe = Regex("speed=\\s*([\\d.]+x)")

    /**
     * @param percent 0-100, or -1 when the line carries no total size.
     * @param done how much has arrived, as the engine wrote it, or "".
     * @param total the full size, or "" when the source did not report one.
     * @param speed the transfer rate, or "".
     */
    data class Info(
        val percent: Int,
        val done: String,
        val total: String,
        val speed: String,
        val etaSec: Long,
        /** Seconds of media processed, when the line came from ffmpeg. */
        val elapsedSec: Double = 0.0
    )

    fun parse(line: String?): Info? {
        val raw = line?.trim() ?: return null
        if (raw.isEmpty()) return null
        // ffmpeg's own progress, printed when yt-dlp hands the transfer to it.
        if (!raw.contains("[download]") && raw.contains("frame=") && raw.contains("time=")) {
            val t = ffTimeRe.find(raw) ?: return null
            val h = t.groupValues[1].toLongOrNull() ?: 0L
            val m = t.groupValues[2].toLongOrNull() ?: 0L
            val sec = t.groupValues[3].toDoubleOrNull() ?: 0.0
            val speed = ffSpeedRe.find(raw)?.groupValues?.get(1)?.trim() ?: ""
            val elapsed = h * 3600.0 + m * 60.0 + sec
            if (elapsed <= 0.0) return null
            return Info(
                percent = -1,
                done = "",
                total = "",
                speed = speed,
                etaSec = -1L,
                elapsedSec = elapsed
            )
        }
        if (!raw.contains("[download]")) return null
        // Skip the destination and "already downloaded" lines.
        if (raw.contains("Destination:", ignoreCase = true)) return null

        val total = totalRe.find(raw)?.groupValues?.get(1)?.trim() ?: ""
        val speed = speedRe.find(raw)?.groupValues?.get(1)?.trim() ?: ""
        val percent = percentRe.find(raw)?.groupValues?.get(1)
            ?.toDoubleOrNull()
            ?.toInt()
            ?.coerceIn(0, 100)
            ?: -1
        val done = doneRe.find(raw)?.groupValues?.get(1)?.trim() ?: ""

        val eta = (etaRe.find(raw) ?: bareEtaRe.find(raw))?.let { m ->
            val minutes = m.groupValues[1].toLongOrNull() ?: 0L
            val seconds = m.groupValues[2].toLongOrNull() ?: 0L
            minutes * 60L + seconds
        } ?: -1L

        if (percent < 0 && done.isEmpty() && total.isEmpty()) return null
        return Info(percent, done, total, speed, eta)
    }
}
