package com.tvcontrol

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.UiModeManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

class MainActivity : Activity() {

    companion object {
        var tab = 0
        var screen = 0
        /** True after Disconnect, so the app does not reconnect against your wish. */
        var autoOff = false
        var settingsFrom = 0
        var shellOut = ""
        var shellCmd = ""
        var filesPath = "/sdcard"
        var appPkgs: List<String> = emptyList()
        var appPaths: Map<String, String> = emptyMap()
        var appSystem = 0
        var appFilter = ""
        var iconGen = 0
        var tvW = 0
        var tvH = 0
        val iconFail: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())
        private val bg get() = Hub.bg
        private const val REQ_INSTALL = 11
        private const val REQ_UPLOAD = 12
        private const val REQ_IMPORT = 13
        private const val MAX_APK = 60L * 1024L * 1024L
    }

    private class FEntry(val name: String, val dir: Boolean, val size: Long)

    private lateinit var adb: Adb
    private lateinit var up: Updater
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var body: FrameLayout
    private var stat: TextView? = null
    private var devName: TextView? = null
    private var tabChips: Ui.Chips? = null
    private var navItems: List<LinearLayout> = emptyList()
    private var inFiles = false
    private var outTv: TextView? = null
    private var pendingUpd: Updater.Info? = null
    private var hostEt: EditText? = null
    private var portEt: EditText? = null
    private val keyBusy = AtomicBoolean(false)

    // connect page
    private val nearby = ArrayList<String>()
    private var scanning = false
    private var scanGen = 0
    private var connTab = 0
    private var connList: LinearLayout? = null
    private var lastBox: LinearLayout? = null
    private var connSpin: ProgressBar? = null
    private var connRefresh: View? = null

    // app icons
    private val iconViews = HashMap<String, ArrayList<ImageView>>()
    private val labelViews = HashMap<String, ArrayList<TextView>>()
    private var iconStatus: TextView? = null
    private var appsRefill: (() -> Unit)? = null

    // info tab
    private var infoGen = 0
    private val infoMap = HashMap<String, String>()
    private var infoNets: List<String> = emptyList()
    private var infoBats: List<String> = emptyList()
    private var infoBox: LinearLayout? = null
    private var stT: TextView? = null
    private var stM: Ui.Meter? = null
    private var cpuT: TextView? = null
    private var cpuM: Ui.Meter? = null
    private var ramT: TextView? = null
    private var ramM: Ui.Meter? = null
    private var upT: TextView? = null

    private fun dp(v: Int): Int = Ui.dp(this, v)

    // ------------------------------------------------------------ setup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyTheme(this)
        Ui.styleWindow(this)
        adb = Hub.adb(this)
        up = Updater(this)
        if (adb.host.isEmpty()) adb.setTarget(Prefs.host(this, defaultHost()), Prefs.port(this))

        root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        setContentView(root)
        body = FrameLayout(this)

        if (screen == 2) {
            showSettings(settingsFrom)
        } else if (screen == 1 && adb.isConnected) {
            showMain()
        } else {
            showConnect()
        }

        if (savedInstanceState == null && Prefs.autoUpdate(this) && up.repo.isNotEmpty()) {
            up.check { info, _ ->
                if (info != null) {
                    pendingUpd = info
                    toast("New version " + info.tag + ". Open Settings to install it.")
                }
            }
        }
    }

    override fun onPause() {
        infoGen++
        super.onPause()
        ui.removeCallbacks(autoTick)
    }

    override fun onResume() {
        super.onResume()
        ui.removeCallbacks(autoTick)
        ui.postDelayed(autoTick, 500)
        if (screen == 1 && tab == 3 && !inFiles) startLive()
    }

    override fun onBackPressed() {
        if (screen == 2) {
            if (settingsFrom == 1) showMain() else showConnect()
        } else if (screen == 1) {
            if (inFiles) showTab(0) else showConnect()
        } else {
            super.onBackPressed()
        }
    }

    private var autoBusy = false
    private var autoWaitUntil = 0L

    /** While the app is open, looks every 5 seconds for a saved TV and connects to it. */
    private val autoTick = object : Runnable {
        override fun run() {
            autoConnect()
            ui.postDelayed(this, 5000)
        }
    }

    private fun autoConnect() {
        updateStat()
        if (autoOff || autoBusy || adb.isConnected || System.currentTimeMillis() < autoWaitUntil) return
        val last = Prefs.host(this, "") to Prefs.port(this)
        val list = (listOf(last) + Prefs.devices(this).map { it.host to it.port })
            .filter { it.first.isNotEmpty() }.distinct()
        if (list.isEmpty()) return
        autoBusy = true
        Thread {
            // quick check first, so nothing else waits while the TV is off
            val found = list.firstOrNull { (h, p) ->
                try {
                    java.net.Socket().use { it.connect(java.net.InetSocketAddress(h, p), 1500) }
                    true
                } catch (e: Exception) {
                    false
                }
            }
            if (found == null) {
                ui.post { autoBusy = false }
            } else {
                bg.execute {
                    var ok = false
                    try {
                        if (!autoOff && !adb.isConnected) {
                            adb.connect(found.first, found.second)
                            ok = true
                        }
                    } catch (e: Exception) {
                        // for example the request was not accepted on the TV; wait before asking again
                        autoWaitUntil = System.currentTimeMillis() + 60000
                    }
                    ui.post {
                        autoBusy = false
                        if (ok) {
                            Prefs.setHost(this, found.first)
                            Prefs.setPort(this, found.second)
                            updateStat()
                            devName?.text = deviceName()
                            if (screen == 0) enterMain()
                        }
                    }
                }
            }
        }.start()
    }

    private fun updateStat() {
        val s = stat ?: return
        if (adb.isConnected) {
            s.text = "\u25CF " + adb.host
            s.setTextColor(Ui.GOOD)
        } else {
            s.text = "\u25CB not connected"
            s.setTextColor(Ui.WARN)
        }
    }

    private fun deviceName(): String {
        val h = adb.host
        val p = adb.port
        return Prefs.devices(this).firstOrNull { it.host == h && it.port == p }?.name ?: "TV"
    }

    private fun isTvMode(): Boolean {
        val m = Prefs.mode(this)
        if (m == Prefs.MODE_TV) return true
        if (m == Prefs.MODE_PHONE) return false
        val um = getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        return um.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    private fun defaultHost(): String = if (isTvMode()) "127.0.0.1" else ""

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }

    private fun friendly(e: Exception): String {
        val m = e.message ?: e.javaClass.simpleName
        return if (m.contains("refused", true)) {
            m + "\nThe TV refused the connection. Network ADB (port 5555) must be on in the TV."
        } else if (m.contains("timed out", true) || m.contains("unreachable", true)) {
            m + "\nCheck the TV IP, the same Wi-Fi, and accept any request shown on the TV."
        } else {
            m
        }
    }

    private fun confirm(msg: String, yes: () -> Unit) {
        Ui.builder(this).setMessage(msg)
            .setPositiveButton("Yes") { _, _ -> yes() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun busyDialog(msg: String): AlertDialog {
        val d = Ui.builder(this).setMessage(msg).setCancelable(true).create()
        d.show()
        return d
    }

    private fun copyText(s: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("TV control", s))
        toast("Copied")
    }

    private fun showText(title: String, text: String) {
        val tv = Ui.label(this, text, 13f, Ui.TEXT)
        tv.typeface = Typeface.MONOSPACE
        tv.setTextIsSelectable(true)
        val p = Ui.dp(this, 16)
        tv.setPadding(p, p, p, p)
        val sv = ScrollView(this)
        sv.addView(tv)
        Ui.builder(this).setTitle(title).setView(sv)
            .setPositiveButton("Close", null)
            .setNeutralButton("Copy") { _, _ -> copyText(text) }
            .show()
    }

    private fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun cleanCmd(s: String): String = s.trim().removePrefix("adb shell ").trim()

    // ------------------------------------------------------------ main screen

    private fun showMain() {
        screen = 1
        inFiles = false
        iconGen++
        root.removeAllViews()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(12), dp(12), dp(12), dp(6))
        head.addView(Ui.iconBtn(this, Ic.ARROW_BACK, false, 0) { onBackPressed() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        val dn = Ui.label(this, deviceName(), 20f, Ui.TEXT, true)
        dn.isSingleLine = true
        devName = dn
        titles.addView(dn)
        val st = Ui.label(this, "", 13f, Ui.SUB)
        stat = st
        titles.addView(st)
        val tp = LinearLayout.LayoutParams(0, WRAP, 1f)
        tp.leftMargin = dp(14)
        head.addView(titles, tp)
        head.addView(Ui.iconBtn(this, Ic.MORE, false, 0) { mainMenu() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))

        body = FrameLayout(this)
        col.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.setPadding(dp(8), dp(6), dp(8), dp(10))
        nav.setBackgroundColor(Ui.CARD)
        val names = listOf("Tools", "Apps", "Shell", "Info", "Shortcuts")
        val icons = listOf(Ic.TOOLS, Ic.APPS, Ic.SHELL, Ic.INFO, Ic.STAR)
        val items = ArrayList<LinearLayout>()
        for (i in 0..4) {
            val n = LinearLayout(this)
            n.orientation = LinearLayout.VERTICAL
            n.gravity = Gravity.CENTER
            n.setPadding(dp(4), dp(8), dp(4), dp(8))
            n.isFocusable = true
            n.isClickable = true
            n.addView(IconView(this, icons[i], Ui.TEXT), LinearLayout.LayoutParams(dp(26), dp(26)))
            val l = Ui.label(this, names[i], 12f, Ui.SUB, true)
            l.gravity = Gravity.CENTER
            n.addView(l, LinearLayout.LayoutParams(WRAP, WRAP))
            n.setOnClickListener { showTab(i) }
            val lp = LinearLayout.LayoutParams(0, WRAP, 1f)
            lp.leftMargin = dp(3)
            lp.rightMargin = dp(3)
            n.layoutParams = lp
            items.add(n)
        }
        // Shortcuts is tab 4, shown between Apps and Shell
        for (i in listOf(0, 1, 4, 2, 3)) nav.addView(items[i])
        navItems = items
        col.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        val fab = FrameLayout(this)
        fab.background = Ui.focusBg(this, Ui.ACCENT, 18)
        fab.isFocusable = true
        fab.isClickable = true
        fab.elevation = dp(6).toFloat()
        val fi = FrameLayout.LayoutParams(dp(30), dp(30))
        fi.gravity = Gravity.CENTER
        fab.addView(IconView(this, Ic.REMOTE, Ui.ONACC), fi)
        fab.setOnClickListener { showRemote() }
        val fp = FrameLayout.LayoutParams(dp(60), dp(60), Gravity.END or Gravity.BOTTOM)
        fp.rightMargin = dp(20)
        fp.bottomMargin = dp(96)
        root.addView(fab, fp)

        showTab(tab)
    }

    private fun mainMenu() {
        val items = arrayOf("Settings", "Reconnect", "Disconnect")
        Ui.builder(this).setItems(items) { _, w ->
            when (w) {
                0 -> showSettings(1)
                1 -> connectTo(adb.host, adb.port, true, null)
                else -> {
                    autoOff = true
                    bg.execute { adb.close() }
                    showConnect()
                }
            }
        }.show()
    }

    private fun styleNav(sel: Int) {
        for ((i, n) in navItems.withIndex()) {
            val on = i == sel
            n.background = Ui.focusBg(this, if (on) Ui.PICKED else Ui.CARD)
            val ic = n.getChildAt(0) as IconView
            ic.tint = if (on) Ui.ACCENT else Ui.SUB
            ic.invalidate()
            (n.getChildAt(1) as TextView).setTextColor(if (on) Ui.TEXT else Ui.SUB)
        }
    }

    // ------------------------------------------------------------ tabs

    private fun showTab(i: Int) {
        tab = i
        inFiles = false
        outTv = null
        iconViews.clear()
        labelViews.clear()
        iconStatus = null
        appsRefill = null
        infoGen++
        tabChips?.select(i)
        styleNav(i)
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 16)
        c.setPadding(p, p, p, Ui.dp(this, 96))
        when (i) {
            0 -> buildTools(c)
            1 -> buildApps(c)
            2 -> buildShell(c)
            4 -> buildShortcuts(c)
            else -> buildInfo(c)
        }
        setBody(c)
        updateStat()
        if (i == 3) startLive()
    }

    private fun buildShortcuts(c: LinearLayout) {
        val card = Ui.card(this)
        card.addView(Ui.label(this, "TV shortcuts", 18f, Ui.TEXT, true))
        card.addView(Ui.label(this, "Put an app or a website in the TV's Apps row. It installs on the TV.", 14f, Ui.SUB), Ui.lp(this, 8))
        card.addView(Ui.button(this, "Create shortcut", true) { pickShortcutApp() }, Ui.lp(this, 12))
        card.addView(Ui.button(this, "Add website", false) { webDialog("") }, Ui.lp(this, 10))
        tileRow(card, Ui.button(this, "Export", false) { exportShortcuts() }, Ui.button(this, "Import", false) { pickFile(REQ_IMPORT) })
        c.addView(card)
        val mine = Ui.card(this)
        mine.addView(Ui.label(this, "My shortcuts", 18f, Ui.TEXT, true))
        val info = Ui.label(this, "Loading...", 14f, Ui.SUB)
        mine.addView(info, Ui.lp(this, 8))
        c.addView(mine, Ui.lp(this, 12))
        loadShortcuts(mine, info)
        screenCard(c)
        permCard(c)
    }

    private fun extra() = getSharedPreferences("extra", MODE_PRIVATE)

    private fun screenCard(c: LinearLayout) {
        val card = Ui.card(this)
        card.addView(Ui.label(this, "Open a screen", 18f, Ui.TEXT, true))
        card.addView(Ui.label(this, "Pick an app, then one of its screens. Tap a saved one to open it; hold to remove.", 14f, Ui.SUB), Ui.lp(this, 8))
        card.addView(Ui.button(this, "Choose app", true) { pickApp { listScreens(it) } }, Ui.lp(this, 12))
        for (t in saved().sorted()) {
            val pk = t.substringBefore('/')
            val b = iconRow(pk, appLabel(pk) + "\n" + screenName(t)) { openScreen(t) }
            b.setOnLongClickListener {
                confirm("Remove this screen?") {
                    extra().edit().putStringSet("screens", saved() - t).apply()
                    showTab(tab)
                }
                true
            }
            card.addView(b, Ui.lp(this, 8))
        }
        c.addView(card, Ui.lp(this, 12))
    }

    private fun saved(): Set<String> = HashSet(extra().getStringSet("screens", emptySet()) ?: emptySet())

    private fun permCard(c: LinearLayout) {
        val card = Ui.card(this)
        card.addView(Ui.label(this, "App permissions", 18f, Ui.TEXT, true))
        card.addView(Ui.label(this, "Pick an app, then remove restriction, grant or enable.", 14f, Ui.SUB), Ui.lp(this, 8))
        card.addView(Ui.button(this, "Choose app", true) { pickApp { permMenu(it) } }, Ui.lp(this, 12))
        c.addView(card, Ui.lp(this, 12))
    }

    private fun <T> fetch(msg: String, job: () -> T, done: (T) -> Unit) {
        val d = busyDialog(msg)
        bg.execute {
            try {
                val r = retryOnce(job)
                ui.post { d.dismiss(); done(r) }
            } catch (e: Exception) {
                ui.post { d.dismiss(); showText("Error", friendly(e)) }
            }
        }
    }

    private fun choose(title: String, names: List<String>, pick: (Int) -> Unit) {
        Ui.builder(this).setTitle(title)
            .setItems(names.toTypedArray()) { _, i -> pick(i) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun pickApp(done: (String) -> Unit) {
        fetch("Reading apps...", {
            fun names(cmd: String) = adb.shell(cmd, 30000).lines()
                .filter { it.startsWith("package:") }.map { it.removePrefix("package:").trim() }.sorted()
            Pair(names("pm list packages -3"), names("pm list packages -s"))
        }) { (user, system) -> showApps(user, system, false, done) }
    }

    private fun showApps(user: List<String>, system: List<String>, sys: Boolean, done: (String) -> Unit) {
        val l = (if (sys) system else user).sortedBy { appLabel(it).lowercase() }
        var d: AlertDialog? = null
        val list = iconList(l.map { Pair(it, appLabel(it)) }) { i -> d?.dismiss(); done(l[i]) }
        d = Ui.builder(this).setTitle(if (sys) "System apps" else "Your apps").setView(list)
            .setNeutralButton(if (sys) "Your apps" else "System apps") { _, _ -> showApps(user, system, !sys, done) }
            .setNegativeButton("Cancel", null).show()
        loadIcons(l)
    }

    /** Rows of app icon and name. Icons fill in as they load from the TV. */
    private fun iconList(rows: List<Pair<String, String>>, pick: (Int) -> Unit): ScrollView {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), dp(8))
        for ((i, r) in rows.withIndex()) box.addView(iconRow(r.first, r.second) { pick(i) }, Ui.lp(this, 4))
        val sv = ScrollView(this)
        sv.addView(box)
        return sv
    }

    private fun iconRow(pk: String, text: String, tap: () -> Unit): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = dp(56)
        row.setPadding(dp(8), dp(6), dp(8), dp(6))
        row.background = Ui.focusBg(this, Ui.CARD)
        row.isFocusable = true
        val iv = ImageView(this)
        iv.setImageBitmap(AppIcons.bitmap(this, pk) ?: AppIcons.letter(pk, appLabel(pk)))
        iconViews.getOrPut(pk) { ArrayList() }.add(iv)
        row.addView(iv, LinearLayout.LayoutParams(dp(44), dp(44)))
        val t = Ui.label(this, text, 16f, Ui.TEXT, true)
        t.setPadding(dp(14), 0, 0, 0)
        row.addView(t)
        row.setOnClickListener { tap() }
        return row
    }

    private fun listScreens(pk: String) {
        fetch("Reading screens...", {
            val dump = adb.shell("dumpsys package " + q(pk), 60000)
                .substringAfter("Activity Resolver Table:", "").substringBefore("Receiver Resolver Table:")
            Regex(Regex.escape(pk) + "/[A-Za-z0-9_.$]+").findAll(dump).map { it.value }.distinct().sorted().toList()
        }) { l ->
            if (l.isEmpty()) toast("No screens found")
            else {
                var d: AlertDialog? = null
                val list = iconList(l.map { Pair(pk, screenName(it)) }) { i ->
                d?.dismiss()
                choose(screenName(l[i]), listOf("Open on TV", "Save to Shortcuts")) {
                    if (it == 0) openScreen(l[i]) else {
                        extra().edit().putStringSet("screens", saved() + l[i]).apply()
                        showTab(tab)
                    }
                }
                }
                d = Ui.builder(this).setTitle(appLabel(pk)).setView(list).setNegativeButton("Cancel", null).show()
            }
        }
    }

    private fun screenName(t: String): String = t.substringAfterLast('.').removeSuffix("Activity")
        .replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), " ").ifEmpty { "Main" }

    private fun openScreen(t: String) = runShell("Open screen", "am start -n " + q(t), 30000, false, null)

    private fun permMenu(pk: String) {
        val p = q(pk)
        val restrict = "appops set $p ACCESS_RESTRICTED_SETTINGS allow"
        val secure = "pm grant $p android.permission.WRITE_SECURE_SETTINGS"
        val overlay = "appops set $p SYSTEM_ALERT_WINDOW allow"
        val names = listOf("Do all and enable accessibility", "Remove restriction", "Grant secure settings",
            "Allow draw over apps", "Enable accessibility", "Force stop")
        choose(appLabel(pk), names) { i ->
            when (i) {
                1 -> sendPreload(listOf(restrict))
                2 -> sendPreload(listOf(secure))
                3 -> sendPreload(listOf(overlay))
                5 -> sendPreload(listOf("am force-stop $p"))
                else -> fetch("Finding service...", {
                    adb.shell("cmd package query-services --components -a android.accessibilityservice.AccessibilityService", 30000)
                        .lines().map { it.trim() }.filter { it.startsWith("$pk/") }
                }) { found ->
                    // Keeps services that are already on.
                    val on = found.map {
                        "c=" + q(it) + "; o=$(settings get secure enabled_accessibility_services); [ \"\$o\" = null ] && o=; " +
                            "case \":\$o:\" in *\":\$c:\"*) ;; *) settings put secure enabled_accessibility_services \"\${o:+\$o:}\$c\";; esac"
                    }
                    val en = if (on.isEmpty()) on else on + "settings put secure accessibility_enabled 1"
                    if (i == 0) sendPreload(listOf(restrict, secure, overlay) + en)
                    else if (en.isEmpty()) toast("This app has no accessibility service")
                    else sendPreload(en)
                }
            }
        }
    }

    /** Runs a repeatable TV job, and once more if the connection had dropped. */
    private fun <T> retryOnce(job: () -> T): T = try {
        job()
    } catch (e: java.net.SocketTimeoutException) {
        throw e
    } catch (e: java.io.IOException) {
        adb.close()
        job()
    }

    private fun shortcutNames() = getSharedPreferences("shortcuts", MODE_PRIVATE)

    private fun loadShortcuts(card: LinearLayout, info: TextView) {
        val gen = infoGen
        bg.execute {
            var err = ""
            var targets = emptyList<String>()
            try {
                fun packages(cmd: String) = retryOnce { adb.shell(cmd, 30000) }.lines()
                    .map { it.trim().removePrefix("package:") }.filter { it.isNotEmpty() }
                val stubs = packages("pm list packages " + Shortcuts.PREFIX).toSet()
                // a shortcut's id is made from its app's name, so match them back
                if (stubs.isNotEmpty()) targets = packages("pm list packages").filter { Shortcuts.id(it) in stubs } +
                    shortcutNames().all.keys.filter { Shortcuts.isWeb(it) && Shortcuts.id(it) in stubs }
            } catch (e: Exception) {
                err = friendly(e)
            }
            ui.post {
                if (gen != infoGen) return@post
                updateStat()
                info.text = if (err.isNotEmpty()) err else "No shortcuts yet."
                if (targets.isNotEmpty()) {
                    info.text = "Tap a shortcut to open, update or remove it."
                    for (pk in targets.sortedBy { (shortcutNames().getString(it, null) ?: appLabel(it)).lowercase() }) card.addView(shortcutRow(pk), Ui.lp(this, 8))
                    loadIcons(targets.filter { !Shortcuts.isWeb(it) })
                }
            }
        }
    }

    private fun shortcutRow(pk: String): LinearLayout {
        val title = shortcutNames().getString(pk, null) ?: appLabel(pk)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8))
        row.isFocusable = true
        row.isClickable = true
        row.background = Ui.focusBg(this, Ui.CARD)
        val iv = ImageView(this)
        val web = Shortcuts.isWeb(pk)
        iv.setImageBitmap((if (web) Shortcuts.savedIcon(this, pk) else AppIcons.bitmap(this, pk)) ?: AppIcons.letter(pk, title))
        iconViews.getOrPut(pk) { ArrayList() }.add(iv)
        row.addView(iv, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)))
        val name = Ui.label(this, title, 16f, Ui.TEXT, true)
        name.setPadding(Ui.dp(this, 12), 0, 0, 0)
        row.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.setOnClickListener {
            Ui.builder(this).setTitle(title)
                .setItems(arrayOf("Open on TV", "Update icon or name", "Remove shortcut")) { _, w ->
                    when (w) {
                        0 -> if (web) runShell("Open website", "am start -n " + Shortcuts.id(pk) + "/com.tvshortcuts.stub.StubActivity", 15000, true, null) else launchApp(pk)
                        1 -> if (web) webDialog(pk) else nameShortcut(pk)
                        else -> removeShortcut(pk)
                    }
                }.show()
        }
        return row
    }

    private fun removeShortcut(pk: String) {
        confirm("Remove this shortcut from the TV? The app itself stays.") {
            val d = busyDialog("Removing...")
            bg.execute {
                val result = try {
                    retryOnce { adb.shell("pm uninstall " + Shortcuts.id(pk), 60000) }.trim()
                } catch (e: Exception) {
                    "ERROR: " + friendly(e)
                }
                ui.post {
                    d.dismiss()
                    if (result.contains("Success")) {
                        shortcutNames().edit().remove(pk).apply()
                        if (screen == 1 && tab == 4 && !inFiles) showTab(4)
                    } else showText("Shortcuts", result)
                }
            }
        }
    }

    private fun pickShortcutApp() {
        val d = busyDialog("Loading apps...")
        bg.execute {
            try {
                // only apps that can be opened, so hidden system parts are left out
                var pkgs = listOf("LEANBACK_LAUNCHER", "LAUNCHER").flatMap { cat ->
                    retryOnce { adb.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.$cat", 30000) }
                        .lines().map { it.trim() }
                        .filter { it.contains("/") && !it.contains(" ") }
                        .map { it.substringBefore("/") }
                }
                if (pkgs.isEmpty()) {
                    pkgs = adb.shell("pm list packages -3", 30000).lines()
                        .map { it.trim().removePrefix("package:") }
                        .filter { it.isNotEmpty() && !it.contains(" ") }
                }
                val found = pkgs.distinct().filter { !it.startsWith(Shortcuts.PREFIX) }
                fun names(cmd: String) = adb.shell(cmd, 30000).lines()
                    .map { it.trim().removePrefix("package:").substringBefore("/") }.toSet()
                val tv = names("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER")
                val sys = names("pm list packages -s")
                val added = names("pm list packages " + Shortcuts.PREFIX)
                ui.post {
                    d.dismiss()
                    showShortcutPicker(found.sortedBy { appLabel(it).lowercase() }, tv, sys, added)
                }
            } catch (e: Exception) {
                ui.post {
                    d.dismiss()
                    showText("Shortcuts", "ERROR: " + friendly(e))
                }
            }
        }
    }

    private var pickView = 0
    private var pickOwner = 0
    private var pickType = 0

    private fun showShortcutPicker(pkgs: List<String>, tv: Set<String>, sys: Set<String>, added: Set<String>) {
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        val find = Ui.edit(this, "Search apps", "", false)
        var dialog: AlertDialog? = null

        fun cell(pk: String, grid: Boolean): LinearLayout {
            val box = LinearLayout(this)
            box.orientation = if (grid) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            box.gravity = if (grid) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            box.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8))
            box.isFocusable = true
            box.isClickable = true
            box.background = Ui.focusBg(this, Ui.CARD)
            val iv = ImageView(this)
            iv.setImageBitmap(AppIcons.bitmap(this, pk) ?: AppIcons.letter(pk, appLabel(pk)))
            iconViews.getOrPut(pk) { ArrayList() }.add(iv)
            box.addView(iv, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)))
            val text = LinearLayout(this)
            text.orientation = LinearLayout.VERTICAL
            text.setPadding(if (grid) 0 else Ui.dp(this, 12), Ui.dp(this, 2), 0, 0)
            val name = Ui.label(this, appLabel(pk), if (grid) 12f else 16f, Ui.TEXT, true)
            labelViews.getOrPut(pk) { ArrayList() }.add(name)
            val onHome = pk in tv || Shortcuts.id(pk) in added
            val kind = if (pk in tv) "TV app" else "Phone app"
            val state = if (onHome) "On TV home" else "Not on home"
            val tag = Ui.label(this, kind + (if (grid) "\n" else " \u00B7 ") + state, if (grid) 10f else 12f, if (onHome) Ui.GOOD else Ui.WARN)
            if (grid) {
                name.gravity = Gravity.CENTER
                name.maxLines = 2
                tag.gravity = Gravity.CENTER
            }
            text.addView(name)
            text.addView(tag)
            box.addView(text, LinearLayout.LayoutParams(if (grid) MATCH else 0, WRAP, if (grid) 0f else 1f))
            box.setOnClickListener {
                dialog?.dismiss()
                nameShortcut(pk)
            }
            return box
        }

        fun fill() {
            list.removeAllViews()
            iconViews.clear()
            labelViews.clear()
            val q = find.text.toString().trim()
            val shown = pkgs.filter {
                (q.isEmpty() || appLabel(it).contains(q, true) || it.contains(q, true)) &&
                    (pickOwner == 0 || (it in sys) == (pickOwner == 2)) &&
                    (pickType == 0 || (it in tv) == (pickType == 2))
            }
            if (shown.isEmpty()) list.addView(Ui.label(this, "No apps match.", 14f, Ui.SUB))
            val grid = pickView == 1
            for (group in shown.chunked(if (grid) 3 else 1)) {
                val row = LinearLayout(this)
                for (pk in group) row.addView(cell(pk, grid), LinearLayout.LayoutParams(0, MATCH, 1f))
                if (grid) repeat(3 - group.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
                list.addView(row)
            }
        }

        fun chips(names: List<String>, sel: Int, pick: (Int) -> Unit): LinearLayout {
            var c: Ui.Chips? = null
            c = Ui.Chips(this, names, sel, 12f) { i ->
                c?.select(i)
                pick(i)
                fill()
            }
            return c.row
        }

        find.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                fill()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
        val status = Ui.label(this, "", 12f, Ui.SUB)
        val scroll = ScrollView(this)
        scroll.addView(list)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0)
        box.addView(chips(listOf("List", "Grid"), pickView) { pickView = it })
        box.addView(chips(listOf("All", "User", "System"), pickOwner) { pickOwner = it })
        box.addView(chips(listOf("All types", "Phone", "TV"), pickType) { pickType = it })
        box.addView(find)
        box.addView(status)
        box.addView(scroll, LinearLayout.LayoutParams(MATCH, (resources.displayMetrics.heightPixels * 0.42f).toInt()))
        fill()
        val dl = Ui.builder(this).setTitle("Pick an app").setView(box)
            .setNegativeButton("Cancel", null).create()
        // stop loading icons when the list closes
        dl.setOnDismissListener {
            iconGen++
            iconStatus = null
        }
        dialog = dl
        dl.show()
        iconStatus = status
        loadIcons(pkgs)
    }

    private fun nameShortcut(pk: String) {
        val input = Ui.edit(this, "Shortcut name", appLabel(pk), false)
        Ui.builder(this).setTitle("Shortcut name").setView(input)
            .setPositiveButton("Create") { _, _ ->
                makeShortcut(pk, input.text.toString().trim().ifEmpty { appLabel(pk) })
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun webDialog(old: String) {
        val name = Ui.edit(this, "Name (e.g. JTGFlix)", if (old.isEmpty()) "" else shortcutNames().getString(old, "") ?: "", false)
        val link = Ui.edit(this, "Website link (e.g. jtgflix.xyz)", old, false)
        link.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        link.isEnabled = old.isEmpty()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(name, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(link, Ui.lp(this, 10))
        Ui.builder(this).setTitle("Website shortcut").setView(box)
            .setPositiveButton("Create") { _, _ ->
                val url = if (old.isEmpty()) Shortcuts.webUrl(link.text.toString()) else old
                if (url == null) toast("Enter a valid link, up to 100 characters")
                else {
                    val host = Uri.parse(url).host?.removePrefix("www.") ?: url
                    makeShortcut(url, name.text.toString().trim().ifEmpty { host.substringBefore('.').replaceFirstChar { it.uppercase() } })
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun makeShortcut(pk: String, name: String) {
        val d = busyDialog("Creating shortcut...")
        bg.execute {
            fun step(t: String) = ui.post { d.setMessage(t) }
            val result = installShortcut(pk, name) { step(it) }
            ui.post {
                d.dismiss()
                if (result.contains("Success")) {
                    shortcutNames().edit().putString(pk, name).apply()
                    toast("Shortcut added: $name")
                    if (screen == 1 && tab == 4 && !inFiles) showTab(4)
                } else showText("Shortcuts", result)
            }
        }
    }

    /** Builds and installs one shortcut. Runs on the background thread. */
    private fun installShortcut(pk: String, name: String, step: (String) -> Unit): String = try {
        if (Shortcuts.isWeb(pk)) {
            step("1 of 3: Getting the website icon...")
            Shortcuts.fetchWebIcon(this, pk)
        } else if (!AppIcons.has(this, pk)) {
            step("1 of 3: Getting the icon...")
            try { fetchIcon(pk) } catch (e: Exception) { }
        }
        step("2 of 3: Sending the shortcut to the TV...")
        val icon = (if (Shortcuts.isWeb(pk)) Shortcuts.savedIcon(this, pk) else AppIcons.bitmap(this, pk)) ?: AppIcons.letter(pk, name)
        val apk = Shortcuts.build(this, pk, name, icon)
        val remote = "/data/local/tmp/tvc_shortcut.apk"
        retryOnce { apk.inputStream().use { s -> adb.push(s, remote) { } } }
        step("3 of 3: Installing. If the TV asks, allow it on the TV screen.")
        adb.shell("pm install -r $remote; rm -f $remote", 120000).trim()
    } catch (e: java.net.SocketTimeoutException) {
        "The TV did not answer in 2 minutes. Look for a question on the TV screen, then try again."
    } catch (e: Exception) {
        "ERROR: " + friendly(e)
    }

    private fun exportShortcuts() {
        val all = shortcutNames().all
        if (all.isEmpty()) {
            toast("No shortcuts to export")
            return
        }
        try {
            val list = org.json.JSONArray()
            for ((target, name) in all) list.put(org.json.JSONObject().put("target", target).put("name", name.toString()))
            val data = org.json.JSONObject().put("shortcuts", list).toString(2).toByteArray()
            showText("Shortcuts", "Saved to " + saveToDownloads("tv-shortcuts.json", "application/json", data))
        } catch (e: Exception) {
            showText("Shortcuts", "ERROR: " + friendly(e))
        }
    }

    private fun importShortcuts(uri: Uri) {
        val items = ArrayList<Pair<String, String>>()
        try {
            val text = contentResolver.openInputStream(uri)?.use { String(it.readBytes()) } ?: ""
            val list = org.json.JSONObject(text).getJSONArray("shortcuts")
            for (i in 0 until list.length()) {
                val o = list.getJSONObject(i)
                val target = o.optString("target")
                val ok = if (Shortcuts.isWeb(target)) Shortcuts.webUrl(target) == target
                    else target.matches(Regex("[A-Za-z0-9_.]+"))
                if (ok) items.add(target to o.optString("name").ifBlank { target })
            }
        } catch (e: Exception) {
            items.clear()
        }
        if (items.isEmpty()) {
            showText("Shortcuts", "This is not a shortcuts file.")
            return
        }
        val edit = shortcutNames().edit()
        for ((target, name) in items) edit.putString(target, name)
        edit.apply()
        confirm("Imported ${items.size} shortcuts. Add them to the TV now?") { installAll(items) }
    }

    private fun installAll(items: List<Pair<String, String>>) {
        val d = busyDialog("Creating shortcuts...")
        bg.execute {
            var added = 0
            val failed = ArrayList<String>()
            try {
                val have = retryOnce { adb.shell("pm list packages", 30000) }.lines()
                    .map { it.trim().removePrefix("package:") }.toSet()
                for ((i, item) in items.withIndex()) {
                    val (target, name) = item
                    if (!Shortcuts.isWeb(target) && target !in have) {
                        failed.add("$name: app is not on this TV")
                        continue
                    }
                    val result = installShortcut(target, name) { t ->
                        ui.post { d.setMessage("${i + 1} of ${items.size}: $name\n$t") }
                    }
                    if (result.contains("Success")) added++ else failed.add("$name: $result")
                }
            } catch (e: Exception) {
                failed.add("ERROR: " + friendly(e))
            }
            ui.post {
                d.dismiss()
                showText("Shortcuts", "Added $added of ${items.size}." + failed.joinToString("") { "\n$it" })
                if (screen == 1 && tab == 4 && !inFiles) showTab(4)
            }
        }
    }

    private fun setBody(c: LinearLayout) {
        body.removeAllViews()
        body.addView(Ui.scroller(this, c), FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun tile(title: String, onClick: () -> Unit): Button {
        val b = Ui.button(this, title, false, onClick)
        b.textSize = 16f
        b.minimumHeight = Ui.dp(this, 72)
        return b
    }

    private fun tileRow(parent: LinearLayout, a: View, b: View) {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.addView(a, LinearLayout.LayoutParams(0, WRAP, 1f))
        val lp = LinearLayout.LayoutParams(0, WRAP, 1f)
        lp.leftMargin = Ui.dp(this, 10)
        r.addView(b, lp)
        parent.addView(r, Ui.lp(this, 10))
    }

    private fun toolTile(kind: Int, title: String, onClick: () -> Unit): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(dp(14), dp(12), dp(14), dp(12))
        r.minimumHeight = dp(76)
        r.isFocusable = true
        r.isClickable = true
        r.background = Ui.focusBg(this, Ui.ITEM)
        r.addView(IconView(this, kind, Ui.TEXT), LinearLayout.LayoutParams(dp(28), dp(28)))
        val t = Ui.label(this, title, 15f, Ui.TEXT, true)
        val tp = LinearLayout.LayoutParams(0, WRAP, 1f)
        tp.leftMargin = dp(12)
        r.addView(t, tp)
        r.setOnClickListener { onClick() }
        return r
    }

    // ------------------------------------------------------------ Tools tab

    private fun buildTools(c: LinearLayout) {
        favCard(c)
        if (isTvMode()) tvStatus(c)

        val tools = LinearLayout(this)
        tools.orientation = LinearLayout.VERTICAL
        tileRow(tools, toolTile(Ic.INSTALL, "Install APK on TV") { pickFile(REQ_INSTALL) }, toolTile(Ic.UPLOAD, "Upload to Downloads") { pickFile(REQ_UPLOAD) })
        tileRow(tools, toolTile(Ic.FOLDER, "File manager") { showFiles(filesPath) }, toolTile(Ic.TRASH, "Clear cache") { doClearCache() })
        tileRow(tools, toolTile(Ic.IMAGE, "Screenshot") { doScreenshot() }, toolTile(Ic.VIDEO, "Screen record 30 s") { doRecord() })
        tileRow(tools, toolTile(Ic.TEXT, "Type on TV") { textDialog() }, toolTile(Ic.GLOBE, "Open link on TV") { linkDialog() })
        tileRow(tools, toolTile(Ic.SLIDERS, "Quick settings") { quickSettings() }, toolTile(Ic.CLOCK, "Animation speed") { animDialog() })
        tileRow(tools, toolTile(Ic.TV, "Screen and power") { powerMenu() }, toolTile(Ic.CLOSE, "Free up RAM") { runShell("Free up RAM", "am kill-all", 20000, true, null) })
        tileRow(
            tools,
            toolTile(Ic.REFRESH, "Reboot") { confirm("Reboot the TV?") { doPower("reboot", "Rebooting the TV...") } },
            toolTile(Ic.POWER, "Power off") { confirm("Power off the TV? You will need the remote to turn it on.") { doPower("reboot -p", "Powering off...") } }
        )
        c.addView(tools, Ui.lp(this, 16))

        // share target
        val sc = Ui.card(this)
        sc.addView(Ui.label(this, "Share to TV", 18f, Ui.TEXT, true))
        sc.addView(Ui.label(this, "In MiXplorer or any app: select file(s), Share, TV control. Files go to this folder on the TV.", 13f, Ui.SUB))
        val de = Ui.edit(this, "/sdcard/Download", Prefs.shareDest(this), false)
        sc.addView(de, Ui.lp(this, 8))
        val pn = listOf("Download", "Movies", "Music", "Pictures")
        val presets = Ui.Chips(this, pn, -1, 13f) {
            de.setText("/sdcard/" + pn[it])
            Prefs.setShareDest(this, "/sdcard/" + pn[it])
        }
        sc.addView(presets.row, Ui.lp(this, 8))
        sc.addView(Ui.button(this, "Save folder", true) {
            val v = de.text.toString().trim().ifEmpty { "/sdcard/Download" }
            Prefs.setShareDest(this, v)
            toast("Saved: $v")
        }, Ui.lp(this, 8))
        sc.addView(
            Ui.toggle(this, "Install shared APK files", "APK files shared to this app are installed on the TV instead of copied.", Prefs.shareInstall(this)) {
                Prefs.setShareInstall(this, it)
            },
            Ui.lp(this, 8)
        )
        c.addView(sc, Ui.lp(this, 16))
    }

    private fun favCard(c: LinearLayout) {
        val card = Ui.card(this)
        val hr = LinearLayout(this)
        hr.orientation = LinearLayout.HORIZONTAL
        hr.gravity = Gravity.CENTER_VERTICAL
        hr.addView(Ui.label(this, "Favourite apps", 18f, Ui.TEXT, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        hr.addView(Ui.iconBtn(this, Ic.PLUS, false, 0) {
            appSystem = 0
            showTab(1)
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        card.addView(hr, Ui.lp(this, 0))
        val favs = Prefs.favApps(this)
        if (favs.isEmpty()) {
            card.addView(
                Ui.label(this, "Long-press any app in the Apps tab and choose Add to favourites. They show here for one-tap launch.", 13f, Ui.SUB),
                Ui.lp(this, 6)
            )
        } else {
            val hs = HorizontalScrollView(this)
            hs.isHorizontalScrollBarEnabled = false
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for (pk in favs) {
                val t = appTile(pk, false, { launchApp(pk) }, {
                    confirm("Remove " + appLabel(pk) + " from favourites?") {
                        Prefs.setFavApps(this, Prefs.favApps(this).filter { x -> x != pk })
                        showTab(0)
                    }
                })
                row.addView(t, LinearLayout.LayoutParams(dp(78), WRAP).also { it.rightMargin = dp(6) })
            }
            hs.addView(row)
            card.addView(hs, Ui.lp(this, 10))
            if (adb.isConnected && favs.any { !AppIcons.has(this, it) }) loadIcons(favs)
        }
        c.addView(card, Ui.lp(this, 0))
    }

    private fun launchApp(pk: String) {
        runShell(
            "Open",
            "monkey -p $pk -c android.intent.category.LEANBACK_LAUNCHER 1 2>&1 | grep -q 'No activities' && monkey -p $pk -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1",
            15000, true, null
        )
    }

    private fun textDialog() {
        val et = Ui.edit(this, "Text to type on the TV", "", false)
        val box = LinearLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(et, LinearLayout.LayoutParams(MATCH, WRAP))
        Ui.builder(this).setTitle("Type on TV").setView(box)
            .setPositiveButton("Send") { _, _ -> sendText(et.text.toString(), false) }
            .setNeutralButton("Send + Enter") { _, _ -> sendText(et.text.toString(), true) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun sendText(s: String, enter: Boolean) {
        if (s.isEmpty() && !enter) return
        if (BtRemote.on(this)) {
            BtRemote.type(this, s, enter)
            return
        }
        var cmd = ""
        if (s.isNotEmpty()) cmd = "input text " + q(s.replace(" ", "%s"))
        if (enter) cmd += (if (cmd.isEmpty()) "" else "; ") + "input keyevent 66"
        val c2 = cmd
        bg.execute {
            try {
                adb.shell(c2, 15000)
            } catch (e: Exception) {
                val m = friendly(e)
                ui.post {
                    toast(m)
                    updateStat()
                }
            }
        }
    }

    private fun linkDialog() {
        val et = Ui.edit(this, "https://...", "", false)
        val box = LinearLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(et, LinearLayout.LayoutParams(MATCH, WRAP))
        Ui.builder(this).setTitle("Open link on TV").setView(box)
            .setPositiveButton("Open") { _, _ ->
                var u = et.text.toString().trim()
                if (u.isNotEmpty()) {
                    if (!u.contains("://")) u = "https://$u"
                    runShell("Open link", "am start -a android.intent.action.VIEW -d " + q(u), 15000, true, null)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun quickSettings() {
        val names = arrayOf(
            "Settings home", "Wi-Fi", "Display", "Sound", "Bluetooth", "Apps", "Storage",
            "Accessibility", "Date and time", "Keyboard", "Developer options", "About this device"
        )
        val acts = arrayOf(
            "android.settings.SETTINGS", "android.settings.WIFI_SETTINGS", "android.settings.DISPLAY_SETTINGS",
            "android.settings.SOUND_SETTINGS", "android.settings.BLUETOOTH_SETTINGS", "android.settings.APPLICATION_SETTINGS",
            "android.settings.INTERNAL_STORAGE_SETTINGS", "android.settings.ACCESSIBILITY_SETTINGS", "android.settings.DATE_SETTINGS",
            "android.settings.INPUT_METHOD_SETTINGS", "android.settings.APPLICATION_DEVELOPMENT_SETTINGS", "android.settings.DEVICE_INFO_SETTINGS"
        )
        Ui.builder(this).setTitle("Open on the TV").setItems(names) { _, w ->
            runShell(names[w], "am start -a " + acts[w], 15000, true, null)
        }.show()
    }

    private fun animDialog() {
        val names = arrayOf("Off (fastest)", "Half (0.5x)", "Normal (1x)")
        val vals = arrayOf("0", "0.5", "1")
        Ui.builder(this).setTitle("Animation speed on the TV").setItems(names) { _, w ->
            val v = vals[w]
            runShell(
                "Animation speed",
                "settings put global window_animation_scale $v; settings put global transition_animation_scale $v; settings put global animator_duration_scale $v",
                15000, true, null
            )
        }.show()
    }

    private fun powerMenu() {
        val names = arrayOf("Wake up the screen", "Turn the screen off", "Stay awake while charging: on", "Stay awake while charging: off")
        val cmds = arrayOf("input keyevent 224", "input keyevent 223", "svc power stayon true", "svc power stayon false")
        Ui.builder(this).setTitle("Screen and power").setItems(names) { _, w ->
            runShell(names[w], cmds[w], 10000, true, null)
        }.show()
    }

    private fun tvStatus(c: LinearLayout) {
        val card = Ui.card(this)
        card.addView(Ui.label(this, "This TV", 18f, Ui.TEXT, true))
        val installed = try {
            packageManager.getPackageInfo("com.tvcursor", 0)
            true
        } catch (e: Exception) {
            false
        }
        val sec = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val on = sec.contains("com.tvcursor")
        card.addView(Ui.label(this, "TV Cursor installed: " + (if (installed) "yes" else "no"), 14f, Ui.SUB))
        card.addView(Ui.label(this, "TV Cursor service: " + (if (on) "ON" else "OFF"), 14f, if (on) Ui.GOOD else Ui.WARN))
        c.addView(card, Ui.lp(this, 16))
    }

    // ------------------------------------------------------------ connect page

    private fun enterMain() {
        tab = 0
        showMain()
    }

    private fun doConnect(after: (() -> Unit)?) {
        val h = (hostEt?.text?.toString() ?: adb.host).trim()
        val p = (portEt?.text?.toString() ?: "").trim().toIntOrNull() ?: 5555
        connectTo(h, p, true, after)
    }

    private fun connectTo(h: String, p: Int, force: Boolean, after: (() -> Unit)?) {
        if (h.isEmpty()) {
            toast("Type the TV IP address first")
            return
        }
        autoOff = false
        Prefs.setHost(this, h)
        Prefs.setPort(this, p)
        if (!force && adb.isConnected && adb.host == h && adb.port == p) {
            after?.invoke()
            return
        }
        val d = busyDialog("Connecting... accept the request on the TV if it asks.")
        bg.execute {
            var err = ""
            try {
                adb.connect(h, p)
            } catch (e: Exception) {
                err = friendly(e)
            }
            val e2 = err
            ui.post {
                d.dismiss()
                updateStat()
                if (e2.isEmpty()) {
                    if (Prefs.devices(this).none { it.host == h && it.port == p }) {
                        Prefs.setDevices(this, Prefs.devices(this) + Prefs.Dev("TV", h, p))
                    }
                    devName?.text = deviceName()
                    after?.invoke()
                } else {
                    showText("Connect failed", e2)
                }
            }
        }
    }

    private fun connectTo(h: String, p: Int, after: () -> Unit) {
        connectTo(h, p, false, after)
    }

    private fun refreshTools() {
        if (screen == 0) {
            fillConnect()
        } else if (screen == 1 && tab == 0 && !inFiles) {
            showTab(0)
        }
    }

    private fun devRow(name: String, host: String, port: Int, onTap: () -> Unit, onLong: (() -> Unit)?): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(dp(16), dp(16), dp(16), dp(16))
        r.isFocusable = true
        r.isClickable = true
        r.background = Ui.focusBg(this, Ui.CARD)
        r.addView(IconView(this, Ic.TV, Ui.TEXT), LinearLayout.LayoutParams(dp(34), dp(34)))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(Ui.label(this, name, 18f, Ui.TEXT, true))
        col.addView(Ui.label(this, if (port == 5555) host else "$host:$port", 15f, Ui.SUB))
        val cp = LinearLayout.LayoutParams(0, WRAP, 1f)
        cp.leftMargin = dp(16)
        r.addView(col, cp)
        r.addView(IconView(this, Ic.CHEVRON, Ui.SUB), LinearLayout.LayoutParams(dp(22), dp(22)))
        r.setOnClickListener { onTap() }
        if (onLong != null) {
            r.setOnLongClickListener {
                onLong()
                true
            }
        }
        return r
    }

    private fun showConnect() {
        screen = 0
        inFiles = false
        infoGen++
        iconGen++
        stat = null
        devName = null
        root.removeAllViews()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(10), dp(16), dp(24))

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(Ui.iconBtn(this, Ic.GEAR, false, 0) { showSettings(0) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        val logo = LinearLayout(this)
        logo.orientation = LinearLayout.VERTICAL
        logo.gravity = Gravity.CENTER_HORIZONTAL
        val lp0 = LinearLayout.LayoutParams(dp(60), dp(60))
        lp0.gravity = Gravity.CENTER_HORIZONTAL
        logo.addView(IconView(this, Ic.REMOTE, Ui.ACCENT), lp0)
        val t = Ui.label(this, "TV control", 30f, Ui.TEXT, true)
        t.gravity = Gravity.CENTER
        logo.addView(t, Ui.lp(this, 6))
        val sb = Ui.label(this, "Control your Android TV over Wi-Fi", 14f, Ui.SUB)
        sb.gravity = Gravity.CENTER
        logo.addView(sb, Ui.lp(this, 2))
        val by = Ui.label(this, "Created by Siva", 12f, Ui.ACCENT, true)
        by.gravity = Gravity.CENTER
        logo.addView(by, Ui.lp(this, 4))
        col.addView(logo, Ui.lp(this, 4))
        val pu = pendingUpd
        if (pu != null) {
            val ub = Ui.button(this, "New version " + pu.tag + " - tap to update", true) { showSettings(0) }
            col.addView(ub, Ui.lp(this, 14))
        }

        if (TvSelf.section(this, col) { showConnect() }) {
            root.addView(Ui.scroller(this, col))
            return
        }

        val lb = LinearLayout(this)
        lb.orientation = LinearLayout.VERTICAL
        lastBox = lb
        col.addView(lb, Ui.lp(this, 24))

        val hr = LinearLayout(this)
        hr.orientation = LinearLayout.HORIZONTAL
        hr.gravity = Gravity.CENTER_VERTICAL
        hr.addView(Ui.label(this, "Select device", 18f, Ui.TEXT, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        val sp = ProgressBar(this)
        sp.isIndeterminate = true
        sp.indeterminateTintList = ColorStateList.valueOf(Ui.ACCENT)
        connSpin = sp
        hr.addView(sp, LinearLayout.LayoutParams(dp(28), dp(28)))
        val rf = Ui.iconBtn(this, Ic.REFRESH, false, 0) { scanWifi() }
        connRefresh = rf
        hr.addView(rf, LinearLayout.LayoutParams(dp(40), dp(40)))
        col.addView(hr, Ui.lp(this, 22))

        val chips = Ui.Chips(this, listOf("Nearby", "Saved"), connTab, 14f) {
            connTab = it
            fillConnect()
        }
        col.addView(chips.row, Ui.lp(this, 10))

        val cl = LinearLayout(this)
        cl.orientation = LinearLayout.VERTICAL
        connList = cl
        col.addView(cl, Ui.lp(this, 6))

        col.addView(
            Ui.label(this, "Phone and TV must be on the same Wi-Fi. Network ADB (port 5555) must be on in the TV.", 13f, Ui.SUB),
            Ui.lp(this, 14)
        )

        val br = LinearLayout(this)
        br.orientation = LinearLayout.HORIZONTAL
        br.addView(Ui.button(this, "Add by IP", true) { addByIp() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        val sl = LinearLayout.LayoutParams(0, WRAP, 1f)
        sl.leftMargin = dp(8)
        br.addView(Ui.button(this, "Settings", false) { showSettings(0) }, sl)
        col.addView(br, Ui.lp(this, 16))
        if (android.os.Build.VERSION.SDK_INT >= 28 && !isTvMode()) {
            col.addView(Ui.button(this, "Connect via Bluetooth", false) {
                BtRemote.setOn(this, true)
                showRemote()
            }, Ui.lp(this, 8))
        }

        root.addView(Ui.scroller(this, col), FrameLayout.LayoutParams(MATCH, MATCH))
        syncScanUi()
        fillConnect()
        if (!scanning && nearby.isEmpty()) scanWifi()
    }

    private fun syncScanUi() {
        connSpin?.visibility = if (scanning) View.VISIBLE else View.GONE
        connRefresh?.visibility = if (scanning) View.GONE else View.VISIBLE
    }

    private fun fillConnect() {
        val box = connList ?: return
        box.removeAllViews()
        val lb = lastBox
        if (lb != null) {
            lb.removeAllViews()
            val h = Prefs.host(this, "")
            if (h.isNotEmpty()) {
                val p = Prefs.port(this)
                val nm = Prefs.devices(this).firstOrNull { it.host == h && it.port == p }?.name ?: "TV"
                lb.addView(Ui.label(this, "Last connected", 18f, Ui.TEXT, true))
                lb.addView(devRow(nm, h, p, { connectTo(h, p) { enterMain() } }, null), Ui.lp(this, 10))
            }
        }
        val saved = Prefs.devices(this)
        if (connTab == 0) {
            if (isTvMode()) {
                val tp = Prefs.port(this)
                box.addView(devRow("This TV", "127.0.0.1", tp, { connectTo("127.0.0.1", tp) { enterMain() } }, null), Ui.lp(this, 10))
            }
            val port = Prefs.port(this)
            for (ip in nearby) {
                val nm = saved.firstOrNull { it.host == ip && it.port == port }?.name ?: "Android device"
                box.addView(devRow(nm, ip, port, { connectTo(ip, port) { enterMain() } }, null), Ui.lp(this, 10))
            }
            if (nearby.isEmpty()) {
                box.addView(
                    Ui.label(
                        this,
                        if (scanning) "Looking for devices on your Wi-Fi..." else "No device found. Check that network ADB is on in the TV, or add it by IP.",
                        14f, Ui.SUB
                    ),
                    Ui.lp(this, 8)
                )
            }
        } else {
            if (saved.isEmpty()) {
                box.addView(Ui.label(this, "No saved TVs yet. Connect once and the TV is saved.", 14f, Ui.SUB), Ui.lp(this, 8))
            }
            for (dv in saved) {
                box.addView(devRow(dv.name, dv.host, dv.port, { connectTo(dv.host, dv.port) { enterMain() } }, { devMenu(dv) }), Ui.lp(this, 10))
            }
            if (saved.isNotEmpty()) box.addView(Ui.label(this, "Long-press a TV to rename or delete it.", 13f, Ui.SUB), Ui.lp(this, 8))
        }
    }

    private fun addByIp() {
        val he = Ui.edit(this, "TV IP, e.g. 192.168.1.20", Prefs.host(this, ""), false)
        val pe = Ui.edit(this, "Port", Prefs.port(this).toString(), false)
        pe.inputType = InputType.TYPE_CLASS_NUMBER
        hostEt = he
        portEt = pe
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(he, Ui.lp(this, 0))
        box.addView(pe, Ui.lp(this, 8))
        Ui.builder(this).setTitle("Add TV by IP").setView(box)
            .setPositiveButton("Connect") { _, _ -> doConnect { enterMain() } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun scanWifi() {
        if (scanning) return
        val port = Prefs.port(this)
        val gen = ++scanGen
        scanning = true
        nearby.clear()
        syncScanUi()
        fillConnect()
        Thread {
            val mine = try {
                localPrefix()
            } catch (e: Exception) {
                ""
            }
            if (mine.isNotEmpty()) {
                val prefix = mine.substringBeforeLast('.')
                val pool = Executors.newFixedThreadPool(48)
                for (n in 1..254) {
                    val ip = "$prefix.$n"
                    if (ip == mine) continue
                    pool.execute {
                        try {
                            val sk = Socket()
                            sk.connect(InetSocketAddress(ip, port), 700)
                            sk.close()
                            ui.post {
                                if (gen == scanGen && !nearby.contains(ip)) {
                                    nearby.add(ip)
                                    nearby.sortBy { it.substringAfterLast('.').toIntOrNull() ?: 0 }
                                    if (screen == 0) fillConnect()
                                }
                            }
                        } catch (e: Exception) {
                        }
                    }
                }
                pool.shutdown()
                pool.awaitTermination(40, TimeUnit.SECONDS)
            }
            val noWifi = mine.isEmpty()
            ui.post {
                if (gen == scanGen) {
                    scanning = false
                    syncScanUi()
                    if (screen == 0) {
                        if (noWifi) toast("Not on Wi-Fi. Connect the phone to the same Wi-Fi as the TV.")
                        fillConnect()
                    }
                }
            }
        }.start()
    }

    private fun saveDevice(h: String, p: Int) {
        val cur = Prefs.devices(this)
        val existing = cur.firstOrNull { it.host == h && it.port == p }
        val et = Ui.edit(this, "Name, e.g. Living room TV", existing?.name ?: "TV", false)
        Ui.builder(this).setTitle("Name for $h").setView(et)
            .setPositiveButton("Save") { _, _ ->
                val nm = et.text.toString().replace(Regex("[\\t\\r\\n]"), " ").trim().ifEmpty { "TV" }
                val l = if (existing != null) {
                    cur.map { if (it.host == h && it.port == p) Prefs.Dev(nm, h, p) else it }
                } else {
                    cur + Prefs.Dev(nm, h, p)
                }
                Prefs.setDevices(this, l)
                refreshTools()
            }
            .setNegativeButton("Skip", null)
            .show()
    }

    private fun devMenu(dv: Prefs.Dev) {
        Ui.builder(this).setTitle(dv.name).setItems(arrayOf("Rename", "Delete")) { _, w ->
            if (w == 0) {
                saveDevice(dv.host, dv.port)
            } else {
                confirm("Delete " + dv.name + " from the saved list?") {
                    Prefs.setDevices(this, Prefs.devices(this).filterNot { it.host == dv.host && it.port == dv.port })
                    refreshTools()
                }
            }
        }.show()
    }

    private fun localPrefix(): String {
        val en = NetworkInterface.getNetworkInterfaces() ?: return ""
        for (ni in java.util.Collections.list(en)) {
            if (!ni.isUp || ni.isLoopback) continue
            for (a in java.util.Collections.list(ni.inetAddresses)) {
                if (a is Inet4Address && a.isSiteLocalAddress) {
                    val ip = a.hostAddress ?: continue
                    return ip
                }
            }
        }
        return ""
    }

    private fun preloadCard(c: LinearLayout) {
        val pl = Ui.card(this)
        pl.addView(Ui.label(this, "Preload: TV Cursor setup", 18f, Ui.TEXT, true))
        pl.addView(Ui.label(this, "Sends these commands to the connected TV in order. Tap one line to send only that command.", 13f, Ui.SUB))
        val cmds = Prefs.preload(this)
        for (cmd in cmds) {
            val b = Ui.button(this, cmd, false) { sendPreload(listOf(cmd)) }
            b.textSize = 12f
            b.typeface = Typeface.MONOSPACE
            b.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            pl.addView(b, Ui.lp(this, 8))
        }
        pl.addView(Ui.button(this, "Send all to TV", true) { sendPreload(Prefs.preload(this)) }, Ui.lp(this, 12))
        val r2 = LinearLayout(this)
        r2.orientation = LinearLayout.HORIZONTAL
        r2.addView(Ui.button(this, "Edit list", false) { editPreload() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        val cp = LinearLayout.LayoutParams(0, WRAP, 1f)
        cp.leftMargin = Ui.dp(this, 8)
        r2.addView(Ui.button(this, "Copy all", false) { copyText(Prefs.preload(this).joinToString("\n")) }, cp)
        pl.addView(r2, Ui.lp(this, 8))
        val sec = extra().getInt("delay", 2)
        fun setDelay(v: Int) {
            extra().edit().putInt("delay", v.coerceIn(0, 30)).apply()
            showTab(tab)
        }
        pl.addView(Ui.stepper(this, "Delay: $sec s", { setDelay(sec - 1) }, { setDelay(sec + 1) }), Ui.lp(this, 8))
        c.addView(pl, Ui.lp(this, 0))
    }

    private fun editPreload() {
        val et = Ui.edit(this, "One command per line", Prefs.preload(this).joinToString("\n"), true)
        Ui.builder(this).setTitle("Preload commands").setView(et)
            .setPositiveButton("Save") { _, _ ->
                Prefs.setPreload(this, et.text.toString().lines().map { cleanCmd(it) }.filter { it.isNotEmpty() })
                showTab(tab)
            }
            .setNeutralButton("Reset") { _, _ ->
                Prefs.resetPreload(this)
                showTab(tab)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun sendPreload(cmds: List<String>) {
        if (cmds.isEmpty()) {
            toast("The list is empty. Use Edit list.")
            return
        }
        var stop = false
        val d = Ui.builder(this).setMessage("Sending " + cmds.size + " command(s)...").setCancelable(false)
            .setNegativeButton("Stop") { _, _ -> stop = true }.show()
        val wait = extra().getInt("delay", 2) * 1000L
        bg.execute {
            val sb = StringBuilder()
            try {
                for ((i, raw) in cmds.withIndex()) {
                    if (i > 0) Thread.sleep(wait)
                    if (stop) break
                    ui.post { d.setMessage("Sending " + (i + 1) + " of " + cmds.size) }
                    val cmd = cleanCmd(raw)
                    val o = adb.shell(cmd, 30000).trim()
                    val bad = o.contains("Exception") || o.contains("Error", true) ||
                        o.contains("Unknown") || o.contains("not found", true) || o.contains("denied", true)
                    sb.append(i + 1).append(". ").append(cmd).append("\n")
                    sb.append(if (o.isEmpty()) "OK (no message)" else (if (bad) "PROBLEM: " else "") + o).append("\n\n")
                }
            } catch (e: Exception) {
                sb.append("STOPPED: ").append(friendly(e))
            }
            val res = sb.toString().trim()
            ui.post {
                d.dismiss()
                updateStat()
                showText("Preload result", res)
            }
        }
    }

    // ------------------------------------------------------------ shell helpers

    private fun runShell(title: String, cmd: String, timeout: Int, quiet: Boolean, then: (() -> Unit)?) {
        val d = busyDialog("$title...")
        bg.execute {
            var out = ""
            var err = ""
            try {
                out = adb.shell(cmd, timeout)
            } catch (e: Exception) {
                err = friendly(e)
            }
            val o2 = out
            val e2 = err
            ui.post {
                d.dismiss()
                updateStat()
                if (e2.isNotEmpty()) {
                    showText(title, "ERROR: $e2")
                } else if (quiet) {
                    val last = o2.trim().lines().lastOrNull() ?: ""
                    toast(if (last.isEmpty()) "$title: done" else "$title: " + last.take(120))
                    then?.invoke()
                } else {
                    showText(title, if (o2.isBlank()) "Done (no output)." else o2)
                    then?.invoke()
                }
            }
        }
    }

    private fun doClearCache() {
        runShell("Clear cache", "pm trim-caches 999G", 60000, false, null)
    }

    private fun doPower(cmd: String, msg: String) {
        bg.execute {
            try {
                adb.shell(cmd, 4000)
            } catch (e: Exception) {
            }
            adb.close()
            ui.post {
                updateStat()
                toast(msg)
            }
        }
    }

    private fun doRecord() {
        runShell(
            "Screen record",
            "nohup screenrecord --time-limit 30 /sdcard/Download/tvcontrol-rec.mp4 >/dev/null 2>&1 &",
            8000, true, null
        )
        toast("Recording 30 s. File: Download/tvcontrol-rec.mp4 on the TV")
    }

    private fun doScreenshot() {
        val d = busyDialog("Taking screenshot...")
        bg.execute {
            var msg = ""
            try {
                val png = adb.exec("screencap -p", 30000)
                if (png.size < 100 || png[0] != 0x89.toByte()) throw IOException("The TV did not return a picture")
                msg = "Saved: " + saveToDownloads("tvcontrol-" + System.currentTimeMillis() + ".png", "image/png", png)
            } catch (e: Exception) {
                msg = "ERROR: " + friendly(e)
            }
            val m2 = msg
            ui.post {
                d.dismiss()
                updateStat()
                showText("Screenshot", m2)
            }
        }
    }

    private fun saveToDownloads(name: String, mime: String, data: ByteArray): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues()
            v.put(MediaStore.Downloads.DISPLAY_NAME, name)
            v.put(MediaStore.Downloads.MIME_TYPE, mime)
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                ?: throw IOException("Could not save the file")
            val os = contentResolver.openOutputStream(uri) ?: throw IOException("Could not save the file")
            os.use { it.write(data) }
            return "Downloads/$name"
        }
        val dir = getExternalFilesDir(null) ?: filesDir
        val f = File(dir, name)
        f.writeBytes(data)
        return f.absolutePath
    }

    // ------------------------------------------------------------ upload / install

    private fun pickFile(req: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        try {
            startActivityForResult(i, req)
        } catch (e: Exception) {
            toast("No file picker on this device")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQ_INSTALL) pushUri(uri, true)
        if (requestCode == REQ_UPLOAD) pushUri(uri, false)
        if (requestCode == REQ_IMPORT) importShortcuts(uri)
    }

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
        return n.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    private fun pushUri(uri: Uri, install: Boolean) {
        val name = displayName(uri)
        val remote = if (install) "/data/local/tmp/tvcontrol-install.apk" else "/sdcard/Download/$name"
        val d = busyDialog("Uploading $name...")
        bg.execute {
            var res = ""
            try {
                val ins = contentResolver.openInputStream(uri) ?: throw IOException("Cannot read the file")
                ins.use { s ->
                    adb.push(s, remote) { n -> ui.post { d.setMessage("Uploading $name: " + Updater.mb(n)) } }
                }
                res = if (install) {
                    adb.shell("pm install -r -d $remote; rm -f $remote", 300000).trim()
                } else {
                    "Uploaded to the TV: Download/$name"
                }
            } catch (e: Exception) {
                res = "ERROR: " + friendly(e)
            }
            val r2 = res
            ui.post {
                d.dismiss()
                updateStat()
                showText(if (install) "Install" else "Upload", if (r2.isEmpty()) "Done." else r2)
            }
        }
    }

    // ------------------------------------------------------------ File manager

    private fun parentOf(p: String): String {
        val t = p.trimEnd('/')
        if (t.isEmpty()) return "/"
        val par = t.substringBeforeLast('/', "")
        return if (par.isEmpty()) "/" else par
    }

    private fun childOf(p: String, name: String): String = if (p.endsWith("/")) p + name else "$p/$name"

    private fun sizeText(n: Long): String =
        if (n >= 1048576) Updater.mb(n) else Math.max(1L, n / 1024).toString() + " KB"

    private fun showFiles(path: String) {
        filesPath = path
        inFiles = true
        outTv = null
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 16)
        c.setPadding(p, p, p, Ui.dp(this, 16))
        c.addView(Ui.label(this, path, 15f, Ui.TEXT, true))
        c.addView(Ui.button(this, "Back to Tools", false) { showTab(0) }, Ui.lp(this, 8))
        if (path != "/") c.addView(Ui.button(this, "Up one folder", false) { showFiles(parentOf(path)) }, Ui.lp(this, 8))
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        c.addView(list, Ui.lp(this, 8))
        setBody(c)

        val d = busyDialog("Loading...")
        bg.execute {
            val entries = ArrayList<FEntry>()
            var raw = ""
            var err = ""
            try {
                val dirPath = if (path.endsWith("/")) path else "$path/"
                raw = adb.shell("ls -la " + q(dirPath), 30000)
                val re = Regex("""^([-dlbcps][-rwxsStT]{9})\s+\d+\s+\S+\s+\S+\s+(\d+)\s+(\d{4}-\d\d-\d\d)\s+(\d\d:\d\d)\s+(.+)${'$'}""")
                for (line in raw.lines()) {
                    val m = re.find(line.trim()) ?: continue
                    var name = m.groupValues[5]
                    if (name.contains(" -> ")) name = name.substringBefore(" -> ")
                    if (name == "." || name == "..") continue
                    val type = m.groupValues[1][0]
                    entries.add(FEntry(name, type == 'd' || type == 'l', m.groupValues[2].toLongOrNull() ?: 0L))
                }
            } catch (e: Exception) {
                err = friendly(e)
            }
            val e2 = err
            val r2 = raw
            ui.post {
                d.dismiss()
                updateStat()
                if (!inFiles || filesPath != path) return@post
                if (e2.isNotEmpty()) {
                    list.addView(Ui.label(this, e2, 14f, Ui.WARN))
                } else if (entries.isEmpty()) {
                    list.addView(Ui.label(this, if (r2.isBlank()) "Empty folder." else r2.trim(), 13f, Ui.SUB))
                } else {
                    val sorted = entries.sortedWith(compareBy<FEntry>({ !it.dir }, { it.name.lowercase() }))
                    for (en in sorted) {
                        val child = childOf(path, en.name)
                        val label = if (en.dir) "\u25B8 " + en.name else en.name + "   " + sizeText(en.size)
                        list.addView(Ui.button(this, label, false) {
                            if (en.dir) showFiles(child) else fileMenu(child, en.name)
                        }, Ui.lp(this, 6))
                    }
                }
            }
        }
    }

    private fun fileMenu(full: String, name: String) {
        val isApk = name.endsWith(".apk", true)
        val items = if (isApk) arrayOf("Install on TV", "Delete") else arrayOf("Delete")
        Ui.builder(this).setTitle(name).setItems(items) { _, w ->
            val pick = items[w]
            if (pick == "Delete") {
                confirm("Delete $name from the TV?") {
                    runShell("Delete", "rm -f " + q(full), 15000, true) { showFiles(filesPath) }
                }
            } else {
                runShell("Install", "pm install -r -d " + q(full), 300000, false, null)
            }
        }.show()
    }

    // ------------------------------------------------------------ Apps tab

    private fun appLabel(pk: String): String = AppIcons.label(this, pk) ?: AppIcons.pretty(pk)

    private fun appTile(pk: String, fav: Boolean, onTap: () -> Unit, onLong: () -> Unit): LinearLayout {
        val t = LinearLayout(this)
        t.orientation = LinearLayout.VERTICAL
        t.gravity = Gravity.CENTER_HORIZONTAL
        t.setPadding(dp(4), dp(8), dp(4), dp(8))
        t.isFocusable = true
        t.isClickable = true
        t.background = Ui.focusBg(this, Ui.CARD)
        val fr = FrameLayout(this)
        val iv = ImageView(this)
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.setImageBitmap(AppIcons.bitmap(this, pk) ?: AppIcons.letter(pk, appLabel(pk)))
        fr.addView(iv, FrameLayout.LayoutParams(dp(52), dp(52)))
        if (fav) {
            val star = IconView(this, Ic.STAR, Color.parseColor("#FFC107"))
            fr.addView(star, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.END or Gravity.TOP))
        }
        t.addView(fr, LinearLayout.LayoutParams(dp(52), dp(52)))
        val tv = Ui.label(this, appLabel(pk), 11f, Ui.TEXT)
        tv.gravity = Gravity.CENTER
        tv.maxLines = 2
        tv.ellipsize = TextUtils.TruncateAt.END
        t.addView(tv, Ui.lp(this, 4))
        iconViews.getOrPut(pk) { ArrayList() }.add(iv)
        labelViews.getOrPut(pk) { ArrayList() }.add(tv)
        t.setOnClickListener { onTap() }
        t.setOnLongClickListener {
            onLong()
            true
        }
        return t
    }

    private fun applyIcon(pk: String) {
        val bm = AppIcons.bitmap(this, pk) ?: return
        iconViews[pk]?.forEach { it.setImageBitmap(bm) }
        val nm = appLabel(pk)
        labelViews[pk]?.forEach { it.text = nm }
    }

    private fun fillGrid(list: LinearLayout, pkgs: List<String>, favs: Set<String>) {
        val wpx = minOf(dp(720), resources.displayMetrics.widthPixels) - dp(32)
        val cols = (wpx / dp(84)).coerceIn(3, 8)
        var i = 0
        while (i < pkgs.size) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for (k in 0 until cols) {
                val lp = LinearLayout.LayoutParams(0, WRAP, 1f)
                lp.setMargins(dp(3), dp(3), dp(3), dp(3))
                if (i + k < pkgs.size) {
                    val pk = pkgs[i + k]
                    row.addView(appTile(pk, favs.contains(pk), { launchApp(pk) }, { appMenu(pk) }), lp)
                } else {
                    row.addView(View(this), lp)
                }
            }
            list.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            i += cols
        }
    }

    private fun setIconStatus(s: String) {
        val t = iconStatus ?: return
        t.text = s
        t.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Saved on the phone, so lists show at once the next time. */
    private fun cache() = getSharedPreferences("cache", MODE_PRIVATE)

    private fun loadIcons(pkgs: List<String>) {
        iconFail.addAll(cache().getStringSet("iconfail", emptySet()) ?: emptySet())
        if (!adb.isConnected) return
        val gen = ++iconGen
        val todo = ArrayDeque<String>()
        for (p in pkgs) if (!AppIcons.has(this, p) && !iconFail.contains(p)) todo.add(p)
        val total = todo.size
        if (total == 0) {
            setIconStatus("")
            return
        }
        iconStep(gen, todo, total)
    }

    private fun iconStep(gen: Int, todo: ArrayDeque<String>, total: Int) {
        if (gen != iconGen) return
        val pk = todo.removeFirstOrNull()
        if (pk == null) {
            setIconStatus("")
            if (screen == 1 && tab == 1 && !inFiles) appsRefill?.invoke()
            return
        }
        setIconStatus("Loading icons " + (total - todo.size) + " of " + total + "...")
        bg.execute {
            var ok = false
            var dropped = false
            try {
                ok = fetchIcon(pk, MAX_APK) { gen != iconGen }
            } catch (e: java.io.IOException) {
                dropped = true
            } catch (e: Exception) {
            }
            if (!ok && !dropped) {
                iconFail.add(pk)
                cache().edit().putStringSet("iconfail", HashSet(iconFail)).apply()
            }
            val ok2 = ok
            ui.post {
                if (gen == iconGen) {
                    if (ok2) applyIcon(pk)
                    iconStep(gen, todo, total)
                }
            }
        }
    }

    /** Runs on the worker thread. Copies the app's APK from the TV, reads icon and name, deletes the copy. */
    private fun fetchIcon(pk: String, max: Long = MAX_APK, stop: () -> Boolean = { false }): Boolean {
        if (stop()) throw java.io.IOException("Cancelled")
        var path = appPaths[pk]
        if (path == null) {
            path = adb.shell("pm path $pk", 15000).lines()
                .firstOrNull { it.trim().startsWith("package:") }
                ?.trim()?.removePrefix("package:")
        }
        if (path.isNullOrEmpty()) return false
        val f = File(cacheDir, "icon-tmp.apk")
        if (!adb.pull(path, f, max, stop)) {
            f.delete()
            return false
        }
        val ok = AppIcons.extract(this, f, pk)
        f.delete()
        return ok
    }

    private fun buildApps(c: LinearLayout) {
        val card = Ui.card(this)
        card.addView(Ui.label(this, "Apps on the TV", 18f, Ui.TEXT, true))
        card.addView(Ui.label(this, "Tap an app to open it. Long-press for more, or to add it to favourites.", 13f, Ui.SUB))
        val fe = Ui.edit(this, "Filter by name", appFilter, false)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL

        fun fill() {
            list.removeAllViews()
            iconViews.clear()
            labelViews.clear()
            appFilter = fe.text.toString().trim()
            val favs = Prefs.favApps(this)
            val src = if (appSystem == 2) favs else appPkgs
            val f = src.filter {
                appFilter.isEmpty() || it.contains(appFilter, true) || appLabel(it).contains(appFilter, true)
            }.sortedBy { appLabel(it).lowercase() }
            if (src.isEmpty()) {
                list.addView(
                    Ui.label(
                        this,
                        if (appSystem == 2) "No favourites yet. Long-press an app and choose Add to favourites." else "Press Load apps.",
                        14f, Ui.SUB
                    )
                )
            }
            fillGrid(list, f.take(240), favs.toSet())
            if (f.size > 240) list.addView(Ui.label(this, "More apps match. Narrow the filter.", 13f, Ui.SUB))
        }
        appsRefill = { fill() }

        val chips = Ui.Chips(this, listOf("User apps", "System apps", "Favourites"), appSystem, 14f) { i ->
            appSystem = i
            if (i == 2) {
                fill()
                loadIcons(Prefs.favApps(this))
            } else {
                appPkgs = (cache().getString("apps$i", "") ?: "").split("\n").filter { it.isNotEmpty() }
                fill()
                loadApps(appPkgs.isNotEmpty()) {
                    fill()
                    if (appSystem == 0) loadIcons(appPkgs)
                }
            }
        }
        card.addView(chips.row, Ui.lp(this, 8))
        card.addView(fe, Ui.lp(this, 8))
        fe.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                fill()
            }

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(Ui.button(this, "Load apps", true) {
            loadApps {
                fill()
                if (appSystem == 0) loadIcons(appPkgs)
            }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        val flp = LinearLayout.LayoutParams(0, WRAP, 1f)
        flp.leftMargin = Ui.dp(this, 8)
        row.addView(Ui.button(this, "Refresh icons", false) {
            AppIcons.clear(this)
            iconFail.clear()
            cache().edit().remove("iconfail").apply()
            fill()
            loadIcons(if (appSystem == 2) Prefs.favApps(this) else appPkgs)
        }, flp)
        card.addView(row, Ui.lp(this, 8))
        val ist = Ui.label(this, "", 13f, Ui.SUB)
        ist.visibility = View.GONE
        iconStatus = ist
        card.addView(ist, Ui.lp(this, 8))
        c.addView(card, Ui.lp(this, 0))
        c.addView(list, Ui.lp(this, 12))

        var saved = false
        if (appSystem != 2 && appPkgs.isEmpty()) {
            appPkgs = (cache().getString("apps$appSystem", "") ?: "").split("\n").filter { it.isNotEmpty() }
            saved = appPkgs.isNotEmpty()
        }
        if (appSystem != 2 && (saved || appPkgs.isEmpty()) && adb.isConnected) {
            fill()
            loadApps(saved) {
                fill()
                if (appSystem == 0) loadIcons(appPkgs)
            }
        } else {
            fill()
            if (appSystem == 2) loadIcons(Prefs.favApps(this)) else if (appSystem == 0) loadIcons(appPkgs)
        }
    }

    private fun loadApps(quiet: Boolean = false, done: () -> Unit) {
        val flag = if (appSystem == 1) "-s" else "-3"
        val d = if (quiet) null else busyDialog("Loading apps...")
        val key = "apps$appSystem"
        bg.execute {
            val res = ArrayList<String>()
            val paths = HashMap<String, String>()
            var err = ""
            try {
                val raw = adb.shell("pm list packages -f $flag", 30000)
                for (l in raw.lines()) {
                    val t = l.trim().removePrefix("package:")
                    val ix = t.lastIndexOf('=')
                    if (ix > 0) {
                        val pk = t.substring(ix + 1)
                        if (pk.isNotEmpty() && !pk.contains(" ")) {
                            res.add(pk)
                            paths[pk] = t.substring(0, ix)
                        }
                    }
                }
                res.sort()
            } catch (e: Exception) {
                err = friendly(e)
            }
            val e2 = err
            ui.post {
                d?.dismiss()
                updateStat()
                if (e2.isNotEmpty()) {
                    if (!quiet) showText("Apps", "ERROR: $e2")
                } else if (key == "apps$appSystem") {
                    cache().edit().putString(key, res.joinToString("\n")).apply()
                    appPkgs = res
                    appPaths = appPaths + paths
                    done()
                }
            }
        }
    }

    private fun appMenu(pk: String) {
        val isFav = Prefs.favApps(this).contains(pk)
        val items = arrayOf(
            "Open", if (isFav) "Remove from favourites" else "Add to favourites",
            "Force stop", "Clear data", "Disable", "Uninstall", "Copy package name"
        )
        Ui.builder(this).setTitle(appLabel(pk) + "\n" + pk).setItems(items) { _, w ->
            when (w) {
                0 -> launchApp(pk)
                1 -> {
                    val cur = Prefs.favApps(this)
                    if (isFav) {
                        Prefs.setFavApps(this, cur.filter { it != pk })
                        toast("Removed from favourites")
                    } else {
                        Prefs.setFavApps(this, cur + pk)
                        toast("Added to favourites")
                    }
                    if (tab == 1 && !inFiles) appsRefill?.invoke()
                }
                2 -> runShell("Force stop", "am force-stop $pk", 15000, true, null)
                3 -> confirm("Clear all data of $pk?") { runShell("Clear data", "pm clear $pk", 30000, true, null) }
                4 -> confirm("Disable $pk?") { runShell("Disable", "pm disable-user --user 0 $pk", 15000, true, null) }
                5 -> confirm("Uninstall $pk?") { runShell("Uninstall", "pm uninstall $pk", 60000, true, null) }
                else -> copyText(pk)
            }
        }.show()
    }

    // ------------------------------------------------------------ Shell tab

    private fun buildShell(c: LinearLayout) {
        preloadCard(c)
        val card = Ui.card(this)
        card.addView(Ui.label(this, "Shell", 18f, Ui.TEXT, true))
        card.addView(Ui.label(this, "Type or paste a command. No 'adb shell' needed.", 13f, Ui.SUB))
        card.addView(Ui.button(this, "Crash log (see and share TV errors)", false) { CrashLog.show(this, adb) }, Ui.lp(this, 10))
        val et = Ui.edit(this, "command", shellCmd, false)
        card.addView(et, Ui.lp(this, 8))

        val favBox = LinearLayout(this)
        favBox.orientation = LinearLayout.VERTICAL

        fun fillFavs() {
            favBox.removeAllViews()
            val favs = Prefs.favs(this)
            if (favs.isEmpty()) favBox.addView(Ui.label(this, "No saved commands yet. Press Save.", 13f, Ui.SUB))
            for (f in favs) {
                val b = Ui.button(this, f, false) { et.setText(f) }
                b.textSize = 12f
                b.typeface = Typeface.MONOSPACE
                b.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                b.setOnLongClickListener {
                    confirm("Remove this saved command?") {
                        Prefs.setFavs(this, Prefs.favs(this).filter { x -> x != f })
                        fillFavs()
                    }
                    true
                }
                favBox.addView(b, Ui.lp(this, 6))
            }
        }

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(Ui.button(this, "Run", true) {
            val cmd = cleanCmd(et.text.toString())
            if (cmd.isNotEmpty()) {
                shellCmd = cmd
                runInShell(cmd)
            }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        val l2 = LinearLayout.LayoutParams(0, WRAP, 1f)
        l2.leftMargin = Ui.dp(this, 8)
        row.addView(Ui.button(this, "Save", false) {
            val cmd = cleanCmd(et.text.toString())
            if (cmd.isNotEmpty() && !Prefs.favs(this).contains(cmd)) {
                Prefs.setFavs(this, Prefs.favs(this) + cmd)
                fillFavs()
            }
        }, l2)
        val l3 = LinearLayout.LayoutParams(0, WRAP, 1f)
        l3.leftMargin = Ui.dp(this, 8)
        row.addView(Ui.button(this, "Clear", false) {
            shellOut = ""
            outTv?.text = "Output appears here."
        }, l3)
        card.addView(row, Ui.lp(this, 10))
        c.addView(card, Ui.lp(this, 16))

        val oc = Ui.card(this)
        val o = Ui.label(this, if (shellOut.isEmpty()) "Output appears here." else shellOut, 12f, Ui.TEXT)
        o.typeface = Typeface.MONOSPACE
        o.setTextIsSelectable(true)
        outTv = o
        oc.addView(o)
        c.addView(oc, Ui.lp(this, 16))

        val fc = Ui.card(this)
        fc.addView(Ui.label(this, "Saved commands", 18f, Ui.TEXT, true))
        fc.addView(Ui.label(this, "Tap to fill the box. Long-press to remove.", 13f, Ui.SUB))
        fc.addView(favBox, Ui.lp(this, 8))
        c.addView(fc, Ui.lp(this, 16))
        fillFavs()
    }

    private fun runInShell(cmd: String) {
        shellOut += "$ $cmd\n"
        outTv?.text = shellOut
        bg.execute {
            var o = ""
            try {
                o = adb.shell(cmd, 60000)
            } catch (e: Exception) {
                o = "ERROR: " + friendly(e)
            }
            val o2 = o
            ui.post {
                shellOut += o2.trimEnd() + "\n\n"
                if (shellOut.length > 20000) shellOut = shellOut.takeLast(20000)
                outTv?.text = shellOut
                updateStat()
            }
        }
    }

    // ------------------------------------------------------------ Info tab

    private val liveCmd = "echo \"cpu1=\$(head -1 /proc/stat)\"; sleep 0.5; echo \"cpu2=\$(head -1 /proc/stat)\"; " +
        "echo \"memtotal=\$(grep MemTotal /proc/meminfo | tr -s ' ' | cut -d' ' -f2)\"; " +
        "echo \"memavail=\$(grep MemAvailable /proc/meminfo | tr -s ' ' | cut -d' ' -f2)\"; " +
        "echo \"uptime=\$(cut -d' ' -f1 /proc/uptime)\"; "

    private val infoCmd = "echo \"model=\$(getprop ro.product.model)\"; " +
        "echo \"brand=\$(getprop ro.product.brand)\"; " +
        "echo \"manufacturer=\$(getprop ro.product.manufacturer)\"; " +
        "echo \"device=\$(getprop ro.product.device)\"; " +
        "echo \"board=\$(getprop ro.board.platform)\"; " +
        "echo \"hw=\$(getprop ro.hardware)\"; " +
        "echo \"android=\$(getprop ro.build.version.release)\"; " +
        "echo \"sdk=\$(getprop ro.build.version.sdk)\"; " +
        "echo \"patch=\$(getprop ro.build.version.security_patch)\"; " +
        "echo \"build=\$(getprop ro.build.display.id)\"; " +
        "echo \"abi=\$(getprop ro.product.cpu.abi)\"; " +
        "echo \"serial=\$(getprop ro.serialno)\"; " +
        "echo \"tz=\$(getprop persist.sys.timezone)\"; " +
        "echo \"kernel=\$(uname -r)\"; " +
        "echo \"cores=\$(grep -c ^processor /proc/cpuinfo)\"; " +
        "echo \"size=\$(wm size | tail -n 1)\"; " +
        "echo \"density=\$(wm density | tail -n 1)\"; " +
        "echo \"storage=\$(df -k /data | tail -n +2 | tr '\\n' ' ')\"; " +
        "ip -o -f inet addr show | grep -v ' lo ' | while read l; do echo \"net=\$l\"; done; " +
        "echo \"mac=\$(cat /sys/class/net/wlan0/address 2>/dev/null)\"; " +
        "echo \"mac2=\$(cat /sys/class/net/eth0/address 2>/dev/null)\"; " +
        "echo \"wifi=\$(dumpsys wifi | grep -m1 mWifiInfo)\"; " +
        "dumpsys battery 2>/dev/null | grep -E '^ +(level|temperature|powered)' | while read l; do echo \"bat=\$l\"; done; " +
        liveCmd

    private fun parseInfo(raw: String, full: Boolean) {
        val nets = ArrayList<String>()
        val bats = ArrayList<String>()
        for (line in raw.lines()) {
            val t = line.trim()
            val ix = t.indexOf('=')
            if (ix <= 0) continue
            val k = t.substring(0, ix)
            val v = t.substring(ix + 1).trim()
            when (k) {
                "net" -> nets.add(v)
                "bat" -> bats.add(v)
                else -> infoMap[k] = v
            }
        }
        if (full) {
            infoNets = nets
            infoBats = bats
        }
    }

    private fun gb(kb: Long): String = String.format(java.util.Locale.US, "%.2f GB", kb / 1048576.0)

    private fun cpuPct(a: String?, b: String?): Float? {
        if (a == null || b == null) return null
        val x = a.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        val y = b.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (x.size < 5 || y.size < 5) return null
        val dt = y.take(8).sum() - x.take(8).sum()
        if (dt <= 0) return null
        val di = (y[3] + y[4]) - (x[3] + x[4])
        return (1f - di.toFloat() / dt.toFloat()).coerceIn(0f, 1f)
    }

    private fun uptimeText(s: String?): String {
        val t = s?.toDoubleOrNull()?.toLong() ?: return "Unknown"
        return (t / 86400).toString() + "d " + (t % 86400 / 3600) + "h " + (t % 3600 / 60) + "m " + (t % 60) + "s"
    }

    private fun applyLive() {
        val m = infoMap
        val tot = m["memtotal"]?.toLongOrNull()
        val av = m["memavail"]?.toLongOrNull()
        if (tot != null && av != null && tot > 0) {
            ramT?.text = "Used " + gb(tot - av) + " from " + gb(tot)
            ramM?.frac = (tot - av).toFloat() / tot.toFloat()
        }
        val cp = cpuPct(m["cpu1"], m["cpu2"])
        if (cp != null) {
            cpuT?.text = Math.round(cp * 100).toString() + "%"
            cpuM?.frac = cp
        } else {
            cpuT?.text = "Not available"
        }
        upT?.text = uptimeText(m["uptime"])
    }

    private fun startLive() {
        val gen = ++infoGen
        ui.postDelayed({ liveTick(gen) }, 3000)
    }

    private fun liveTick(gen: Int) {
        if (gen != infoGen || screen != 1 || tab != 3 || inFiles) return
        if (!adb.isConnected) {
            ui.postDelayed({ liveTick(gen) }, 3000)
            return
        }
        bg.execute {
            var raw = ""
            try {
                raw = adb.shell(liveCmd, 15000)
            } catch (e: Exception) {
            }
            val r2 = raw
            ui.post {
                if (gen == infoGen) {
                    if (r2.isNotBlank()) {
                        parseInfo(r2, false)
                        applyLive()
                    }
                    ui.postDelayed({ liveTick(gen) }, 2500)
                }
            }
        }
    }

    private fun kvCard(title: String, rows: List<Pair<String, String?>>): LinearLayout? {
        val shown = rows.filter { !it.second.isNullOrBlank() }
        if (shown.isEmpty()) return null
        val card = Ui.card(this)
        card.addView(Ui.label(this, title, 18f, Ui.TEXT, true))
        for (r in shown) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.addView(Ui.label(this, r.first, 13f, Ui.SUB), LinearLayout.LayoutParams(0, WRAP, 0.4f))
            val v = Ui.label(this, r.second ?: "", 14f, Ui.TEXT)
            v.setTextIsSelectable(true)
            row.addView(v, LinearLayout.LayoutParams(0, WRAP, 0.6f))
            card.addView(row, Ui.lp(this, 8))
        }
        return card
    }

    private fun meterCard(title: String): Triple<LinearLayout, TextView, Ui.Meter> {
        val card = Ui.card(this)
        card.addView(Ui.label(this, title, 18f, Ui.TEXT, true))
        val m = Ui.Meter(this)
        card.addView(m, LinearLayout.LayoutParams(MATCH, dp(10)).also { it.topMargin = dp(10) })
        val t = Ui.label(this, "...", 15f, Ui.TEXT)
        card.addView(t, Ui.lp(this, 8))
        return Triple(card, t, m)
    }

    private fun renderInfo() {
        val box = infoBox ?: return
        box.removeAllViews()
        val m = infoMap
        if (m.isEmpty()) {
            box.addView(Ui.label(this, if (adb.isConnected) "Loading..." else "Connect to a TV to see its details.", 14f, Ui.SUB))
            return
        }
        val hc = Ui.card(this)
        val hr = LinearLayout(this)
        hr.orientation = LinearLayout.HORIZONTAL
        hr.gravity = Gravity.CENTER_VERTICAL
        hr.addView(IconView(this, Ic.TV, Ui.ACCENT), LinearLayout.LayoutParams(dp(46), dp(46)))
        val ht = LinearLayout(this)
        ht.orientation = LinearLayout.VERTICAL
        ht.addView(Ui.label(this, m["model"] ?: "TV", 20f, Ui.TEXT, true))
        ht.addView(Ui.label(this, (m["brand"] ?: "") + "  -  Android " + (m["android"] ?: "?"), 14f, Ui.SUB))
        val hp = LinearLayout.LayoutParams(0, WRAP, 1f)
        hp.leftMargin = dp(14)
        hr.addView(ht, hp)
        hc.addView(hr)
        box.addView(hc, Ui.lp(this, 0))

        val sm = meterCard("Storage")
        stT = sm.second
        stM = sm.third
        val toks = (m["storage"] ?: "").split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (toks.size >= 6) {
            val tot = toks[toks.size - 5].toLongOrNull()
            val used = toks[toks.size - 4].toLongOrNull()
            if (tot != null && used != null && tot > 0) {
                stT?.text = "Used " + gb(used) + " from " + gb(tot)
                stM?.frac = used.toFloat() / tot.toFloat()
            }
        }
        box.addView(sm.first, Ui.lp(this, 12))
        val cm = meterCard("CPU")
        cpuT = cm.second
        cpuM = cm.third
        box.addView(cm.first, Ui.lp(this, 12))
        val rm = meterCard("RAM")
        ramT = rm.second
        ramM = rm.third
        box.addView(rm.first, Ui.lp(this, 12))
        val uc = Ui.card(this)
        uc.addView(Ui.label(this, "Uptime", 18f, Ui.TEXT, true))
        val ut = Ui.label(this, "...", 15f, Ui.TEXT)
        upT = ut
        uc.addView(ut, Ui.lp(this, 6))
        box.addView(uc, Ui.lp(this, 12))
        applyLive()

        val dm = Regex("(\\d+x\\d+)").findAll(m["size"] ?: "").lastOrNull()?.value
        val dn = Regex("(\\d+)").findAll(m["density"] ?: "").lastOrNull()?.value
        val hw = kvCard(
            "Hardware",
            listOf(
                "Brand" to m["brand"], "Manufacturer" to m["manufacturer"], "Model" to m["model"],
                "Device" to m["device"], "Platform" to m["board"], "Hardware" to m["hw"],
                "CPU ABI" to m["abi"], "CPU cores" to m["cores"],
                "Display" to (if (dm != null) dm + (if (dn != null) "  at $dn dpi" else "") else null),
                "Serial" to m["serial"]
            )
        )
        if (hw != null) box.addView(hw, Ui.lp(this, 12))
        val sw = kvCard(
            "Software",
            listOf(
                "Android" to m["android"], "API level" to m["sdk"], "Security patch" to m["patch"],
                "Build" to m["build"], "Kernel" to m["kernel"], "Time zone" to m["tz"]
            )
        )
        if (sw != null) box.addView(sw, Ui.lp(this, 12))

        val nr = ArrayList<Pair<String, String?>>()
        for (n in infoNets) {
            val mt = Regex("(\\S+)\\s+inet\\s+(\\d+\\.\\d+\\.\\d+\\.\\d+)").find(n)
            if (mt != null) nr.add(mt.groupValues[1] to mt.groupValues[2])
        }
        val wf = m["wifi"] ?: ""
        nr.add("Wi-Fi name" to Regex("(?<![A-Za-z])SSID: \"?([^\",]*)").find(wf)?.groupValues?.get(1))
        nr.add("Signal" to Regex("RSSI: (-?\\d+)").find(wf)?.groupValues?.get(1)?.let { "$it dBm" })
        nr.add("Link speed" to Regex("Link speed: (\\d+)").find(wf)?.groupValues?.get(1)?.let { "$it Mbps" })
        nr.add("Frequency" to Regex("Frequency: (\\d+)").find(wf)?.groupValues?.get(1)?.let { "$it MHz" })
        nr.add("Wi-Fi MAC" to m["mac"])
        nr.add("Ethernet MAC" to m["mac2"])
        val nc = kvCard("Network", nr)
        if (nc != null) box.addView(nc, Ui.lp(this, 12))

        val br = ArrayList<Pair<String, String?>>()
        for (b in infoBats) {
            val ix = b.indexOf(':')
            if (ix <= 0) continue
            val k = b.substring(0, ix).trim()
            val v = b.substring(ix + 1).trim()
            if (k == "level") br.add("Level" to "$v%")
            if (k == "temperature") br.add("Temperature" to ((v.toIntOrNull() ?: 0) / 10.0).toString() + " C")
            if (k == "powered") br.add("Powered" to v)
        }
        val bc = kvCard("Battery", br)
        if (bc != null) box.addView(bc, Ui.lp(this, 12))
    }

    private fun buildInfo(c: LinearLayout) {
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        val tv = Ui.label(this, if (adb.isConnected) "Loading..." else "Connect first.", 13f, Ui.SUB)
        top.addView(tv, LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(Ui.iconBtn(this, Ic.REFRESH, false, 0) { fetchInfo(tv) }, LinearLayout.LayoutParams(dp(40), dp(40)))
        c.addView(top, Ui.lp(this, 0))
        val ib = LinearLayout(this)
        ib.orientation = LinearLayout.VERTICAL
        infoBox = ib
        c.addView(ib, Ui.lp(this, 10))
        renderInfo()
        if (adb.isConnected) fetchInfo(tv)

        updateCard(c)

        val hc = Ui.card(this)
        hc.addView(Ui.label(this, "How to connect", 18f, Ui.TEXT, true))
        hc.addView(
            Ui.label(
                this,
                "1. Phone and TV on the same Wi-Fi.\n" +
                    "2. TV: Settings > Developer options > turn on USB debugging and network ADB (port 5555) if the box has it.\n" +
                    "3. Tools: press Scan Wi-Fi (or type the TV IP), then Connect. Accept the request on the TV (tick Always allow). The TV is saved for next time.\n" +
                    "4. Shell tab: press Send all to TV to run the TV Cursor setup.\n\n" +
                    "Android 11+ Wireless debugging needs pairing, which this app does not do. If Connect fails, use Copy all and paste the lines into your ADB shell app on the TV.",
                14f, Ui.SUB
            ),
            Ui.lp(this, 8)
        )
        c.addView(hc, Ui.lp(this, 16))

        c.addView(Ui.label(this, "Theme, remote and mode options are in Settings (top right menu).", 13f, Ui.SUB), Ui.lp(this, 16))
        c.addView(creditLabel(), Ui.lp(this, 16))
    }

    private fun updateCard(c: LinearLayout) {
        val ucard = Ui.card(this)
        ucard.addView(Ui.label(this, "Updates", 18f, Ui.TEXT, true))
        ucard.addView(Ui.label(this, "Version " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.BUILD_NUM + ")", 14f, Ui.SUB))
        val msg = Ui.label(this, "", 14f, Ui.TEXT)
        ucard.addView(msg, Ui.lp(this, 6))
        val inst = Ui.button(this, "Download and install", true) {
            val info = pendingUpd
            if (info != null) {
                up.download(info, { got, total, sp ->
                    val pc = if (total > 0) (got * 100 / total).toString() + "%" else ""
                    msg.text = Updater.mb(got) + " of " + Updater.mb(total) + " " + pc +
                        " (" + String.format("%.1f", sp / 1048576.0) + " MB/s)"
                }, { f, e ->
                    if (f == null) {
                        msg.text = e ?: "Download failed."
                    } else {
                        msg.text = up.install() ?: "Opening the installer..."
                    }
                })
            }
        }
        inst.visibility = if (pendingUpd != null) View.VISIBLE else View.GONE
        if (pendingUpd != null) msg.text = "New version: " + pendingUpd!!.tag
        val chk = Ui.button(this, "Check for update", false) {
            msg.text = "Checking..."
            up.check { info, err ->
                if (err != null) {
                    msg.text = err
                } else if (info == null) {
                    msg.text = "You have the latest version."
                } else {
                    pendingUpd = info
                    msg.text = "New version: " + info.tag + " (" + Updater.mb(info.size) + ")"
                    inst.visibility = View.VISIBLE
                }
            }
        }
        ucard.addView(chk, Ui.lp(this, 10))
        ucard.addView(inst, Ui.lp(this, 8))
        ucard.addView(
            Ui.toggle(this, "Check when the app opens", "Looks for a new version on GitHub.", Prefs.autoUpdate(this)) {
                Prefs.setAutoUpdate(this, it)
            },
            Ui.lp(this, 10)
        )
        c.addView(ucard, Ui.lp(this, 16))
    }

    private fun creditLabel(): TextView {
        val t = Ui.label(this, "Created by Siva", 13f, Ui.SUB, true)
        t.gravity = Gravity.CENTER
        return t
    }

    private fun fetchInfo(tv: TextView) {
        tv.text = "Loading..."
        bg.execute {
            var res = ""
            var err = ""
            try {
                res = adb.shell(infoCmd, 30000)
            } catch (e: Exception) {
                err = friendly(e)
            }
            val r2 = res
            val e2 = err
            ui.post {
                updateStat()
                if (e2.isNotEmpty()) {
                    tv.text = "ERROR: $e2"
                } else {
                    infoMap.clear()
                    parseInfo(r2, true)
                    tv.text = "Live: updates every few seconds"
                    if (tab == 3 && screen == 1 && !inFiles) {
                        renderInfo()
                        startLive()
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ Remote

    private fun btDialog() {
        BtRemote.start(this)
        if (!BtRemote.allowed(this)) return
        val list = BtRemote.paired(this)
        val names = list.map { it.name ?: it.address } + "Pair a new TV (make phone visible)"
        Ui.builder(this)
            .setTitle("Choose your TV")
            .setItems(names.toTypedArray()) { _, i ->
                if (i < list.size) {
                    BtRemote.connect(list[i])
                } else {
                    toast("On the TV open Remotes & accessories, choose Pair, then pick this phone.")
                    startActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun key(code: Int) {
        keys(listOf(code), false)
    }

    private fun keys(codes: List<Int>, droppable: Boolean) {
        if (codes.isEmpty()) return
        if (BtRemote.on(this)) {
            BtRemote.keys(this, codes, droppable)
            return
        }
        if (droppable && keyBusy.get()) return
        keyBusy.set(true)
        bg.execute {
            var err = ""
            try {
                err = inputError(adb.shell("input keyevent " + codes.joinToString(" "), 8000))
            } catch (e: Exception) {
                err = friendly(e)
            }
            keyBusy.set(false)
            val e2 = err
            if (e2.isNotEmpty()) {
                ui.post {
                    toast(e2)
                    updateStat()
                }
            }
        }
    }

    /** "input" prints nothing when it works, so any output is the TV saying why it did not. */
    private fun inputError(out: String): String {
        val t = out.trim()
        if (t.isEmpty()) return ""
        if (t.contains("INJECT_EVENTS")) {
            return "The TV blocks remote input. In its Developer options, turn on USB debugging (Security settings), then restart the TV."
        }
        return "TV: " + t.lineSequence().take(3).joinToString(" ").take(200)
    }

    private fun touchCmd(cmd: String, after: () -> Unit) {
        val src = if (Prefs.touchSrc(this) == 1) "mouse" else "touchscreen"
        bg.execute {
            var err = ""
            try {
                err = inputError(adb.shell("input $src $cmd", 8000))
            } catch (e: Exception) {
                err = friendly(e)
            }
            val e2 = err
            ui.post {
                if (e2.isNotEmpty()) {
                    toast(e2)
                    updateStat()
                } else {
                    after()
                }
            }
        }
    }

    private fun rkey(title: String, code: Int): Button {
        val b = Ui.button(this, title, false) { key(code) }
        b.textSize = 15f
        return b
    }

    private fun rrow(parent: LinearLayout, vararg bs: Button) {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        for ((i, b) in bs.withIndex()) {
            val lp = LinearLayout.LayoutParams(0, WRAP, 1f)
            if (i > 0) lp.leftMargin = Ui.dp(this, 6)
            r.addView(b, lp)
        }
        parent.addView(r, Ui.lp(this, 6))
    }

    private fun showRemote() {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setCanceledOnTouchOutside(true)
        val sheet = LinearLayout(this)
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(dp(16), dp(10), dp(16), dp(16))
        val g = GradientDrawable()
        g.setColor(Ui.CARD)
        val rr = dp(24).toFloat()
        g.cornerRadii = floatArrayOf(rr, rr, rr, rr, 0f, 0f, 0f, 0f)
        sheet.background = g

        val hd = View(this)
        hd.background = Ui.shape(this, Ui.OFF, 3, 0, 0)
        val hlp = LinearLayout.LayoutParams(dp(44), dp(5))
        hlp.gravity = Gravity.CENTER_HORIZONTAL
        hlp.bottomMargin = dp(12)
        sheet.addView(hd, hlp)

        val bt = BtRemote.on(this)
        if (android.os.Build.VERSION.SDK_INT >= 28 && !isTvMode()) {
            val link = LinearLayout(this)
            for (b in listOf(false, true)) {
                val tab = Ui.button(this, if (b) "Bluetooth" else "Wi-Fi", b == bt) {
                    if (b != bt) {
                        BtRemote.setOn(this, b)
                        dlg.dismiss()
                        showRemote()
                    }
                }
                val lp = LinearLayout.LayoutParams(0, dp(44), 1f)
                if (b) lp.leftMargin = dp(8)
                link.addView(tab, lp)
            }
            sheet.addView(link, Ui.lp(this, 0))
        }
        if (bt) {
            val st = Ui.label(this, BtRemote.status(this), 13f, Ui.SUB)
            st.gravity = Gravity.CENTER
            st.isClickable = true
            st.isFocusable = true
            st.background = Ui.focusBg(this, Ui.CARD)
            st.setOnClickListener { btDialog() }
            sheet.addView(st, LinearLayout.LayoutParams(MATCH, dp(44)))
            sheet.addView(Ui.button(this, "Connect TV", true) { btDialog() }, Ui.lp(this, 4))
            BtRemote.onChange = { st.text = BtRemote.status(this) }
            sheet.viewTreeObserver.addOnWindowFocusChangeListener { f -> if (f) BtRemote.start(this) }
            dlg.setOnDismissListener { BtRemote.onChange = null }
            BtRemote.start(this)
        }

        fun rowOf(h: Int, vararg vs: View): LinearLayout {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            for ((i, v) in vs.withIndex()) {
                val lp = LinearLayout.LayoutParams(0, dp(h), 1f)
                if (i > 0) lp.leftMargin = dp(8)
                r.addView(v, lp)
            }
            return r
        }

        sheet.addView(
            rowOf(
                54,
                Ui.iconBtn(this, Ic.PREV, false, 0) { key(88) },
                Ui.iconBtn(this, Ic.PLAYPAUSE, false, 0) { key(85) },
                Ui.iconBtn(this, Ic.NEXT, false, 0) { key(87) },
                Ui.iconBtn(this, Ic.POWER, false, Color.rgb(235, 60, 60)) { key(26) }
            ),
            Ui.lp(this, 0)
        )
        sheet.addView(
            rowOf(
                54,
                Ui.iconBtn(this, Ic.VOLDN, false, 0) { key(25) },
                Ui.iconBtn(this, Ic.MUTE, false, 0) { key(164) },
                Ui.iconBtn(this, Ic.VOLUP, false, 0) { key(24) }
            ),
            Ui.lp(this, 8)
        )

        val modeRow = LinearLayout(this)
        modeRow.orientation = LinearLayout.HORIZONTAL
        sheet.addView(modeRow, Ui.lp(this, 12))

        val side = minOf(dp(290), resources.displayMetrics.widthPixels - dp(64))
        val holder = FrameLayout(this)
        val center = LinearLayout(this)
        center.orientation = LinearLayout.VERTICAL
        center.addView(holder, LinearLayout.LayoutParams(MATCH, side))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        val info = Ui.label(this, "", 12f, Ui.SUB)
        var svRef: ScreenView? = null
        var cvRef: CursorView? = null

        fun fetchScreen() {
            val v = svRef ?: return
            info.text = "Loading..."
            bg.execute {
                var bm: Bitmap? = null
                var w = 0
                var h = 0
                var err = ""
                try {
                    if (tvW == 0) {
                        val o = adb.shell("wm size", 8000)
                        val m = Regex("(\\d+)x(\\d+)").findAll(o).lastOrNull()
                        if (m != null) {
                            tvW = m.groupValues[1].toInt()
                            tvH = m.groupValues[2].toInt()
                        }
                    }
                    val png = adb.exec("screencap -p", 30000)
                    if (png.size < 100 || png[0] != 0x89.toByte()) throw IOException("The TV did not return a picture")
                    val o1 = BitmapFactory.Options()
                    o1.inJustDecodeBounds = true
                    BitmapFactory.decodeByteArray(png, 0, png.size, o1)
                    w = o1.outWidth
                    h = o1.outHeight
                    val o2 = BitmapFactory.Options()
                    o2.inSampleSize = maxOf(1, w / 960)
                    bm = BitmapFactory.decodeByteArray(png, 0, png.size, o2)
                } catch (e: Exception) {
                    err = friendly(e)
                }
                val b2 = bm
                val e2 = err
                val w2 = w
                val h2 = h
                ui.post {
                    if (e2.isNotEmpty()) {
                        info.text = e2.take(90)
                        updateStat()
                    } else {
                        if (w2 > 0 && h2 > 0) {
                            tvW = w2
                            tvH = h2
                        }
                        v.setShot(b2, tvW, tvH)
                        cvRef?.setShot(b2, tvW, tvH)
                        info.text = tvW.toString() + " x " + tvH
                    }
                }
            }
        }

        fun live() {
            if (Prefs.live(this)) ui.postDelayed({ fetchScreen() }, 700)
        }

        val sView = ScreenView(
            this,
            { x, y -> touchCmd("tap $x $y") { live() } },
            { x1, y1, x2, y2, ms -> touchCmd("swipe $x1 $y1 $x2 $y2 $ms") { live() } },
            { x, y -> touchCmd("swipe $x $y $x $y 800") { live() } }
        )
        svRef = sView
        if (tvW > 0) sView.setShot(null, tvW, tvH)
        val cView = CursorView(
            this,
            { x, y -> touchCmd("tap $x $y") { live() } },
            { x1, y1, x2, y2, ms -> touchCmd("swipe $x1 $y1 $x2 $y2 $ms") { live() } },
            { x, y -> touchCmd("swipe $x $y $x $y 800") { live() } }
        )
        cvRef = cView
        if (tvW > 0) cView.setShot(null, tvW, tvH)
        val scrollUp = Ui.iconBtn(this, Ic.UP, false, 0) {
            val x = cView.posX()
            val y = cView.posY()
            touchCmd("swipe $x $y $x " + (y + tvH / 3) + " 300") { live() }
        }
        val scrollDn = Ui.iconBtn(this, Ic.DOWN, false, 0) {
            val x = cView.posX()
            val y = cView.posY()
            touchCmd("swipe $x $y $x " + maxOf(0, y - tvH / 3) + " 300") { live() }
        }

        val liveBtn = Ui.button(this, "", false) { }
        fun styleLive() {
            val on = Prefs.live(this)
            liveBtn.text = if (on) "Live: on" else "Live: off"
            liveBtn.background = Ui.focusBg(this, if (on) Ui.ACCENT else Ui.ITEM)
            liveBtn.setTextColor(if (on) Ui.ONACC else Ui.TEXT)
        }
        liveBtn.textSize = 12f
        liveBtn.minHeight = 0
        liveBtn.minimumHeight = 0
        liveBtn.minWidth = 0
        liveBtn.minimumWidth = 0
        liveBtn.setPadding(dp(12), dp(6), dp(12), dp(6))
        liveBtn.setOnClickListener {
            Prefs.setLive(this, !Prefs.live(this))
            styleLive()
            if (Prefs.live(this)) fetchScreen()
        }
        styleLive()
        bar.addView(Ui.iconBtn(this, Ic.REFRESH, false, 0) { fetchScreen() }, LinearLayout.LayoutParams(dp(44), dp(38)))
        val ip = LinearLayout.LayoutParams(0, WRAP, 1f)
        ip.leftMargin = dp(10)
        bar.addView(info, ip)
        val sl1 = LinearLayout.LayoutParams(dp(44), dp(38))
        sl1.rightMargin = dp(6)
        bar.addView(scrollUp, sl1)
        val sl2 = LinearLayout.LayoutParams(dp(44), dp(38))
        sl2.rightMargin = dp(8)
        bar.addView(scrollDn, sl2)
        bar.addView(liveBtn, LinearLayout.LayoutParams(WRAP, WRAP))
        val bp = LinearLayout.LayoutParams(MATCH, dp(38))
        bp.topMargin = dp(8)
        center.addView(bar, bp)
        sheet.addView(center, Ui.lp(this, 10))

        fun setMode(want: Int) {
            val i = if (bt && (want == 2 || want == 4)) 0 else want
            Prefs.setPadMode(this, i)
            holder.removeAllViews()
            when (i) {
                0 -> {
                    val dv = DpadView(this) { code, rep -> keys(listOf(code), rep) }
                    holder.addView(dv, FrameLayout.LayoutParams(side, side, Gravity.CENTER))
                }
                1 -> holder.addView(PadView(this) { l -> keys(l, false) }, FrameLayout.LayoutParams(MATCH, MATCH))
                2 -> {
                    (sView.parent as? ViewGroup)?.removeView(sView)
                    holder.addView(sView, FrameLayout.LayoutParams(MATCH, MATCH))
                    if (sView.bmp == null) fetchScreen()
                }
                3 -> if (bt) holder.addView(MousePad(this), FrameLayout.LayoutParams(MATCH, MATCH)) else {
                    (cView.parent as? ViewGroup)?.removeView(cView)
                    holder.addView(cView, FrameLayout.LayoutParams(MATCH, MATCH))
                    if (cView.bmp == null) fetchScreen()
                }
                4 -> holder.addView(appRemote(), FrameLayout.LayoutParams(MATCH, MATCH))
            }
            bar.visibility = if (!bt && (i == 2 || i == 3)) View.VISIBLE else View.INVISIBLE
            scrollUp.visibility = if (i == 3) View.VISIBLE else View.GONE
            scrollDn.visibility = if (i == 3) View.VISIBLE else View.GONE
            modeRow.removeAllViews()
            val kinds = intArrayOf(Ic.DPAD, Ic.PAD, Ic.SCREEN, Ic.CURSOR, Ic.STAR)
            for (k in if (bt) listOf(0, 1, 3) else listOf(0, 1, 2, 3, 4)) {
                val lp = LinearLayout.LayoutParams(0, dp(44), 1f)
                if (k > 0) lp.leftMargin = dp(8)
                modeRow.addView(Ui.iconBtn(this, kinds[k], k == i, 0) { setMode(k) }, lp)
            }
        }
        setMode(Prefs.padMode(this))

        sheet.addView(
            rowOf(
                52,
                Ui.iconBtn(this, Ic.KEYBOARD, false, 0) { textDialog() },
                Ui.iconBtn(this, Ic.SEARCH, false, 0) { key(84) },
                Ui.iconBtn(this, Ic.MENU, false, 0) { key(82) },
                Ui.iconBtn(this, Ic.HOME, false, 0) { key(3) },
                Ui.iconBtn(this, Ic.BACK, false, 0) { key(4) }
            ),
            Ui.lp(this, 10)
        )

        val sc = ScrollView(this)
        sc.addView(sheet)
        dlg.setContentView(sc)
        dlg.show()
        val w = dlg.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.BOTTOM)
            w.setLayout(minOf(dp(480), resources.displayMetrics.widthPixels), WRAP)
            w.setWindowAnimations(android.R.style.Animation_InputMethod)
        }
    }

    /** Remote that follows the app now open on the TV. */
    private fun appRemote(): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val name = Ui.label(this, "Detecting app...", 14f, Ui.SUB)
        name.gravity = Gravity.CENTER
        box.addView(name, LinearLayout.LayoutParams(MATCH, dp(24)))
        val row = LinearLayout(this)
        box.addView(row, LinearLayout.LayoutParams(MATCH, dp(48)))
        val area = Ui.label(this, "Swipe here\nTap to select", 15f, Ui.SUB)
        area.gravity = Gravity.CENTER
        area.background = Ui.shape(this, Ui.ITEM, 18, 0, 0)
        val ap = LinearLayout.LayoutParams(MATCH, 0, 1f)
        ap.topMargin = dp(8)
        box.addView(area, ap)

        var pkg = ""
        var touch = false

        fun open(url: String) {
            val target = pkg
            bg.execute {
                val res = try {
                    adb.shell("am start -a android.intent.action.VIEW -d '$url' $target", 8000)
                } catch (e: Exception) {
                    "Error: " + friendly(e)
                }
                if (res.contains("Error")) ui.post { toast(res.trim().take(200)) }
            }
        }

        fun buttons() {
            row.removeAllViews()
            fun add(t: String, run: () -> Unit) {
                val b = Ui.button(this, t, false) { run() }
                b.textSize = 12f
                b.minWidth = 0
                b.minimumWidth = 0
                b.setPadding(0, 0, 0, 0)
                val lp = LinearLayout.LayoutParams(0, MATCH, 1f)
                if (row.childCount > 0) lp.leftMargin = dp(6)
                row.addView(b, lp)
            }
            if (pkg == "com.instagram.android") {
                add("Home") { open("https://www.instagram.com/") }
                add("Search") { open("https://www.instagram.com/explore/") }
                add("Reels") { open("https://www.instagram.com/reels/") }
                add("Back") { key(4) }
            } else {
                add("Search") { key(84) }
                add("-10s") { key(89) }
                add("Play") { key(85) }
                add("+10s") { key(90) }
                add("Back") { key(4) }
            }
        }

        var sx = 0f
        var sy = 0f
        area.setOnTouchListener { v, e ->
            if (e.action == android.view.MotionEvent.ACTION_DOWN) {
                v.parent.requestDisallowInterceptTouchEvent(true)
                sx = e.x
                sy = e.y
            } else if (e.action == android.view.MotionEvent.ACTION_UP) {
                val dx = e.x - sx
                val dy = e.y - sy
                val tap = Math.abs(dx) < dp(24) && Math.abs(dy) < dp(24)
                val side = Math.abs(dx) > Math.abs(dy)
                if (touch && tvW > 0) {
                    val cx = tvW / 2
                    val cy = tvH / 2
                    val mx = if (!tap && side) (if (dx > 0) tvW / 4 else -tvW / 4) else 0
                    val my = if (!tap && !side) (if (dy > 0) tvH / 4 else -tvH / 4) else 0
                    touchCmd(if (tap) "tap $cx $cy" else "swipe ${cx - mx} ${cy - my} ${cx + mx} ${cy + my} 250") { }
                } else {
                    key(if (tap) 23 else if (side) (if (dx > 0) 22 else 21) else (if (dy > 0) 20 else 19))
                }
            }
            true
        }

        fun detect() {
            bg.execute {
                var found = ""
                try {
                    val o = adb.shell("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'", 8000)
                    found = Regex("([A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+)/").find(o)?.groupValues?.get(1) ?: ""
                    if (tvW == 0) {
                        val m = Regex("(\\d+)x(\\d+)").findAll(adb.shell("wm size", 8000)).lastOrNull()
                        if (m != null) {
                            tvW = m.groupValues[1].toInt()
                            tvH = m.groupValues[2].toInt()
                        }
                    }
                } catch (e: Exception) {
                }
                val f = found
                ui.post {
                    if (box.isAttachedToWindow) {
                        if (f.isNotEmpty() && f != pkg) {
                            pkg = f
                            touch = listOf("instagram", "facebook", "snapchat", "musically", "ugc.trill", "chrome").any { f.contains(it) }
                            name.text = when {
                                f.contains("instagram") -> "Instagram"
                                f.contains("youtube") -> "YouTube"
                                f.contains("smarttube") || f.contains("liskovsoft") || f.contains("teamsmart") -> "SmartTube"
                                f.contains("netflix") -> "Netflix"
                                else -> f
                            }
                            buttons()
                        }
                        ui.postDelayed({ if (box.isShown) detect() }, 4000)
                    }
                }
            }
        }

        buttons()
        ui.post { detect() }
        return box
    }

    // ------------------------------------------------------------ Settings

    private fun showSettings(from: Int) {
        screen = 2
        settingsFrom = from
        inFiles = false
        infoGen++
        root.removeAllViews()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(12), dp(12), dp(12), dp(6))
        head.addView(Ui.iconBtn(this, Ic.ARROW_BACK, false, 0) { onBackPressed() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val ht = Ui.label(this, "Settings", 22f, Ui.TEXT, true)
        val hp = LinearLayout.LayoutParams(0, WRAP, 1f)
        hp.leftMargin = dp(14)
        head.addView(ht, hp)
        col.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))

        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(16), dp(10), dp(16), dp(24))

        val tc = Ui.card(this)
        tc.addView(Ui.label(this, "Theme", 18f, Ui.TEXT, true))
        val cur = Prefs.theme(this)
        for (i in Ui.themeNames.indices) {
            tc.addView(Ui.option(this, Ui.themeNames[i], Ui.themeDescs[i], i == cur) {
                Prefs.setTheme(this, i)
                recreate()
            }, Ui.lp(this, 8))
        }
        c.addView(tc, Ui.lp(this, 0))

        val ac = Ui.card(this)
        ac.addView(Ui.label(this, "Accent colour", 18f, Ui.TEXT, true))
        val ar = LinearLayout(this)
        ar.orientation = LinearLayout.HORIZONTAL
        val ca = Prefs.accent(this)
        for (i in Ui.accentColors.indices) {
            val cell = FrameLayout(this)
            cell.isFocusable = true
            cell.isClickable = true
            cell.background = Ui.focusBg(this, Ui.CARD)
            val dot = View(this)
            val gd = GradientDrawable()
            gd.shape = GradientDrawable.OVAL
            gd.setColor(Ui.accentColors[i])
            if (i == ca) gd.setStroke(dp(4), Ui.TEXT)
            dot.background = gd
            val dl = FrameLayout.LayoutParams(dp(34), dp(34))
            dl.gravity = Gravity.CENTER
            cell.addView(dot, dl)
            cell.setOnClickListener {
                Prefs.setAccent(this, i)
                recreate()
            }
            ar.addView(cell, LinearLayout.LayoutParams(0, dp(46), 1f))
        }
        ac.addView(ar, Ui.lp(this, 10))
        ac.addView(Ui.label(this, Ui.accentNames[ca], 13f, Ui.SUB), Ui.lp(this, 4))
        c.addView(ac, Ui.lp(this, 16))

        val rc = Ui.card(this)
        rc.addView(Ui.label(this, "Remote", 18f, Ui.TEXT, true))
        rc.addView(Ui.toggle(this, "Vibrate on tap", "A short tick when you press a remote button.", Prefs.haptic(this)) {
            Prefs.setHaptic(this, it)
        }, Ui.lp(this, 8))
        rc.addView(Ui.label(this, "Remote opens with", 13f, Ui.SUB), Ui.lp(this, 12))
        rc.addView(Ui.Chips(this, listOf("D-pad", "Touchpad", "Display touch", "Cursor"), Prefs.padMode(this), 13f) {
            Prefs.setPadMode(this, it)
        }.row, Ui.lp(this, 6))
        rc.addView(Ui.label(this, "Display touch sends", 13f, Ui.SUB), Ui.lp(this, 12))
        rc.addView(Ui.Chips(this, listOf("Touchscreen", "Mouse"), Prefs.touchSrc(this), 13f) {
            Prefs.setTouchSrc(this, it)
        }.row, Ui.lp(this, 6))
        rc.addView(Ui.label(this, "If taps do nothing in an app, try Mouse.", 12f, Ui.SUB), Ui.lp(this, 6))
        c.addView(rc, Ui.lp(this, 16))

        val mc = Ui.card(this)
        mc.addView(Ui.label(this, "Mode", 18f, Ui.TEXT, true))
        mc.addView(Ui.label(this, "Auto picks TV on a TV and Phone on a phone. TV mode starts with address 127.0.0.1 and shows TV Cursor status.", 13f, Ui.SUB))
        mc.addView(Ui.Chips(this, Prefs.modeNames, Prefs.mode(this), 14f) {
            Prefs.setMode(this, it)
            toast("Mode saved.")
        }.row, Ui.lp(this, 10))
        mc.addView(Ui.toggle(this, "TV remote highlight", "A bold outline shows what the TV remote has selected.", Ui.HILITE) {
            Prefs.setTvHighlight(this, it)
            recreate()
        }, Ui.lp(this, 12))
        c.addView(mc, Ui.lp(this, 16))

        updateCard(c)

        val dc = Ui.card(this)
        dc.addView(Ui.label(this, "Data", 18f, Ui.TEXT, true))
        dc.addView(Ui.button(this, "Clear app icon cache", false) {
            AppIcons.clear(this)
            iconFail.clear()
            cache().edit().remove("iconfail").apply()
            toast("Icon cache cleared")
        }, Ui.lp(this, 10))
        c.addView(dc, Ui.lp(this, 16))

        val ab = Ui.card(this)
        ab.addView(Ui.label(this, "About", 18f, Ui.TEXT, true))
        ab.addView(Ui.label(this, "TV control", 15f, Ui.TEXT, true), Ui.lp(this, 8))
        ab.addView(Ui.label(this, "Created by Siva", 14f, Ui.ACCENT, true), Ui.lp(this, 2))
        ab.addView(Ui.label(this, "Version " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.BUILD_NUM + ")", 13f, Ui.SUB), Ui.lp(this, 2))
        c.addView(ab, Ui.lp(this, 16))

        col.addView(Ui.scroller(this, c), LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
    }
}
