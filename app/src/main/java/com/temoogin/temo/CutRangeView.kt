package com.temoogin.temo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Thin bar under the player seek bar: the whole file, with the chosen cut range
 * filled in, so the marks can be seen and not only read.
 */
class CutRangeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.temo_outline)
    }
    private val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.temo_accent)
    }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.temo_on_primary)
    }

    private var durationMs = 0L
    private var startMs = -1L
    private var endMs = -1L

    fun setRange(durationMs: Long, startMs: Long, endMs: Long) {
        this.durationMs = durationMs
        this.startMs = startMs
        this.endMs = endMs
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f
        canvas.drawRoundRect(0f, 0f, w, h, r, r, trackPaint)
        if (durationMs <= 0 || startMs < 0) return
        val from = (w * (startMs.toFloat() / durationMs)).coerceIn(0f, w)
        val to = if (endMs > startMs) (w * (endMs.toFloat() / durationMs)).coerceIn(0f, w) else from
        if (to > from) canvas.drawRoundRect(from, 0f, to, h, r, r, rangePaint)
        canvas.drawRect(from - 1.5f, 0f, from + 1.5f, h, markPaint)
        if (to > from) canvas.drawRect(to - 1.5f, 0f, to + 1.5f, h, markPaint)
    }
}
