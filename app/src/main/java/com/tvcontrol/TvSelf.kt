package com.tvcontrol

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.widget.LinearLayout
import android.widget.TextView

/** "Android TV" choice on the front page: turns on TV Cursor on the TV this app runs on. */
object TvSelf {

    private const val PKG = "com.tvcursor"
    private const val SERVICE = "com.tvcursor/com.tvcursor.CursorService"

    @Volatile
    private var busy = false

    /** Adds the device choice. Returns true when Android TV is chosen and the page is complete. */
    fun section(a: Activity, col: LinearLayout, redraw: () -> Unit): Boolean {
        val sp = a.getSharedPreferences("tvself", Context.MODE_PRIVATE)
        val onTv = (a.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager)
            .currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val choice = sp.getInt("device", if (onTv) 1 else 0)
        val chips = Ui.Chips(a, listOf("Android phone", "Android TV"), choice, 15f) { i ->
            if (i != choice) {
                sp.edit().putInt("device", i).apply()
                redraw()
            }
        }
        col.addView(chips.row, Ui.lp(a, 18))
        if (choice == 0) return false

        val card = Ui.card(a)
        card.addView(Ui.label(a, "Activate TV Cursor", 18f, Ui.TEXT, true))
        card.addView(
            Ui.label(
                a,
                "Turn on network (ADB) debugging in this TV's Developer options. " +
                    "Then press Activate and choose Allow on the popup.",
                14f, Ui.SUB
            ),
            Ui.lp(a, 8)
        )
        val status = Ui.label(a, "", 14f, Ui.TEXT)
        val go = Ui.button(a, "Activate", true) { activate(a, status) }
        card.addView(go, Ui.lp(a, 14))
        card.addView(status, Ui.lp(a, 12))
        col.addView(card, Ui.lp(a, 16))
        go.requestFocus()
        return true
    }

    private fun activate(a: Activity, status: TextView) {
        if (busy) return
        busy = true
        fun say(s: String) = a.runOnUiThread { status.text = s }
        say("Connecting. Choose Allow if the TV asks...")
        Thread {
            // its own connection, so the one used for controlling a TV is left alone
            val adb = Adb(a.applicationContext)
            try {
                adb.connect("127.0.0.1", 5555)
                if (!adb.shell("pm path $PKG").contains("package:")) {
                    say("TV Cursor is not installed on this TV. Install it, then press Activate again.")
                } else {
                    say("Activating...")
                    val grant = adb.shell("pm grant $PKG android.permission.WRITE_SECURE_SETTINGS 2>&1").trim()
                    // not known on older Android, where it is not needed
                    adb.shell("appops set $PKG ACCESS_RESTRICTED_SETTINGS allow 2>&1")
                    // keep any other accessibility service that is already on
                    val now = adb.shell("settings get secure enabled_accessibility_services").trim()
                    val list = now.split(":").filter { it.isNotEmpty() && it != "null" }.toMutableList()
                    if (SERVICE !in list) list.add(SERVICE)
                    adb.shell("settings put secure enabled_accessibility_services '" + list.joinToString(":") + "'")
                    adb.shell("settings put secure accessibility_enabled 1")
                    val on = adb.shell("settings get secure enabled_accessibility_services").contains(PKG)
                    if (on && grant.isEmpty()) {
                        say("Done. TV Cursor is on.")
                        adb.shell("am start -n $PKG/.MainActivity")
                    } else {
                        say("Not activated. The TV answered: " + grant.ifEmpty { "service stayed off" }.take(200))
                    }
                }
            } catch (e: Exception) {
                say("Could not activate: " + (e.message ?: e.javaClass.simpleName) +
                    "\nCheck that network debugging is on.")
            } finally {
                adb.close()
                busy = false
            }
        }.start()
    }
}
