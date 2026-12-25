package com.tvcontrol

import android.content.Context

object Prefs {
    const val MODE_AUTO = 0
    const val MODE_PHONE = 1
    const val MODE_TV = 2

    val modeNames = listOf("Auto", "Phone", "TV")

    /** The TV Cursor setup commands proven on the R3_GTV box. No "adb shell" prefix. */
    val DEFAULT_PRELOAD = listOf(
        "appops set com.tvcursor ACCESS_RESTRICTED_SETTINGS allow",
        "pm grant com.tvcursor android.permission.WRITE_SECURE_SETTINGS",
        "settings put secure enabled_accessibility_services com.tvcursor/com.tvcursor.CursorService",
        "settings put secure accessibility_enabled 1"
    )

    private fun sp(c: Context) = c.getSharedPreferences("tvcontrol", Context.MODE_PRIVATE)

    private fun lines(s: String): List<String> =
        s.split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    fun host(c: Context, def: String): String = sp(c).getString("host", null) ?: def
    fun setHost(c: Context, v: String) = sp(c).edit().putString("host", v).apply()

    fun port(c: Context): Int = sp(c).getInt("port", 5555)
    fun setPort(c: Context, v: Int) = sp(c).edit().putInt("port", v).apply()

    fun mode(c: Context): Int = sp(c).getInt("mode", MODE_AUTO).coerceIn(0, 2)
    fun setMode(c: Context, v: Int) = sp(c).edit().putInt("mode", v).apply()

    fun preload(c: Context): List<String> {
        val s = sp(c).getString("preload", null)
        return if (s == null) DEFAULT_PRELOAD else lines(s)
    }

    fun setPreload(c: Context, l: List<String>) =
        sp(c).edit().putString("preload", l.joinToString("\n")).apply()

    fun resetPreload(c: Context) = sp(c).edit().remove("preload").apply()

    fun favs(c: Context): List<String> = lines(sp(c).getString("favs", "") ?: "")
    fun setFavs(c: Context, l: List<String>) =
        sp(c).edit().putString("favs", l.joinToString("\n")).apply()

    fun autoUpdate(c: Context): Boolean = sp(c).getBoolean("auto_update", true)
    fun setAutoUpdate(c: Context, on: Boolean) = sp(c).edit().putBoolean("auto_update", on).apply()

    fun shareDest(c: Context): String = sp(c).getString("share_dest", "/sdcard/Download") ?: "/sdcard/Download"
    fun setShareDest(c: Context, v: String) = sp(c).edit().putString("share_dest", v).apply()

    fun shareInstall(c: Context): Boolean = sp(c).getBoolean("share_install", false)
    fun setShareInstall(c: Context, on: Boolean) = sp(c).edit().putBoolean("share_install", on).apply()

    fun tvHighlight(c: Context, def: Boolean): Boolean = sp(c).getBoolean("tv_highlight", def)
    fun setTvHighlight(c: Context, on: Boolean) = sp(c).edit().putBoolean("tv_highlight", on).apply()

    fun theme(c: Context): Int = sp(c).getInt("theme", 0).coerceIn(0, 6)
    fun setTheme(c: Context, v: Int) = sp(c).edit().putInt("theme", v).apply()

    fun accent(c: Context): Int = sp(c).getInt("accent", 0).coerceIn(0, 6)
    fun setAccent(c: Context, v: Int) = sp(c).edit().putInt("accent", v).apply()

    fun haptic(c: Context): Boolean = sp(c).getBoolean("haptic", true)
    fun setHaptic(c: Context, on: Boolean) = sp(c).edit().putBoolean("haptic", on).apply()

    /** 0 = D-pad, 1 = Touchpad, 2 = Display touch, 3 = Cursor */
    fun padMode(c: Context): Int = sp(c).getInt("pad_mode", 0).coerceIn(0, 4)
    fun setPadMode(c: Context, v: Int) = sp(c).edit().putInt("pad_mode", v).apply()

    /** 0 = touchscreen, 1 = mouse */
    fun touchSrc(c: Context): Int = sp(c).getInt("touch_src", 0).coerceIn(0, 1)
    fun setTouchSrc(c: Context, v: Int) = sp(c).edit().putInt("touch_src", v).apply()

    fun live(c: Context): Boolean = sp(c).getBoolean("remote_live", false)
    fun setLive(c: Context, on: Boolean) = sp(c).edit().putBoolean("remote_live", on).apply()

    fun favApps(c: Context): List<String> = lines(sp(c).getString("fav_apps", "") ?: "")
    fun setFavApps(c: Context, l: List<String>) =
        sp(c).edit().putString("fav_apps", l.joinToString("\n")).apply()

    class Dev(val name: String, val host: String, val port: Int)

    fun devices(c: Context): List<Dev> =
        (sp(c).getString("devices", "") ?: "").split("\n").mapNotNull {
            val p = it.split("\t")
            if (p.size >= 3 && p[1].isNotBlank()) Dev(p[0], p[1], p[2].toIntOrNull() ?: 5555) else null
        }

    fun setDevices(c: Context, l: List<Dev>) =
        sp(c).edit().putString("devices", l.joinToString("\n") { it.name + "\t" + it.host + "\t" + it.port }).apply()
}
