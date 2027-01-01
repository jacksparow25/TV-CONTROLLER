package com.tvcontrol

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.TextView
import java.io.IOException

/** Receives files shared from MiXplorer or any app and sends them to the TV folder chosen in Tools. */
class ShareActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: TextView

    private fun displayName(uri: Uri): String {
        var n = "file"
        try {
            val cur = contentResolver.query(uri, null, null, null, null)
            if (cur != null) {
                cur.use {
                    val ix = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ix >= 0 && it.moveToFirst()) n = it.getString(ix) ?: "file"
                }
            }
        } catch (e: Exception) {
        }
        if (n == "file") n = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        return n.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = ArrayList<Uri>()
        val i = intent
        if (i.action == Intent.ACTION_SEND_MULTIPLE) {
            val l = i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            if (l != null) uris.addAll(l)
        } else {
            val u = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (u != null) uris.add(u)
        }
        val cd = i.clipData
        if (uris.isEmpty() && cd != null) {
            for (k in 0 until cd.itemCount) {
                val u = cd.getItemAt(k).uri
                if (u != null) uris.add(u)
            }
        }

        val dest = Prefs.shareDest(this).trim().trimEnd('/').ifEmpty { "/sdcard/Download" }
        val install = Prefs.shareInstall(this)

        Ui.applyTheme(this)
        val card = Ui.card(this)
        card.addView(Ui.label(this, "Send to TV", 20f, Ui.TEXT, true))
        card.addView(Ui.label(this, "To: $dest", 13f, Ui.SUB))
        status = Ui.label(this, "Starting...", 14f, Ui.TEXT)
        card.addView(status, Ui.lp(this, 10))
        card.addView(Ui.button(this, "Close", true) { finish() }, Ui.lp(this, 12))
        setContentView(card)

        if (uris.isEmpty()) {
            status.text = "Nothing to send. Share a file to this app."
            return
        }

        val adb = Hub.adb(this)
        val qd = "'" + dest.replace("'", "'\\''") + "'"
        Hub.bg.execute {
            val sb = StringBuilder()
            var failed = false
            try {
                adb.shell("mkdir -p $qd", 15000)
                for ((n, u) in uris.withIndex()) {
                    val name = displayName(u)
                    val label = "(" + (n + 1) + "/" + uris.size + ") " + name
                    val apk = install && name.endsWith(".apk", true)
                    val remote = if (apk) "/data/local/tmp/tvcontrol-share.apk" else "$dest/$name"
                    val ins = contentResolver.openInputStream(u) ?: throw IOException("Cannot read $name")
                    ins.use { s ->
                        adb.push(s, remote) { b -> ui.post { status.text = label + ": " + Updater.mb(b) } }
                    }
                    if (apk) {
                        val r = adb.shell("pm install -r -d $remote; rm -f $remote", 300000).trim()
                        if (!r.contains("Success")) failed = true
                        sb.append(name).append(": ").append(r).append("\n")
                    } else {
                        sb.append(name).append(" sent\n")
                    }
                }
            } catch (e: Exception) {
                failed = true
                sb.append("ERROR: ").append(e.message ?: e.javaClass.simpleName)
            }
            val res = sb.toString().trim()
            val bad = failed
            ui.post {
                status.text = (if (bad) "Problem:\n" else "Done:\n") + res
                if (!bad) ui.postDelayed({ finish() }, 2500)
            }
        }
    }
}
