package com.tvcontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.io.File
import java.io.FileOutputStream

/** Icons and names of TV apps. They are read once from the TV's APK and then kept on the phone. */
object AppIcons {
    private val mem = HashMap<String, Bitmap>()
    private val fall = HashMap<String, Bitmap>()

    private fun dir(c: Context): File {
        val d = File(c.filesDir, "icons")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun names(c: Context) = c.getSharedPreferences("applabels", Context.MODE_PRIVATE)

    fun has(c: Context, pk: String): Boolean = File(dir(c), "$pk.png").exists()

    fun label(c: Context, pk: String): String? = names(c).getString(pk, null)

    /** Readable name made from the package name, used until the real name is known. */
    fun pretty(pk: String): String {
        val last = pk.substringAfterLast('.')
        return if (last.isEmpty()) pk else last.replaceFirstChar { it.uppercase() }
    }

    fun bitmap(c: Context, pk: String): Bitmap? {
        val m = mem[pk]
        if (m != null) return m
        val f = File(dir(c), "$pk.png")
        if (!f.exists()) return null
        val b = BitmapFactory.decodeFile(f.absolutePath) ?: return null
        mem[pk] = b
        return b
    }

    /** Round coloured tile with the first letter. */
    fun letter(pk: String, name: String): Bitmap {
        val key = pk + "|" + name
        val k = fall[key]
        if (k != null) return k
        val s = 96
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val hue = ((pk.hashCode() and 0x7fffffff) % 360).toFloat()
        p.color = Color.HSVToColor(floatArrayOf(hue, 0.45f, 0.62f))
        cv.drawRoundRect(android.graphics.RectF(0f, 0f, s.toFloat(), s.toFloat()), 22f, 22f, p)
        p.color = Color.WHITE
        p.textSize = 52f
        p.typeface = Typeface.DEFAULT_BOLD
        p.textAlign = Paint.Align.CENTER
        val ch = (name.firstOrNull { it.isLetterOrDigit() } ?: '?').uppercaseChar().toString()
        cv.drawText(ch, s / 2f, s / 2f + 18f, p)
        fall[key] = b
        return b
    }

    /** Reads icon and name from a pulled APK and keeps them. Returns false if it could not. */
    @Suppress("DEPRECATION")
    fun extract(c: Context, apk: File, pk: String): Boolean {
        try {
            val pm = c.packageManager
            val pi = pm.getPackageArchiveInfo(apk.absolutePath, 0) ?: return false
            val ai = pi.applicationInfo ?: return false
            ai.sourceDir = apk.absolutePath
            ai.publicSourceDir = apk.absolutePath
            val name = ai.loadLabel(pm).toString()
            val ic = ai.loadIcon(pm)
            val s = 128
            val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
            val cv = Canvas(b)
            ic.setBounds(0, 0, s, s)
            ic.draw(cv)
            FileOutputStream(File(dir(c), "$pk.png")).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            names(c).edit().putString(pk, name).apply()
            mem[pk] = b
            return true
        } catch (e: Throwable) {
            return false
        }
    }

    fun clear(c: Context) {
        mem.clear()
        fall.clear()
        dir(c).listFiles()?.forEach { it.delete() }
        names(c).edit().clear().apply()
    }
}
