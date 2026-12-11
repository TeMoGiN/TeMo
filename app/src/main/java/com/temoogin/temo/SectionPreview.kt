package com.temoogin.temo

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.Locale

/**
 * A short piece of the video around a mark, ready to watch in the player screen
 * the app already has.
 *
 * One section fetch, video and audio in the same file, the smallest stream that
 * carries both. Ten seconds is long enough to see what happens at the mark and
 * short enough to stay a couple of megabytes.
 */
object SectionPreview {

    private const val PROCESS_ID = "temo-section"

    /** Smallest stream that has a picture and sound together. */
    private const val SELECTOR = "worst[acodec!=none]/best"

    /**
     * The longest section worth fetching. Two minutes covers a song, a scene or
     * a short clip at the smallest stream that carries picture and sound; a
     * longer range is a part-download, not a preview.
     */
    const val MAX_LENGTH_SEC = 120.0

    /** Padding on both sides, so a mark at the very edge is never clipped. */
    const val PAD_SEC = 2.0

    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0
    private var preparingKey: String? = null

    private fun key(url: String, fromSec: Double, toSec: Double): String =
        Integer.toHexString(url.hashCode()) + "-s" + (fromSec * 10).toInt() + "-" + (toSec * 10).toInt()

    private fun dir(context: Context): File {
        val d = File(context.cacheDir, "sections")
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** The section already on disk for this link and range, or null. */
    fun ready(context: Context, url: String, fromSec: Double, toSec: Double): File? {
        val stem = key(url, fromSec, toSec)
        return dir(context).listFiles()?.firstOrNull {
            it.name.substringBeforeLast('.') == stem && it.length() > 0L
        }
    }

    /**
     * Fetches the ten seconds starting at [markSec] and hands back the file, or
     * calls [onError] with a short reason. Only the newest request reports back.
     */
    fun prepare(
        context: Context,
        url: String,
        fromSec: Double,
        toSec: Double,
        onLoading: () -> Unit,
        onReady: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        val cached = ready(context, url, fromSec, toSec)
        if (cached != null) {
            onReady(cached)
            return
        }
        val thisKey = key(url, fromSec, toSec)
        if (preparingKey == thisKey) return
        preparingKey = thisKey
        generation += 1
        val myGeneration = generation
        onLoading()
        val appContext = context.applicationContext
        Thread {
            try {
                val folder = dir(appContext)
                // Two sections at most: they are only a preview.
                folder.listFiles()?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach {
                    it.delete()
                }
                val stem = thisKey
                val from = fromSec.coerceAtLeast(0.0)
                val to = toSec.coerceAtLeast(from + 1.0)
                val request = YoutubeDLRequest(url)
                request.addOption("--no-playlist")
                request.addOption("--no-part")
                request.addOption("-f", SELECTOR)
                request.addOption(
                    "--download-sections",
                    "*%.1f-%.1f".format(Locale.US, from, to)
                )
                request.addOption("--force-keyframes-at-cuts")
                request.addOption("--remux-video", "mp4")
                request.addOption("-o", File(folder, "$stem.%(ext)s").absolutePath)
                YoutubeDL.getInstance().execute(request, PROCESS_ID)
                val produced = folder.listFiles()?.firstOrNull {
                    it.name.substringBeforeLast('.') == stem && it.length() > 0L
                }
                handler.post {
                    if (myGeneration != generation) return@post
                    preparingKey = null
                    if (produced != null) onReady(produced) else onError("empty")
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

    /** Drops the work in flight; its result is not delivered. */
    fun cancel() {
        preparingKey = null
        generation += 1
        try {
            YoutubeDL.getInstance().destroyProcessById(PROCESS_ID)
        } catch (t: Throwable) {
            // Nothing was running.
        }
    }
}
