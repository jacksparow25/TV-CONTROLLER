package com.tvcontrol

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/** The TV's crash log, read over ADB and shown on the phone. */
object CrashLog {

    private class Crash(val app: String, val error: String, val text: String)

    // one entry for each FATAL EXCEPTION, newest first
    private fun parse(log: String): List<Crash> {
        val blocks = ArrayList<ArrayList<String>>()
        for (line in log.lines()) {
            if (line.contains("FATAL EXCEPTION")) blocks.add(ArrayList())
            if (line.isNotBlank() && !line.startsWith("-----")) blocks.lastOrNull()?.add(line)
        }
        return blocks.map { b ->
            val at = b.indexOfFirst { it.contains("Process: ") }
            val app = if (at < 0) "unknown" else b[at].substringAfter("Process: ").substringBefore(",").trim()
            val error = b.getOrNull(at + 1)?.substringAfter("): ") ?: "Crash"
            Crash(app, error.trim(), b.joinToString("\n"))
        }.reversed()
    }

    fun show(a: Activity, adb: Adb) {
        if (!adb.isConnected) {
            Toast.makeText(a, "Connect to the TV first", Toast.LENGTH_LONG).show()
            return
        }
        val d = Dialog(a, android.R.style.Theme_DeviceDefault_NoActionBar)
        val page = LinearLayout(a)
        page.orientation = LinearLayout.VERTICAL
        page.fitsSystemWindows = true
        page.setBackgroundColor(Ui.BG)
        val pad = Ui.dp(a, 16)
        page.setPadding(pad, pad, pad, pad)
        page.addView(Ui.label(a, "TV crash log", 22f, Ui.TEXT, true))
        val summary = Ui.label(a, "", 14f, Ui.SUB)
        page.addView(summary, Ui.lp(a, 4))

        val body = Ui.label(a, "", 12f, Ui.TEXT)
        body.typeface = Typeface.MONOSPACE
        body.setTextIsSelectable(true)
        val card = Ui.card(a)
        card.addView(body)
        val scroll = ScrollView(a)
        scroll.addView(card)

        var all: List<Crash> = emptyList()
        var filter = 0
        var report = ""

        fun render() {
            val list = all.filter {
                filter == 0 || it.app == (if (filter == 1) "com.tvcontrol" else "com.tvcursor")
            }
            report = list.joinToString("\n\n") { it.app + "\n" + it.error + "\n\n" + it.text }
            summary.text = if (list.isEmpty()) "No crashes found" else
                "" + list.size + " found. Latest: " + list[0].app + "\n" + list[0].error
            body.text = if (list.isEmpty()) "Open the app that fails on the TV, then press Refresh." else report
            scroll.scrollTo(0, 0)
        }

        fun load(clear: Boolean) {
            summary.text = "Reading from the TV..."
            Thread {
                try {
                    if (clear) adb.shell("logcat -b crash -c")
                    val log = adb.shell("logcat -d -b crash -v time -t 600 2>&1", 20000)
                    a.runOnUiThread {
                        all = parse(log)
                        render()
                    }
                } catch (e: Exception) {
                    a.runOnUiThread { summary.text = "Could not read: " + (e.message ?: "connection lost") }
                }
            }.start()
        }

        val chips = Ui.Chips(a, listOf("All apps", "TV Controller", "TV Cursor"), 0, 13f) {
            filter = it
            render()
        }
        page.addView(chips.row, Ui.lp(a, 12))
        page.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).also { it.topMargin = Ui.dp(a, 12) })

        fun row(vararg items: android.view.View) {
            val r = LinearLayout(a)
            for ((i, v) in items.withIndex()) {
                val p = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                if (i > 0) p.leftMargin = Ui.dp(a, 8)
                r.addView(v, p)
            }
            page.addView(r, Ui.lp(a, 8))
        }
        row(
            Ui.button(a, "Share", true) {
                if (report.isNotEmpty()) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "TV crash log")
                        .putExtra(Intent.EXTRA_TEXT, report.take(60000))
                    a.startActivity(Intent.createChooser(send, "Share crash log"))
                }
            },
            Ui.button(a, "Copy", false) {
                if (report.isNotEmpty()) {
                    (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("crash log", report.take(60000)))
                    Toast.makeText(a, "Copied", Toast.LENGTH_SHORT).show()
                }
            }
        )
        row(
            Ui.button(a, "Refresh", false) { load(false) },
            Ui.button(a, "Clear", false) { load(true) },
            Ui.button(a, "Close", false) { d.dismiss() }
        )
        d.setContentView(page)
        d.show()
        load(false)
    }
}
