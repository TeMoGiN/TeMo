package com.temoogin.temo

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Cuts a local file without re-encoding: the system extractor reads the samples
 * and the system muxer writes them back out between the two marks.
 *
 * Audio is cut on a frame (about 20 ms). Video starts on the nearest keyframe at
 * or before the start mark, so a video cut can land a moment earlier than the
 * mark. Nothing is decoded, so a cut takes seconds and needs no network.
 */
object MediaTrimmer {

    private const val DEFAULT_BUFFER = 1 shl 21 // 2 MB
    private const val MIN_RANGE_MS = 300L

    /** True when the range is worth cutting at all. */
    fun rangeIsValid(startMs: Long, endMs: Long): Boolean =
        startMs >= 0 && endMs > startMs && endMs - startMs >= MIN_RANGE_MS

    /**
     * Writes the part of [input] between [startMs] and [endMs] into [output].
     * Returns the output file on success, null when the file cannot be handled.
     */
    fun cut(input: File, output: File, startMs: Long, endMs: Long): File? {
        if (!input.exists() || !rangeIsValid(startMs, endMs)) return null
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(input.absolutePath)
            var isWebm = false
            var rotation = 0
            var maxInput = DEFAULT_BUFFER
            val selected = ArrayList<Int>()
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val wanted = mime.startsWith("video/") || mime.startsWith("audio/")
                if (!wanted) continue
                if (mime == "video/webm" || mime == "audio/opus" || mime == "audio/vorbis") isWebm = true
                if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                    rotation = format.getInteger(MediaFormat.KEY_ROTATION)
                }
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxInput = maxOf(maxInput, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                selected.add(i)
            }
            if (selected.isEmpty()) return null

            val outputFormat = if (isWebm) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            if (output.exists() && !output.delete()) return null
            val m = MediaMuxer(output.absolutePath, outputFormat)
            muxer = m
            if (rotation != 0) {
                try {
                    m.setOrientationHint(rotation)
                } catch (t: Throwable) {
                    // WebM output ignores the hint; the picture is still fine.
                }
            }
            val trackMap = HashMap<Int, Int>()
            for (index in selected) {
                trackMap[index] = m.addTrack(extractor.getTrackFormat(index))
                extractor.selectTrack(index)
            }
            m.start()

            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            val buffer = ByteBuffer.allocateDirect(maxInput)
            val info = MediaCodec.BufferInfo()
            var baseUs = -1L
            var written = 0

            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            while (true) {
                val index = extractor.sampleTrackIndex
                if (index < 0) break
                val timeUs = extractor.sampleTime
                if (timeUs < 0 || timeUs >= endUs) break
                val muxIndex = trackMap[index]
                if (muxIndex != null) {
                    if (baseUs < 0) baseUs = timeUs
                    val size = extractor.readSampleData(buffer, 0)
                    if (size > 0) {
                        info.set(0, size, timeUs - baseUs, extractor.sampleFlags)
                        m.writeSampleData(muxIndex, buffer, info)
                        written++
                    }
                }
                if (!extractor.advance()) break
            }

            try {
                m.stop()
            } catch (t: Throwable) {
                // stop() throws when nothing was written; the check below reports it.
            }
            return if (written > 0) output else null
        } catch (t: Throwable) {
            if (output.exists()) output.delete()
            return null
        } finally {
            try {
                muxer?.release()
            } catch (t: Throwable) {
                // Nothing to release.
            }
            try {
                extractor.release()
            } catch (t: Throwable) {
                // Nothing to release.
            }
        }
    }
}
