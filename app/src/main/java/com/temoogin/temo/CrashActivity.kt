package com.temoogin.temo

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Runs in its own process (:crash) so it can still appear after the main
 * process has died. Shows the report the crash handler wrote, and lets the
 * user copy it.
 */
class CrashActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = CrashLogger.read(this).ifBlank { getString(R.string.crash_body) }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121212"))
            setPadding(dp(20), dp(32), dp(20), dp(20))
        }

        root.addView(TextView(this).apply {
            text = getString(R.string.crash_title)
            setTextColor(Color.parseColor("#EDEDED"))
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
        })

        root.addView(TextView(this).apply {
            text = getString(R.string.crash_body)
            setTextColor(Color.parseColor("#AAAAAA"))
            textSize = 14f
            setPadding(0, dp(10), 0, dp(14))
        })

        val traceView = TextView(this).apply {
            text = report
            setTextColor(Color.parseColor("#CFD8E3"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        root.addView(ScrollView(this).apply {
            addView(traceView, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        })

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(14), 0, 0)
        }
        buttons.addView(Button(this).apply {
            text = getString(R.string.crash_copy)
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Temo crash", report))
                Toast.makeText(this@CrashActivity, R.string.crash_copied, Toast.LENGTH_SHORT).show()
            }
        })
        buttons.addView(Button(this).apply {
            text = getString(R.string.crash_close)
            setOnClickListener { closeApp() }
        })
        root.addView(buttons)

        setContentView(root)
        // The user is looking at the report now, so the next launch stays quiet.
        CrashLogger.clear(this)
    }

    private fun closeApp() {
        finishAndRemoveTask()
        Process.killProcess(Process.myPid())
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
