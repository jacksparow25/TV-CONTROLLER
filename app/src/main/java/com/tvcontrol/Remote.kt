package com.tvcontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

private fun hapt(v: View) {
    if (Prefs.haptic(v.context)) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
}

/** Round D-pad. Tap = key, hold = key repeats. onKey(code, isRepeat). */
class DpadView(c: Context, private val onKey: (Int, Boolean) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG)
    private var down = -1
    private val h = Handler(Looper.getMainLooper())
    private var rep: Runnable? = null

    private fun codeOf(i: Int): Int = when (i) {
        0 -> 19
        1 -> 20
        2 -> 21
        3 -> 22
        else -> 23
    }

    private fun hit(x: Float, y: Float): Int {
        val cx = width / 2f
        val cy = height / 2f
        val dx = x - cx
        val dy = y - cy
        val r = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val rad = minOf(width, height) / 2f
        if (r > rad) return -1
        if (r < rad * 0.36f) return 4
        return if (Math.abs(dx) > Math.abs(dy)) (if (dx < 0) 2 else 3) else (if (dy < 0) 0 else 1)
    }

    private fun stopRepeat() {
        val r = rep
        if (r != null) h.removeCallbacks(r)
        rep = null
    }

    override fun onDraw(cv: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val rad = minOf(width, height) / 2f - Ui.dp(context, 2)
        val inner = rad * 0.36f
        p.style = Paint.Style.FILL
        p.color = Ui.ITEM
        cv.drawCircle(cx, cy, rad, p)
        if (down in 0..3) {
            val start = when (down) {
                0 -> 225f
                3 -> 315f
                1 -> 45f
                else -> 135f
            }
            p.color = Ui.PICKED
            cv.drawArc(RectF(cx - rad, cy - rad, cx + rad, cy + rad), start, 90f, true, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = Ui.dp(context, 1).toFloat()
        p.color = Ui.blend(Ui.ITEM, Ui.SUB, 0.5f)
        val d45 = 0.7071f
        for (sx in floatArrayOf(-1f, 1f)) for (sy in floatArrayOf(-1f, 1f)) {
            cv.drawLine(cx + sx * inner * d45, cy + sy * inner * d45, cx + sx * rad * d45, cy + sy * rad * d45, p)
        }
        p.style = Paint.Style.FILL
        p.color = if (down == 4) Ui.blend(Ui.ACCENT, Color.BLACK, 0.25f) else Ui.ACCENT
        cv.drawCircle(cx, cy, inner, p)
        tp.color = Ui.ONACC
        tp.textSize = Ui.dp(context, 18).toFloat()
        tp.typeface = Typeface.DEFAULT_BOLD
        tp.textAlign = Paint.Align.CENTER
        cv.drawText("OK", cx, cy + tp.textSize * 0.35f, tp)

        p.style = Paint.Style.STROKE
        p.strokeWidth = Ui.dp(context, 3).toFloat()
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.color = Ui.TEXT
        val m = rad * 0.72f
        val a = Ui.dp(context, 10).toFloat()
        chev(cv, cx - a, cy - m + a / 2, cx, cy - m - a / 2, cx + a, cy - m + a / 2)
        chev(cv, cx - a, cy + m - a / 2, cx, cy + m + a / 2, cx + a, cy + m - a / 2)
        chev(cv, cx - m + a / 2, cy - a, cx - m - a / 2, cy, cx - m + a / 2, cy + a)
        chev(cv, cx + m - a / 2, cy - a, cx + m + a / 2, cy, cx + m - a / 2, cy + a)
    }

    private fun chev(cv: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        val path = Path()
        path.moveTo(x1, y1)
        path.lineTo(x2, y2)
        path.lineTo(x3, y3)
        cv.drawPath(path, p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val i = hit(e.x, e.y)
                if (i < 0) return false
                down = i
                invalidate()
                hapt(this)
                onKey(codeOf(i), false)
                if (i != 4) {
                    stopRepeat()
                    val r = object : Runnable {
                        override fun run() {
                            onKey(codeOf(i), true)
                            h.postDelayed(this, 140)
                        }
                    }
                    rep = r
                    h.postDelayed(r, 450)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                down = -1
                stopRepeat()
                invalidate()
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        stopRepeat()
        super.onDetachedFromWindow()
    }
}

/** Touch remote: swipe to move, tap = OK, hold = Back. */
class PadView(c: Context, private val onKeys: (List<Int>) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val h = Handler(Looper.getMainLooper())
    private var dx0 = 0f
    private var dy0 = 0f
    private var lx = 0f
    private var ly = 0f
    private var ax = 0f
    private var ay = 0f
    private var moved = false
    private var consumed = false
    private var t0 = 0L
    private var touching = false
    private val step = Ui.dp(c, 42).toFloat()
    private val slop = Ui.dp(c, 12).toFloat()
    private val hold = Runnable {
        if (!moved) {
            consumed = true
            hapt(this)
            onKeys(listOf(4))
        }
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val hh = height.toFloat()
        val rad = Ui.dp(context, 22).toFloat()
        p.style = Paint.Style.FILL
        p.color = Ui.ITEM
        cv.drawRoundRect(RectF(0f, 0f, w, hh), rad, rad, p)
        if (touching) {
            p.color = Ui.PICKED
            cv.drawCircle(lx, ly, Ui.dp(context, 36).toFloat(), p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = Ui.dp(context, 2).toFloat()
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.color = Ui.SUB
        val a = Ui.dp(context, 8).toFloat()
        val e = Ui.dp(context, 26).toFloat()
        val path = Path()
        path.moveTo(w / 2 - a, e + a)
        path.lineTo(w / 2, e)
        path.lineTo(w / 2 + a, e + a)
        path.moveTo(w / 2 - a, hh - e - a)
        path.lineTo(w / 2, hh - e)
        path.lineTo(w / 2 + a, hh - e - a)
        path.moveTo(e + a, hh / 2 - a)
        path.lineTo(e, hh / 2)
        path.lineTo(e + a, hh / 2 + a)
        path.moveTo(w - e - a, hh / 2 - a)
        path.lineTo(w - e, hh / 2)
        path.lineTo(w - e - a, hh / 2 + a)
        cv.drawPath(path, p)
        p.style = Paint.Style.FILL
        p.color = Ui.SUB
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = Ui.dp(context, 16).toFloat()
        cv.drawText("Touch remote", w / 2, hh / 2 - Ui.dp(context, 6), p)
        p.typeface = Typeface.DEFAULT
        p.textSize = Ui.dp(context, 12).toFloat()
        cv.drawText("Swipe to move  -  Tap = OK  -  Hold = Back", w / 2, hh / 2 + Ui.dp(context, 14), p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dx0 = e.x
                dy0 = e.y
                lx = e.x
                ly = e.y
                ax = 0f
                ay = 0f
                moved = false
                consumed = false
                touching = true
                t0 = System.currentTimeMillis()
                h.postDelayed(hold, 650)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lx
                val dy = e.y - ly
                lx = e.x
                ly = e.y
                if (!moved && Math.hypot((e.x - dx0).toDouble(), (e.y - dy0).toDouble()) > slop) {
                    moved = true
                    h.removeCallbacks(hold)
                }
                if (moved) {
                    ax += dx
                    ay += dy
                    val out = ArrayList<Int>()
                    if (Math.abs(ax) >= Math.abs(ay) && Math.abs(ax) >= step) {
                        val n = (Math.abs(ax) / step).toInt()
                        for (i in 0 until n) out.add(if (ax < 0) 21 else 22)
                        ax -= (if (ax < 0) -1 else 1) * n * step
                        ay = 0f
                    } else if (Math.abs(ay) > Math.abs(ax) && Math.abs(ay) >= step) {
                        val n = (Math.abs(ay) / step).toInt()
                        for (i in 0 until n) out.add(if (ay < 0) 19 else 20)
                        ay -= (if (ay < 0) -1 else 1) * n * step
                        ax = 0f
                    }
                    if (out.isNotEmpty()) {
                        hapt(this)
                        onKeys(out)
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                h.removeCallbacks(hold)
                touching = false
                invalidate()
                if (!moved && !consumed && System.currentTimeMillis() - t0 < 650) {
                    hapt(this)
                    onKeys(listOf(23))
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                h.removeCallbacks(hold)
                touching = false
                invalidate()
                return true
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        h.removeCallbacks(hold)
        super.onDetachedFromWindow()
    }
}

/**
 * Display touch: a copy of the TV screen. Tap, drag or hold here and the same
 * tap, swipe or long press is sent to the same spot on the TV.
 */
class ScreenView(
    c: Context,
    private val onTap: (Int, Int) -> Unit,
    private val onSwipe: (Int, Int, Int, Int, Int) -> Unit,
    private val onLong: (Int, Int) -> Unit
) : View(c) {
    var bmp: Bitmap? = null
    var tvW = 1920
    var tvH = 1080
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tx = 0f
    private var ty = 0f
    private var sx = 0f
    private var sy = 0f
    private var t0 = 0L
    private var touching = false
    private var moved = false
    private val slop = Ui.dp(c, 10).toFloat()

    fun setShot(b: Bitmap?, w: Int, h: Int) {
        bmp = b
        if (w > 0 && h > 0) {
            tvW = w
            tvH = h
        }
        invalidate()
    }

    private fun frame(): RectF {
        val pad = Ui.dp(context, 2).toFloat()
        val aw = width - 2 * pad
        val ah = height - 2 * pad
        val ar = tvW.toFloat() / tvH.toFloat()
        var w = aw
        var h = w / ar
        if (h > ah) {
            h = ah
            w = h * ar
        }
        val l = (width - w) / 2f
        val t = (height - h) / 2f
        return RectF(l, t, l + w, t + h)
    }

    private fun mapX(x: Float, f: RectF): Int = (((x - f.left) / f.width()).coerceIn(0f, 1f) * (tvW - 1)).toInt()
    private fun mapY(y: Float, f: RectF): Int = (((y - f.top) / f.height()).coerceIn(0f, 1f) * (tvH - 1)).toInt()

    override fun onDraw(cv: Canvas) {
        val f = frame()
        val rad = Ui.dp(context, 10).toFloat()
        p.style = Paint.Style.FILL
        p.color = Ui.ITEM
        cv.drawRoundRect(f, rad, rad, p)
        val b = bmp
        if (b != null) {
            cv.save()
            val path = Path()
            path.addRoundRect(f, rad, rad, Path.Direction.CW)
            cv.clipPath(path)
            cv.drawBitmap(b, null, f, null)
            cv.restore()
        } else {
            p.color = Ui.SUB
            p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = Ui.dp(context, 16).toFloat()
            cv.drawText("Display touch", f.centerX(), f.centerY() - Ui.dp(context, 8), p)
            p.typeface = Typeface.DEFAULT
            p.textSize = Ui.dp(context, 12).toFloat()
            cv.drawText("Press refresh to see the TV screen", f.centerX(), f.centerY() + Ui.dp(context, 12), p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = Ui.dp(context, 2).toFloat()
        p.color = Ui.blend(Ui.ITEM, Ui.SUB, 0.6f)
        cv.drawRoundRect(f, rad, rad, p)
        if (touching) {
            p.strokeCap = Paint.Cap.ROUND
            p.color = Ui.ACCENT
            if (moved) cv.drawLine(sx, sy, tx, ty, p)
            p.style = Paint.Style.FILL
            p.color = Ui.blend(Ui.ACCENT, Ui.BG, 0.2f)
            p.alpha = 150
            cv.drawCircle(tx, ty, Ui.dp(context, 16).toFloat(), p)
            p.alpha = 255
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val f = frame()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!f.contains(e.x, e.y)) return false
                sx = e.x
                sy = e.y
                tx = e.x
                ty = e.y
                moved = false
                touching = true
                t0 = System.currentTimeMillis()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                tx = e.x
                ty = e.y
                if (!moved && Math.hypot((tx - sx).toDouble(), (ty - sy).toDouble()) > slop) moved = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                touching = false
                invalidate()
                val dt = (System.currentTimeMillis() - t0).toInt()
                hapt(this)
                if (moved) {
                    onSwipe(mapX(sx, f), mapY(sy, f), mapX(e.x, f), mapY(e.y, f), dt.coerceIn(120, 1200))
                } else if (dt >= 550) {
                    onLong(mapX(sx, f), mapY(sy, f))
                } else {
                    onTap(mapX(sx, f), mapY(sy, f))
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                touching = false
                invalidate()
                return true
            }
        }
        return true
    }
}

/**
 * Cursor remote: the pad moves a pointer over a copy of the TV screen (like a laptop touchpad).
 * Tap = click at the pointer. Hold, then drag = drag from the pointer.
 */
class CursorView(
    c: Context,
    private val onClick: (Int, Int) -> Unit,
    private val onDrag: (Int, Int, Int, Int, Int) -> Unit,
    private val onLong: (Int, Int) -> Unit
) : View(c) {
    var bmp: Bitmap? = null
    var tvW = 1920
    var tvH = 1080
    var px = 0.5f
    var py = 0.5f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val h = Handler(Looper.getMainLooper())
    private var lx = 0f
    private var ly = 0f
    private var dx0 = 0f
    private var dy0 = 0f
    private var moved = false
    private var dragging = false
    private var touching = false
    private var t0 = 0L
    private var sx = 0f
    private var sy = 0f
    private val slop = Ui.dp(c, 8).toFloat()
    private val hold = Runnable {
        if (!moved) {
            dragging = true
            sx = px
            sy = py
            hapt(this)
            invalidate()
        }
    }

    fun setShot(b: Bitmap?, w: Int, h2: Int) {
        bmp = b
        if (w > 0 && h2 > 0) {
            tvW = w
            tvH = h2
        }
        invalidate()
    }

    private fun frame(): RectF {
        val pad = Ui.dp(context, 2).toFloat()
        val aw = width - 2 * pad
        val ah = height - 2 * pad
        val ar = tvW.toFloat() / tvH.toFloat()
        var w = aw
        var hh = w / ar
        if (hh > ah) {
            hh = ah
            w = hh * ar
        }
        val l = (width - w) / 2f
        val t = (height - hh) / 2f
        return RectF(l, t, l + w, t + hh)
    }

    fun posX(): Int = (px * (tvW - 1)).toInt()
    fun posY(): Int = (py * (tvH - 1)).toInt()

    override fun onDraw(cv: Canvas) {
        val f = frame()
        val rad = Ui.dp(context, 10).toFloat()
        p.style = Paint.Style.FILL
        p.color = Ui.ITEM
        cv.drawRoundRect(f, rad, rad, p)
        val b = bmp
        if (b != null) {
            cv.save()
            val path = Path()
            path.addRoundRect(f, rad, rad, Path.Direction.CW)
            cv.clipPath(path)
            val bp = Paint()
            bp.alpha = 120
            cv.drawBitmap(b, null, f, bp)
            cv.restore()
        } else {
            p.color = Ui.SUB
            p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = Ui.dp(context, 16).toFloat()
            cv.drawText("Cursor", f.centerX(), f.centerY() - Ui.dp(context, 8), p)
            p.typeface = Typeface.DEFAULT
            p.textSize = Ui.dp(context, 12).toFloat()
            cv.drawText("Slide to move  -  Tap = click  -  Hold + drag", f.centerX(), f.centerY() + Ui.dp(context, 12), p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = Ui.dp(context, 2).toFloat()
        p.color = Ui.blend(Ui.ITEM, Ui.SUB, 0.6f)
        cv.drawRoundRect(f, rad, rad, p)
        val cx = f.left + px * f.width()
        val cy = f.top + py * f.height()
        if (dragging) {
            val ox = f.left + sx * f.width()
            val oy = f.top + sy * f.height()
            p.color = Ui.ACCENT
            p.strokeCap = Paint.Cap.ROUND
            cv.drawLine(ox, oy, cx, cy, p)
        }
        val a = Ui.dp(context, 1).toFloat()
        val arrow = Path()
        arrow.moveTo(cx, cy)
        arrow.lineTo(cx, cy + 20 * a)
        arrow.lineTo(cx + 5 * a, cy + 15.5f * a)
        arrow.lineTo(cx + 9 * a, cy + 23 * a)
        arrow.lineTo(cx + 12 * a, cy + 21.5f * a)
        arrow.lineTo(cx + 8.5f * a, cy + 14.5f * a)
        arrow.lineTo(cx + 14.5f * a, cy + 14.5f * a)
        arrow.close()
        p.style = Paint.Style.FILL
        p.color = if (dragging) Ui.ACCENT else Color.WHITE
        cv.drawPath(arrow, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = a * 1.5f
        p.color = Color.BLACK
        cv.drawPath(arrow, p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val f = frame()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lx = e.x
                ly = e.y
                dx0 = e.x
                dy0 = e.y
                moved = false
                dragging = false
                touching = true
                t0 = System.currentTimeMillis()
                h.postDelayed(hold, 550)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lx
                val dy = e.y - ly
                lx = e.x
                ly = e.y
                if (!moved && Math.hypot((e.x - dx0).toDouble(), (e.y - dy0).toDouble()) > slop) {
                    moved = true
                    h.removeCallbacks(hold)
                }
                if (moved || dragging) {
                    px = (px + dx * 1.6f / f.width()).coerceIn(0f, 1f)
                    py = (py + dy * 1.6f / f.height()).coerceIn(0f, 1f)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                h.removeCallbacks(hold)
                val dt = (System.currentTimeMillis() - t0).toInt()
                if (dragging) {
                    dragging = false
                    invalidate()
                    onDrag((sx * (tvW - 1)).toInt(), (sy * (tvH - 1)).toInt(), posX(), posY(), 500)
                } else if (!moved) {
                    hapt(this)
                    if (dt >= 550) onLong(posX(), posY()) else onClick(posX(), posY())
                }
                touching = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                h.removeCallbacks(hold)
                dragging = false
                touching = false
                invalidate()
                return true
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        h.removeCallbacks(hold)
        super.onDetachedFromWindow()
    }
}
