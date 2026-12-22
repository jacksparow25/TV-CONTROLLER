package com.tvcontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** Icon ids for IconView. */
object Ic {
    const val HOME = 1
    const val BACK = 2
    const val MENU = 3
    const val POWER = 4
    const val PLAYPAUSE = 5
    const val PREV = 6
    const val NEXT = 7
    const val VOLDN = 8
    const val VOLUP = 9
    const val MUTE = 10
    const val UP = 11
    const val DOWN = 12
    const val LEFT = 13
    const val RIGHT = 14
    const val KEYBOARD = 15
    const val PAD = 16
    const val DPAD = 17
    const val SCREEN = 18
    const val STAR = 19
    const val STAR_OUT = 20
    const val GEAR = 21
    const val MORE = 22
    const val ARROW_BACK = 23
    const val REFRESH = 24
    const val INSTALL = 25
    const val UPLOAD = 26
    const val FOLDER = 27
    const val TRASH = 28
    const val IMAGE = 29
    const val VIDEO = 30
    const val TEXT = 31
    const val GLOBE = 32
    const val SLIDERS = 33
    const val CLOCK = 34
    const val CLOSE = 35
    const val TV = 36
    const val TOOLS = 37
    const val APPS = 38
    const val SHELL = 39
    const val INFO = 40
    const val WIFI = 41
    const val PLUS = 42
    const val CHEVRON = 43
    const val SEARCH = 44
    const val REMOTE = 45
    const val CHECK = 46
    const val CURSOR = 47
}

/** A small vector icon drawn with Canvas on a 24 x 24 grid. */
class IconView(c: Context, var kind: Int, var tint: Int = Ui.TEXT) : View(c) {

    private val st = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fl = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private fun ln(c: Canvas, a: Float, b: Float, x: Float, y: Float) = c.drawLine(a, b, x, y, st)

    private fun poly(c: Canvas, fill: Boolean, vararg p: Float) {
        val path = Path()
        path.moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) {
            path.lineTo(p[i], p[i + 1])
            i += 2
        }
        path.close()
        c.drawPath(path, if (fill) fl else st)
    }

    private fun open(c: Canvas, vararg p: Float) {
        val path = Path()
        path.moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) {
            path.lineTo(p[i], p[i + 1])
            i += 2
        }
        c.drawPath(path, st)
    }

    private fun rr(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float, fill: Boolean = false) =
        c.drawRoundRect(RectF(l, t, r, b), rad, rad, if (fill) fl else st)

    private fun arc(c: Canvas, l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float) =
        c.drawArc(RectF(l, t, r, b), start, sweep, false, st)

    private fun dot(c: Canvas, x: Float, y: Float, r: Float) = c.drawCircle(x, y, r, fl)

    private fun ring(c: Canvas, x: Float, y: Float, r: Float) = c.drawCircle(x, y, r, st)

    private fun speaker(c: Canvas) = poly(c, true, 3f, 9f, 7f, 9f, 12f, 5f, 12f, 19f, 7f, 15f, 3f, 15f)

    private fun star(c: Canvas, fill: Boolean) {
        val path = Path()
        for (i in 0 until 10) {
            val a = Math.toRadians((-90 + i * 36).toDouble())
            val r = if (i % 2 == 0) 9.5 else 4.0
            val x = (12 + r * Math.cos(a)).toFloat()
            val y = (12.5 + r * Math.sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        c.drawPath(path, if (fill) fl else st)
    }

    override fun onDraw(cv: Canvas) {
        val s = minOf(width, height).toFloat()
        if (s <= 0f) return
        cv.save()
        cv.translate((width - s) / 2f, (height - s) / 2f)
        cv.scale(s / 24f, s / 24f)
        st.color = tint
        fl.color = tint
        st.strokeWidth = 2f
        draw24(cv)
        cv.restore()
    }

    private fun draw24(c: Canvas) {
        when (kind) {
            Ic.HOME -> poly(c, true, 3f, 12f, 12f, 3f, 21f, 12f, 19f, 12f, 19f, 20f, 14f, 20f, 14f, 14f, 10f, 14f, 10f, 20f, 5f, 20f, 5f, 12f)
            Ic.BACK -> open(c, 15f, 5f, 8f, 12f, 15f, 19f)
            Ic.MENU -> {
                ln(c, 4f, 6f, 20f, 6f)
                ln(c, 4f, 12f, 20f, 12f)
                ln(c, 4f, 18f, 20f, 18f)
            }
            Ic.POWER -> {
                arc(c, 5f, 6f, 19f, 20f, -50f, 280f)
                ln(c, 12f, 3f, 12f, 12f)
            }
            Ic.PLAYPAUSE -> {
                poly(c, true, 3f, 6f, 3f, 18f, 11f, 12f)
                rr(c, 13.5f, 6f, 16f, 18f, 0.8f, true)
                rr(c, 18f, 6f, 20.5f, 18f, 0.8f, true)
            }
            Ic.PREV -> {
                rr(c, 4.5f, 5f, 7f, 19f, 0.8f, true)
                poly(c, true, 19f, 5f, 19f, 19f, 9f, 12f)
            }
            Ic.NEXT -> {
                rr(c, 17f, 5f, 19.5f, 19f, 0.8f, true)
                poly(c, true, 5f, 5f, 5f, 19f, 15f, 12f)
            }
            Ic.VOLDN -> {
                speaker(c)
                arc(c, 8f, 8f, 16f, 16f, -45f, 90f)
            }
            Ic.VOLUP -> {
                speaker(c)
                arc(c, 8f, 8f, 16f, 16f, -45f, 90f)
                arc(c, 4.5f, 4.5f, 19.5f, 19.5f, -45f, 90f)
            }
            Ic.MUTE -> {
                speaker(c)
                ln(c, 15f, 9.5f, 20.5f, 15f)
                ln(c, 20.5f, 9.5f, 15f, 15f)
            }
            Ic.UP -> open(c, 6f, 15f, 12f, 9f, 18f, 15f)
            Ic.DOWN -> open(c, 6f, 9f, 12f, 15f, 18f, 9f)
            Ic.LEFT -> open(c, 15f, 6f, 9f, 12f, 15f, 18f)
            Ic.RIGHT -> open(c, 9f, 6f, 15f, 12f, 9f, 18f)
            Ic.KEYBOARD -> {
                rr(c, 2f, 6f, 22f, 18f, 2.5f)
                dot(c, 6.5f, 10f, 0.9f)
                dot(c, 10f, 10f, 0.9f)
                dot(c, 14f, 10f, 0.9f)
                dot(c, 17.5f, 10f, 0.9f)
                ln(c, 7f, 14f, 17f, 14f)
            }
            Ic.PAD -> {
                rr(c, 6f, 2f, 18f, 22f, 6f)
                ln(c, 12f, 2f, 12f, 10f)
                ln(c, 6f, 10f, 18f, 10f)
            }
            Ic.DPAD -> {
                dot(c, 12f, 12f, 2.4f)
                open(c, 10f, 6.5f, 12f, 4.5f, 14f, 6.5f)
                open(c, 10f, 17.5f, 12f, 19.5f, 14f, 17.5f)
                open(c, 6.5f, 10f, 4.5f, 12f, 6.5f, 14f)
                open(c, 17.5f, 10f, 19.5f, 12f, 17.5f, 14f)
            }
            Ic.SCREEN -> {
                rr(c, 3f, 4f, 21f, 16f, 2f)
                ln(c, 8f, 20f, 16f, 20f)
                ln(c, 12f, 16f, 12f, 20f)
                dot(c, 12f, 10f, 2f)
            }
            Ic.STAR -> star(c, true)
            Ic.STAR_OUT -> star(c, false)
            Ic.GEAR -> {
                ring(c, 12f, 12f, 3f)
                ring(c, 12f, 12f, 6.5f)
                for (i in 0 until 8) {
                    val a = Math.toRadians((i * 45).toDouble())
                    val ca = Math.cos(a).toFloat()
                    val sa = Math.sin(a).toFloat()
                    ln(c, 12f + 6.5f * ca, 12f + 6.5f * sa, 12f + 9.5f * ca, 12f + 9.5f * sa)
                }
            }
            Ic.MORE -> {
                dot(c, 12f, 5f, 1.9f)
                dot(c, 12f, 12f, 1.9f)
                dot(c, 12f, 19f, 1.9f)
            }
            Ic.ARROW_BACK -> {
                ln(c, 20f, 12f, 5f, 12f)
                open(c, 11f, 6f, 5f, 12f, 11f, 18f)
            }
            Ic.REFRESH -> {
                arc(c, 5f, 5f, 19f, 19f, 40f, 290f)
                poly(c, true, 21f, 5.5f, 21f, 11f, 15.5f, 11f)
            }
            Ic.INSTALL -> {
                rr(c, 2f, 4f, 22f, 16f, 2f)
                ln(c, 12f, 6.5f, 12f, 12f)
                open(c, 9.5f, 9.5f, 12f, 12f, 14.5f, 9.5f)
                ln(c, 8f, 20f, 16f, 20f)
                ln(c, 12f, 16f, 12f, 20f)
            }
            Ic.UPLOAD -> {
                open(c, 6f, 3f, 14f, 3f, 19f, 8f, 19f, 21f, 6f, 21f, 6f, 3f)
                ln(c, 12.5f, 17f, 12.5f, 10.5f)
                open(c, 9.5f, 13.5f, 12.5f, 10.5f, 15.5f, 13.5f)
            }
            Ic.FOLDER -> poly(c, false, 3f, 6f, 10f, 6f, 12f, 8.5f, 21f, 8.5f, 21f, 19f, 3f, 19f)
            Ic.TRASH -> {
                ln(c, 4f, 7f, 20f, 7f)
                open(c, 9f, 7f, 9f, 4f, 15f, 4f, 15f, 7f)
                open(c, 6f, 7f, 7f, 20f, 17f, 20f, 18f, 7f)
            }
            Ic.IMAGE -> {
                rr(c, 3f, 4f, 21f, 20f, 2f)
                open(c, 5.5f, 17f, 10f, 11.5f, 14f, 15.5f, 16f, 13.5f, 19f, 17f)
                dot(c, 8f, 8.5f, 1.5f)
            }
            Ic.VIDEO -> {
                rr(c, 2.5f, 6f, 16.5f, 18f, 2f)
                poly(c, true, 17f, 10.5f, 21.5f, 7.5f, 21.5f, 16.5f, 17f, 13.5f)
            }
            Ic.TEXT -> {
                ln(c, 5f, 6f, 19f, 6f)
                ln(c, 12f, 6f, 12f, 19f)
                ln(c, 9f, 19f, 15f, 19f)
            }
            Ic.GLOBE -> {
                ring(c, 12f, 12f, 9f)
                ln(c, 3f, 12f, 21f, 12f)
                c.drawOval(RectF(8f, 3f, 16f, 21f), st)
            }
            Ic.SLIDERS -> {
                ln(c, 4f, 6f, 20f, 6f)
                ln(c, 4f, 12f, 20f, 12f)
                ln(c, 4f, 18f, 20f, 18f)
                dot(c, 8f, 6f, 2.4f)
                dot(c, 16f, 12f, 2.4f)
                dot(c, 10f, 18f, 2.4f)
            }
            Ic.CLOCK -> {
                ring(c, 12f, 12f, 9f)
                ln(c, 12f, 12f, 12f, 6.5f)
                ln(c, 12f, 12f, 16f, 14f)
            }
            Ic.CLOSE -> {
                ln(c, 6f, 6f, 18f, 18f)
                ln(c, 18f, 6f, 6f, 18f)
            }
            Ic.TV -> {
                rr(c, 2f, 5f, 22f, 17f, 2f)
                ln(c, 8f, 21f, 16f, 21f)
                ln(c, 12f, 17f, 12f, 21f)
            }
            Ic.TOOLS -> {
                st.strokeWidth = 3.4f
                ln(c, 5f, 19f, 13f, 11f)
                st.strokeWidth = 2f
                ring(c, 16.5f, 7.5f, 4f)
            }
            Ic.APPS -> {
                val g = floatArrayOf(6f, 12f, 18f)
                for (gx in g) for (gy in g) rr(c, gx - 2f, gy - 2f, gx + 2f, gy + 2f, 0.8f, true)
            }
            Ic.SHELL -> {
                open(c, 5f, 7f, 11f, 12f, 5f, 17f)
                ln(c, 13f, 18f, 19f, 18f)
            }
            Ic.INFO -> {
                ring(c, 12f, 12f, 9f)
                dot(c, 12f, 8f, 1.3f)
                ln(c, 12f, 11f, 12f, 17f)
            }
            Ic.WIFI -> {
                val rs = floatArrayOf(4f, 8f, 12f)
                for (r in rs) arc(c, 12f - r, 19f - r, 12f + r, 19f + r, -135f, 90f)
                dot(c, 12f, 19f, 1.4f)
            }
            Ic.PLUS -> {
                ln(c, 12f, 5f, 12f, 19f)
                ln(c, 5f, 12f, 19f, 12f)
            }
            Ic.CHEVRON -> open(c, 9f, 5f, 16f, 12f, 9f, 19f)
            Ic.SEARCH -> {
                ring(c, 10.5f, 10.5f, 6.5f)
                ln(c, 15.5f, 15.5f, 20f, 20f)
            }
            Ic.REMOTE -> {
                rr(c, 8f, 10f, 16f, 22f, 3f)
                dot(c, 12f, 14f, 1.3f)
                arc(c, 9f, 6f, 15f, 12f, -135f, 90f)
                arc(c, 6f, 3f, 18f, 15f, -135f, 90f)
            }
            Ic.CHECK -> open(c, 5f, 12.5f, 10f, 17.5f, 19f, 7f)
            Ic.CURSOR -> poly(c, true, 6f, 3f, 6f, 19f, 10.5f, 15f, 13.5f, 21.5f, 16f, 20.5f, 13f, 14f, 19f, 14f)
        }
    }
}
