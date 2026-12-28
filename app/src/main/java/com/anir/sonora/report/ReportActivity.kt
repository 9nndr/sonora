package dev.sonora.player.report

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Plain Android views in a separate process, so the report still opens when the crash
 * is in the app's own startup or UI code.
 */
class ReportActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ErrorReporter.markSeen(this)

        val padding = (12 * resources.displayMetrics.density).toInt()
        val body = TextView(this).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            textDirection = View.TEXT_DIRECTION_LTR
            setTextIsSelectable(true)
            setPadding(padding, padding, padding, padding)
            text = ErrorReporter.fullReport(this@ReportActivity)
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun button(label: String, onClick: () -> Unit) {
            buttons.addView(
                Button(this).apply {
                    text = label
                    setOnClickListener { onClick() }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        button("Share") {
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "تقرير أخطاء سونورا")
                .putExtra(Intent.EXTRA_TEXT, body.text.toString())
            startActivity(Intent.createChooser(send, "شارك التقرير"))
        }
        button("Copy") {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("تقرير أخطاء سونورا", body.text))
            Toast.makeText(this, "التقرير اتنسخ", Toast.LENGTH_SHORT).show()
        }
        button("Delete") {
            AlertDialog.Builder(this)
                .setMessage("Delete the saved crash and error history?")
                .setPositiveButton("Delete") { _, _ ->
                    ErrorReporter.clear(this)
                    body.text = ErrorReporter.fullReport(this)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        button("Close") { finish() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(buttons)
            addView(ScrollView(this@ReportActivity).apply { addView(body) })
        }
        setContentView(root)
    }
}
