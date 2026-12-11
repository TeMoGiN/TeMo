package com.temoogin.temo

import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File

/**
 * Plays a finished download inside the app, audio or video, straight from the
 * phone. No network, no streaming: the file is already on the device.
 *
 * The same screen marks a cut: play to the point, tap "start here", play on,
 * tap "end here", then cut. The trimmed copy is written next to the original
 * and the original is left untouched.
 *
 * The system "open with" route stays available from the top bar for any format
 * the built-in player cannot handle.
 */
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "extra_path"
        const val EXTRA_TITLE = "extra_title"
    }

    private lateinit var videoView: VideoView
    private lateinit var audioArt: View
    private lateinit var controls: View
    private lateinit var seekBar: SeekBar
    private lateinit var cutRangeView: CutRangeView
    private lateinit var tvPosition: TextView
    private lateinit var tvDuration: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvMessage: TextView
    private lateinit var tvCutRange: TextView
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnSetStart: Button
    private lateinit var btnSetEnd: Button
    private lateinit var btnCut: Button

    private var file: File? = null
    private var prepared = false
    private var userSeeking = false
    private var durationMs = 0L
    private var cutStartMs = -1L
    private var cutEndMs = -1L
    private var cutting = false

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updatePosition()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        videoView = findViewById(R.id.videoView)
        audioArt = findViewById(R.id.audioArt)
        controls = findViewById(R.id.controls)
        seekBar = findViewById(R.id.seekBar)
        cutRangeView = findViewById(R.id.cutRange)
        tvPosition = findViewById(R.id.tvPosition)
        tvDuration = findViewById(R.id.tvDuration)
        tvTitle = findViewById(R.id.tvTitle)
        tvMessage = findViewById(R.id.tvMessage)
        tvCutRange = findViewById(R.id.tvCutRange)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnSetStart = findViewById(R.id.btnSetStart)
        btnSetEnd = findViewById(R.id.btnSetEnd)
        btnCut = findViewById(R.id.btnCut)

        findViewById<ImageButton>(R.id.btnClose).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnOpenWith).setOnClickListener { openWithAnotherApp() }
        btnPlayPause.setOnClickListener { togglePlay() }
        btnSetStart.setOnClickListener { setCutStart() }
        btnSetEnd.setOnClickListener { setCutEnd() }
        btnCut.setOnClickListener { cutNow() }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) tvPosition.text = formatDuration(progress.toLong() / 1000)
            }

            override fun onStartTrackingTouch(sb: SeekBar) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(sb: SeekBar) {
                userSeeking = false
                if (prepared) videoView.seekTo(sb.progress)
            }
        })

        val path = intent.getStringExtra(EXTRA_PATH)
        val title = intent.getStringExtra(EXTRA_TITLE)
        tvTitle.text = title ?: path?.substringAfterLast('/').orEmpty()
        tvPosition.text = formatDuration(0)
        tvDuration.text = formatDuration(0)
        updateCutUi()

        val f = path?.let { File(it) }
        file = f
        if (f == null || !f.exists()) {
            showMessage(getString(R.string.player_missing_file))
            return
        }
        if (Mime.isAudio(f)) {
            videoView.visibility = View.VISIBLE
            audioArt.visibility = View.VISIBLE
        } else {
            audioArt.visibility = View.GONE
        }
        startPlayback(f)
    }

    private fun startPlayback(f: File) {
        videoView.setOnPreparedListener { mp ->
            prepared = true
            // Keep the picture undistorted: letterbox it inside the surface.
            try {
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            } catch (t: Throwable) {
                // Older devices may ignore the scaling mode; playback still works.
            }
            val duration = mp.duration.coerceAtLeast(0)
            durationMs = duration.toLong()
            seekBar.max = duration
            tvDuration.text = formatDuration(durationMs / 1000)
            updateCutUi()
            videoView.start()
            setPlayingUi(true)
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
        videoView.setOnCompletionListener {
            setPlayingUi(false)
            videoView.seekTo(0)
            seekBar.progress = 0
            tvPosition.text = formatDuration(0)
        }
        videoView.setOnErrorListener { _, _, _ ->
            showMessage(getString(R.string.player_cannot_play))
            true
        }
        try {
            videoView.setVideoPath(f.absolutePath)
        } catch (t: Throwable) {
            showMessage(getString(R.string.player_cannot_play))
        }
    }

    private fun togglePlay() {
        if (!prepared) return
        if (videoView.isPlaying) {
            videoView.pause()
            setPlayingUi(false)
        } else {
            if (durationMs > 0 && videoView.currentPosition >= durationMs) {
                videoView.seekTo(0)
            }
            videoView.start()
            setPlayingUi(true)
        }
    }

    private fun setPlayingUi(isPlaying: Boolean) {
        btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_player_pause else R.drawable.ic_player_play)
        btnPlayPause.contentDescription =
            getString(if (isPlaying) R.string.player_pause else R.string.player_play)
        if (isPlaying) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updatePosition() {
        if (!prepared) return
        val pos = try {
            videoView.currentPosition
        } catch (t: Throwable) {
            return
        }
        if (!userSeeking) {
            seekBar.progress = pos
            tvPosition.text = formatDuration(pos.toLong() / 1000)
        }
    }

    // ---------- cutting ----------

    private fun setCutStart() {
        if (!prepared || cutting) return
        cutStartMs = videoView.currentPosition.toLong()
        if (cutEndMs <= cutStartMs) cutEndMs = -1
        updateCutUi()
    }

    private fun setCutEnd() {
        if (!prepared || cutting) return
        if (cutStartMs < 0) {
            Toast.makeText(this, R.string.cut_need_start, Toast.LENGTH_SHORT).show()
            return
        }
        val pos = videoView.currentPosition.toLong()
        if (!MediaTrimmer.rangeIsValid(cutStartMs, pos)) {
            Toast.makeText(this, R.string.cut_too_short, Toast.LENGTH_SHORT).show()
            return
        }
        cutEndMs = pos
        updateCutUi()
    }

    private fun updateCutUi() {
        cutRangeView.setRange(durationMs, cutStartMs, cutEndMs)
        tvCutRange.text = when {
            cutStartMs < 0 -> getString(R.string.cut_range_none)
            cutEndMs <= cutStartMs -> getString(
                R.string.cut_start_only,
                formatDuration(cutStartMs / 1000)
            )
            else -> getString(
                R.string.cut_range,
                formatDuration(cutStartMs / 1000),
                formatDuration(cutEndMs / 1000)
            )
        }
        btnSetStart.isEnabled = !cutting
        btnSetEnd.isEnabled = !cutting
        // Always tappable while not cutting: a disabled button with no word of
        // explanation is what made "Cut" look broken. The tap explains itself.
        btnCut.isEnabled = !cutting
        btnCut.text = if (cutting) getString(R.string.cut_working) else getString(R.string.cut_action)
    }

    private fun cutNow() {
        val source = file ?: return
        if (cutting) return
        if (cutStartMs < 0) {
            Toast.makeText(this, R.string.cut_need_start, Toast.LENGTH_SHORT).show()
            return
        }
        if (cutEndMs <= cutStartMs) {
            Toast.makeText(this, R.string.cut_need_end, Toast.LENGTH_SHORT).show()
            return
        }
        if (!MediaTrimmer.rangeIsValid(cutStartMs, cutEndMs)) {
            Toast.makeText(this, R.string.cut_too_short, Toast.LENGTH_SHORT).show()
            return
        }
        if (!source.exists()) {
            showMessage(getString(R.string.player_missing_file))
            return
        }
        val wasPlaying = videoView.isPlaying
        if (wasPlaying) {
            videoView.pause()
            setPlayingUi(false)
        }
        cutting = true
        updateCutUi()
        val start = cutStartMs
        val end = cutEndMs
        val output = nextOutputFile(source)
        Thread {
            val result = MediaTrimmer.cut(source, output, start, end)
            runOnUiThread {
                cutting = false
                if (result != null && result.exists() && result.length() > 0) {
                    HistoryStore.add(
                        this,
                        HistoryItem(
                            title = result.name,
                            path = result.absolutePath,
                            sizeBytes = result.length(),
                            dateMs = System.currentTimeMillis()
                        )
                    )
                    Toast.makeText(
                        this,
                        getString(R.string.cut_done, result.name),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(this, R.string.cut_failed, Toast.LENGTH_LONG).show()
                }
                updateCutUi()
            }
        }.start()
    }

    /** Never overwrite an earlier cut: name.mp4 -> name-cut.mp4, name-cut-2.mp4, ... */
    /**
     * Where the cut copy goes. Next to the original for a finished download;
     * for a preview section, which lives in the cache and gets trimmed, into the
     * real Downloads folder so the cut survives.
     */
    private fun nextOutputFile(source: File): File {
        val cacheRoot = cacheDir.absolutePath + File.separator
        val dir = if (source.absolutePath.startsWith(cacheRoot)) {
            Downloader.downloadDir.also { if (!it.exists()) it.mkdirs() }
        } else {
            source.parentFile ?: Downloader.downloadDir
        }
        val base = source.nameWithoutExtension
        val ext = source.extension
        val suffix = if (ext.isNotBlank()) ".$ext" else ""
        var candidate = File(dir, "$base-cut$suffix")
        var n = 2
        while (candidate.exists()) {
            candidate = File(dir, "$base-cut-$n$suffix")
            n++
        }
        return candidate
    }

    private fun showMessage(text: String) {
        handler.removeCallbacks(ticker)
        prepared = false
        cutting = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        videoView.visibility = View.GONE
        audioArt.visibility = View.GONE
        controls.visibility = View.GONE
        tvMessage.text = text
        tvMessage.visibility = View.VISIBLE
    }

    private fun openWithAnotherApp() {
        val f = file
        if (f == null || !f.exists()) {
            Toast.makeText(this, R.string.err_file_gone, Toast.LENGTH_SHORT).show()
            showMessage(getString(R.string.player_missing_file))
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.provider", f)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, Mime.of(f))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.err_no_app_to_open, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(ticker)
        if (prepared && videoView.isPlaying) {
            videoView.pause()
            setPlayingUi(false)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        try {
            videoView.stopPlayback()
        } catch (t: Throwable) {
            // Nothing to release.
        }
        super.onDestroy()
    }
}
