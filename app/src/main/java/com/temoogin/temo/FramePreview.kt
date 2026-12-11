package com.temoogin.temo

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The picture at a chosen mark, before anything is downloaded.
 *
 * A still is what answers "where does this start", and it is cheap: one short
 * section at the smallest quality that still has a picture, cut with the
 * keyframe forced to the window's own start so the frame we ask for is the
 * frame at the mark and not the one a few seconds before it. The frame is
 * pulled out with MediaMetadataRetriever, shrunk to a thumbnail and kept, so
 * going back to a mark he already looked at costs nothing at all.
 *
 * Playing from the mark would need video plus audio, megabytes per mark, and a
 * player inside the card; the still costs tens to hundreds of kilobytes.
 */
object FramePreview {

    private const val PROCESS_ID = "temo-frame"

    /** The smallest stream that carries a picture. */
    private const val SELECTOR = "worst[acodec!=none]/worst"

    /** How far before the mark the window starts, so there is a frame to land on. */
    private const val BEFORE_SEC = 0.8

    /** How far past the mark it runs. */
    private const val AFTER_SEC = 1.2

    /** Thumbnail width; the card shows it at 96dp. */
    private const val THUMB_WIDTH = 480

    /** Frames kept on disk before the oldest are dropped. */
    private const val MAX_CACHED = 24

    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0
    private var preparingKey: String? = null

    /** Identifies one frame: the link plus the mark in tenths. */
    private fun key(url: String, markSec: Double): String =
        Integer.toHexString(url.hashCode()) + "-" + (markSec * 10).roundToInt()

    private fun dir(context: Context): File {
        val d = File(context.cacheDir, "frames")
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** The frame already on disk for this link and mark, or null. */
    fun ready(context: Context, url: String, markSec: Double): File? {
        val f = File(dir(context), "${key(url, markSec)}.jpg")
        return if (f.exists() && f.length() > 0L) f else null
    }

    /**
     * Asks for the frame at [markSec]. [onLoading] runs on the main thread right
     * away, then exactly one of [onFrame] or [onError]. A request that is
     * replaced by a newer one never calls back.
     */
    fun request(
        context: Context,
        url: String,
        markSec: Double,
        onLoading: () -> Unit,
        onFrame: (Bitmap) -> Unit,
        onError: () -> Unit
    ) {
        val cached = ready(context, url, markSec)
        if (cached != null) {
            val bmp = decode(cached)
            if (bmp != null) {
                onFrame(bmp)
                return
            }
            cached.delete()
        }
        val thisKey = key(url, markSec)
        if (preparingKey == thisKey) return
        preparingKey = thisKey
        generation += 1
        val myGeneration = generation
        onLoading()
        val appContext = context.applicationContext
        Thread {
            val folder = dir(appContext)
            val stem = "tmp-$thisKey"
            var produced: File? = null
            try {
                trim(folder)
                val from = (markSec - BEFORE_SEC).coerceAtLeast(0.0)
                val to = markSec + AFTER_SEC
                val request = YoutubeDLRequest(url)
                request.addOption("--no-playlist")
                request.addOption("--no-part")
                request.addOption("-f", SELECTOR)
                request.addOption(
                    "--download-sections",
                    "*%.1f-%.1f".format(Locale.US, from, to)
                )
                // Without this the section starts at the previous keyframe and
                // the frame at the mark would be seconds off.
                request.addOption("--force-keyframes-at-cuts")
                request.addOption("-o", File(folder, "$stem.%(ext)s").absolutePath)
                YoutubeDL.getInstance().execute(request, PROCESS_ID)
                produced = folder.listFiles()?.firstOrNull {
                    it.name.startsWith("$stem.") && it.length() > 0L
                }
                val offsetUs = ((markSec - from) * 1_000_000.0).toLong()
                val bmp = produced?.let { grab(it, offsetUs) }
                if (bmp != null) {
                    val small = shrink(bmp)
                    val out = File(folder, "$thisKey.jpg")
                    FileOutputStream(out).use { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                    produced?.delete()
                    handler.post {
                        if (myGeneration != generation) return@post
                        preparingKey = null
                        onFrame(small)
                    }
                } else {
                    produced?.delete()
                    handler.post {
                        if (myGeneration != generation) return@post
                        preparingKey = null
                        onError()
                    }
                }
            } catch (t: Throwable) {
                try {
                    produced?.delete()
                } catch (e: Throwable) {
                    // Nothing to clean up.
                }
                handler.post {
                    if (myGeneration != generation) return@post
                    preparingKey = null
                    onError()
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

    private fun grab(file: File, offsetUs: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.getFrameAtTime(
                offsetUs.coerceAtLeast(0L),
                MediaMetadataRetriever.OPTION_CLOSEST
            )
        } catch (t: Throwable) {
            null
        } finally {
            try {
                retriever.release()
            } catch (t: Throwable) {
                // Already gone.
            }
        }
    }

    private fun decode(file: File): Bitmap? = try {
        android.graphics.BitmapFactory.decodeFile(file.absolutePath)
    } catch (t: Throwable) {
        null
    }

    private fun shrink(bmp: Bitmap): Bitmap {
        if (bmp.width <= THUMB_WIDTH) return bmp
        val h = (bmp.height.toFloat() * THUMB_WIDTH / bmp.width).roundToInt().coerceAtLeast(1)
        return try {
            Bitmap.createScaledBitmap(bmp, THUMB_WIDTH, h, true)
        } catch (t: Throwable) {
            bmp
        }
    }

    /** Keeps the newest frames and drops the rest. */
    private fun trim(folder: File) {
        val files = folder.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_CACHED).forEach {
            try {
                it.delete()
            } catch (t: Throwable) {
                // Left for next time.
            }
        }
    }
}
