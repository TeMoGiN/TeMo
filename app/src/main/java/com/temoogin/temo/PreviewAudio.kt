package com.temoogin.temo

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

/**
 * Sound for the clip card, before anything is downloaded.
 *
 * Two routes, chosen by what the source actually offers:
 *
 * 1. The source has an audio-only stream: fetch that track once, keep it in the
 *    cache, and every later tap is instant and offline.
 * 2. The source has only a combined video+audio file (some sites report nothing
 *    else): fetch a short window around the mark instead, so a 40 minute video
 *    does not have to come down to hear three seconds of it.
 *
 * A source with no audio at all is the only case that ends in the error message.
 */
object PreviewAudio {

    private const val PROCESS_ID = "temo-preview"

    /** Audio-only first, then anything that carries audio. */
    private const val WHOLE_FORMAT = "ba[ext=m4a]/ba[ext=mp4]/ba/best[acodec!=none]/best"

    /** For a window: the best stream that actually has sound in it. */
    private const val WINDOW_FORMAT = "best[acodec!=none]/best"

    /** A file to play, and where its first second sits in the source. */
    data class Clip(val file: File, val startSec: Double)

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var stopAtMs = -1L
    private var preparingKey: String? = null

    /** Bumped whenever a fetch is cancelled, so a late result is dropped. */
    private var generation = 0

    private val stopTicker = object : Runnable {
        override fun run() {
            val mp = player ?: return
            val pos = try {
                mp.currentPosition.toLong()
            } catch (t: Throwable) {
                -1L
            }
            if (pos < 0 || (stopAtMs > 0 && pos >= stopAtMs)) {
                stop()
                return
            }
            handler.postDelayed(this, 60)
        }
    }

    private fun key(url: String): String = Integer.toHexString(url.hashCode())

    private fun windowKey(url: String, fromSec: Double, toSec: Double): String =
        key(url) + "-w" + (fromSec * 10).toInt() + "-" + (toSec * 10).toInt()

    private fun dir(context: Context): File {
        val d = File(context.cacheDir, "preview")
        if (!d.exists()) d.mkdirs()
        return d
    }

    /**
     * A cached preview whose file name, minus the extension, is exactly [stem].
     * Exact rather than a prefix match: a window file is named after the whole
     * track's key plus its bounds, so a prefix match would hand back a three
     * second window as if it were the full track.
     */
    private fun fileWithStem(context: Context, stem: String): File? =
        dir(context).listFiles()?.firstOrNull {
            it.name.substringBeforeLast('.') == stem && it.length() > 0L
        }

    /** The cached whole audio track for this link, or null. */
    fun readyWhole(context: Context, url: String): Clip? =
        fileWithStem(context, key(url))?.let { Clip(it, 0.0) }

    /** The cached window for this link and these bounds, or null. */
    fun readyWindow(context: Context, url: String, fromSec: Double, toSec: Double): Clip? =
        fileWithStem(context, windowKey(url, fromSec, toSec))?.let { Clip(it, fromSec) }

    fun isPreparing(key: String): Boolean = preparingKey == key

    fun prepareWhole(
        context: Context,
        url: String,
        onProgress: (Int) -> Unit,
        onReady: (Clip) -> Unit,
        onError: (String) -> Unit
    ) {
        val cached = readyWhole(context, url)
        if (cached != null) {
            onReady(cached)
            return
        }
        fetch(
            context = context,
            cachePrefix = key(url),
            url = url,
            formatSelector = WHOLE_FORMAT,
            section = null,
            startSec = 0.0,
            onProgress = onProgress,
            onReady = onReady,
            onError = onError
        )
    }

    fun prepareWindow(
        context: Context,
        url: String,
        fromSec: Double,
        toSec: Double,
        onProgress: (Int) -> Unit,
        onReady: (Clip) -> Unit,
        onError: (String) -> Unit
    ) {
        val cached = readyWindow(context, url, fromSec, toSec)
        if (cached != null) {
            onReady(cached)
            return
        }
        fetch(
            context = context,
            cachePrefix = windowKey(url, fromSec, toSec),
            url = url,
            formatSelector = WINDOW_FORMAT,
            section = "*%.1f-%.1f".format(java.util.Locale.US, fromSec, toSec),
            startSec = fromSec,
            onProgress = onProgress,
            onReady = onReady,
            onError = onError
        )
    }

    private fun fetch(
        context: Context,
        cachePrefix: String,
        url: String,
        formatSelector: String,
        section: String?,
        startSec: Double,
        onProgress: (Int) -> Unit,
        onReady: (Clip) -> Unit,
        onError: (String) -> Unit
    ) {
        if (preparingKey == cachePrefix) return
        preparingKey = cachePrefix
        generation += 1
        val myGeneration = generation
        val appContext = context.applicationContext
        Thread {
            try {
                val folder = dir(appContext)
                // Keep a small, bounded cache: the newest few previews only.
                val old = folder.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
                old.drop(2).forEach { it.delete() }
                val target = File(folder, "$cachePrefix.%(ext)s")
                val request = YoutubeDLRequest(url)
                request.addOption("--no-playlist")
                request.addOption("--no-part")
                request.addOption("-f", formatSelector)
                if (section != null) request.addOption("--download-sections", section)
                request.addOption("-o", target.absolutePath)
                YoutubeDL.getInstance().execute(
                    request,
                    processId = PROCESS_ID,
                    callback = { progress, _, _ ->
                        val pct = progress.toInt().coerceIn(0, 100)
                        handler.post { onProgress(pct) }
                    }
                )
                val file = fileWithStem(appContext, cachePrefix)
                handler.post {
                    if (myGeneration != generation) return@post
                    preparingKey = null
                    if (file != null) onReady(Clip(file, startSec)) else onError("empty")
                }
            } catch (t: Throwable) {
                handler.post {
                    if (myGeneration != generation) return@post
                    preparingKey = null
                    onError(t.message ?: t.toString())
                }
            }
        }.start()
    }

    fun cancelPrepare() {
        preparingKey = null
        generation += 1
        try {
            YoutubeDL.getInstance().destroyProcessById(PROCESS_ID)
        } catch (t: Throwable) {
            // Nothing was running.
        }
    }

    /**
     * Plays [clip] starting [offsetSec] into the file for [durationSec].
     * The offset is what makes a window file play the right part of the source.
     */
    fun play(clip: Clip, offsetSec: Double, durationSec: Double, onFinished: () -> Unit) {
        stop()
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setDataSource(clip.file.absolutePath)
        } catch (t: Throwable) {
            player = null
            onFinished()
            return
        }
        mp.setOnPreparedListener { prepared ->
            try {
                prepared.seekTo((offsetSec * 1000).toInt().coerceAtLeast(0))
                prepared.start()
            } catch (t: Throwable) {
                stop()
                onFinished()
                return@setOnPreparedListener
            }
            stopAtMs = ((offsetSec + durationSec) * 1000).toLong()
            handler.removeCallbacks(stopTicker)
            handler.post(stopTicker)
        }
        mp.setOnCompletionListener {
            stop()
            onFinished()
        }
        mp.setOnErrorListener { _, _, _ ->
            stop()
            onFinished()
            true
        }
        try {
            mp.prepareAsync()
        } catch (t: Throwable) {
            stop()
            onFinished()
        }
    }

    fun isPlaying(): Boolean = player?.let {
        try {
            it.isPlaying
        } catch (t: Throwable) {
            false
        }
    } ?: false

    fun stop() {
        handler.removeCallbacks(stopTicker)
        stopAtMs = -1L
        val mp = player
        player = null
        if (mp != null) {
            try {
                mp.stop()
            } catch (t: Throwable) {
                // Already stopped.
            }
            try {
                mp.release()
            } catch (t: Throwable) {
                // Already released.
            }
        }
    }
}
