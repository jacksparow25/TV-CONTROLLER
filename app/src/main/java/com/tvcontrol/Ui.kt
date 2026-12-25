package com.tvcontrol

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Small helpers that build the dark, remote-friendly screens (focused item gets a white outline). */
object Ui {
    var BG = Color.parseColor("#0E1224")
    var CARD = Color.parseColor("#1A2038")
    var ITEM = Color.parseColor("#262D4D")
    var PICKED = Color.parseColor("#2B3F7A")
    var ACCENT = Color.parseColor("#3D7BFF")
    var GOOD = Color.parseColor("#2ECC8F")
    var WARN = Color.parseColor("#FFB347")
    var OFF = Color.parseColor("#4A5170")
    var TEXT = Color.WHITE
    var SUB = Color.parseColor("#9AA3C7")
    var ONACC = Color.WHITE
    var FOCUS = Color.WHITE
    var light = false
    var HILITE = false

    val themeNames = listOf("Midnight", "AMOLED black", "Light", "Lavender", "Forest", "Sunset", "Follow phone")
    val themeDescs = listOf(
        "Dark blue, the classic look", "Pure black, saves battery on OLED", "Clean white and grey",
        "Soft Material purple-blue", "Dark green", "Dark warm red", "Light or dark like the phone"
    )
    val accentNames = listOf("Blue", "Green", "Purple", "Orange", "Pink", "Teal", "Red")
    val accentColors = intArrayOf(
        Color.parseColor("#3D7BFF"), Color.parseColor("#1FA971"), Color.parseColor("#8B5CF6"),
        Color.parseColor("#E8890C"), Color.parseColor("#E0488F"), Color.parseColor("#0FA3A3"),
        Color.parseColor("#E5484D")
    )

    fun blend(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) * (1 - t) + Color.red(b) * t).toInt()
        val g = (Color.green(a) * (1 - t) + Color.green(b) * t).toInt()
        val bl = (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt()
        return Color.rgb(r, g, bl)
    }

    /** Reads the saved theme and accent and sets every colour above. Call before building any screen. */
    fun applyTheme(c: Context) {
        var t = Prefs.theme(c)
        if (t == 6) {
            val night = (c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            t = if (night) 0 else 2
        }
        light = t == 2 || t == 3
        when (t) {
            1 -> {
                BG = Color.parseColor("#000000"); CARD = Color.parseColor("#0D0D0D"); ITEM = Color.parseColor("#1A1A1A")
                TEXT = Color.WHITE; SUB = Color.parseColor("#8E8E93"); OFF = Color.parseColor("#3A3A3C")
            }
            2 -> {
                BG = Color.parseColor("#F3F4FA"); CARD = Color.parseColor("#FFFFFF"); ITEM = Color.parseColor("#E8EAF4")
                TEXT = Color.parseColor("#14172B"); SUB = Color.parseColor("#5B6384"); OFF = Color.parseColor("#B6BAD0")
            }
            3 -> {
                BG = Color.parseColor("#DFE0FF"); CARD = Color.parseColor("#EEEEFF"); ITEM = Color.parseColor("#E1E2F6")
                TEXT = Color.parseColor("#1A1B2F"); SUB = Color.parseColor("#585B7A"); OFF = Color.parseColor("#B4B7D6")
            }
            4 -> {
                BG = Color.parseColor("#0B1511"); CARD = Color.parseColor("#13221B"); ITEM = Color.parseColor("#1D3228")
                TEXT = Color.WHITE; SUB = Color.parseColor("#8FB3A2"); OFF = Color.parseColor("#3F5A4D")
            }
            5 -> {
                BG = Color.parseColor("#1A1013"); CARD = Color.parseColor("#28171C"); ITEM = Color.parseColor("#3A2229")
                TEXT = Color.WHITE; SUB = Color.parseColor("#C8A0A8"); OFF = Color.parseColor("#6A4A52")
            }
            else -> {
                BG = Color.parseColor("#0E1224"); CARD = Color.parseColor("#1A2038"); ITEM = Color.parseColor("#262D4D")
                TEXT = Color.WHITE; SUB = Color.parseColor("#9AA3C7"); OFF = Color.parseColor("#4A5170")
            }
        }
        val mode = Prefs.mode(c)
        val onTv = mode == Prefs.MODE_TV || (mode == Prefs.MODE_AUTO &&
            (c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION)
        HILITE = Prefs.tvHighlight(c, onTv)
        ACCENT = accentColors[Prefs.accent(c)]
        ONACC = Color.WHITE
        FOCUS = if (light) Color.parseColor("#14172B") else Color.WHITE
        PICKED = blend(ITEM, ACCENT, if (light) 0.28f else 0.42f)
        GOOD = if (light) Color.parseColor("#14966A") else Color.parseColor("#2ECC8F")
        WARN = if (light) Color.parseColor("#C26A00") else Color.parseColor("#FFB347")
    }

    /** Status bar and navigation bar follow the theme. */
    @Suppress("DEPRECATION")
    fun styleWindow(a: Activity) {
        val w = a.window
        w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BG))
        w.statusBarColor = BG
        w.navigationBarColor = BG
        var f = 0
        if (light) {
            if (android.os.Build.VERSION.SDK_INT >= 23) f = f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (android.os.Build.VERSION.SDK_INT >= 26) f = f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        w.decorView.systemUiVisibility = f
    }

    /** Dialog builder whose look matches a light or dark theme. */
    fun builder(c: Context): android.app.AlertDialog.Builder {
        val st = if (light) android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Dialog_Alert
        return android.app.AlertDialog.Builder(c, st)
    }

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    fun lp(c: Context, top: Int = 0): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        p.topMargin = dp(c, top)
        return p
    }

    fun shape(c: Context, fill: Int, radiusDp: Int, strokeDp: Int, stroke: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(fill)
        g.cornerRadius = dp(c, radiusDp).toFloat()
        if (strokeDp > 0) g.setStroke(dp(c, strokeDp), stroke)
        return g
    }

    fun focusBg(c: Context, fill: Int, radius: Int = 12): StateListDrawable {
        val s = StateListDrawable()
        val focused = if (HILITE) {
            shape(c, blend(fill, FOCUS, 0.18f), radius, 5, if (fill == ACCENT) FOCUS else ACCENT)
        } else shape(c, fill, radius, 3, FOCUS)
        s.addState(intArrayOf(android.R.attr.state_focused), focused)
        s.addState(intArrayOf(android.R.attr.state_pressed), shape(c, ACCENT, radius, 3, FOCUS))
        s.addState(intArrayOf(), shape(c, fill, radius, 3, Color.TRANSPARENT))
        return s
    }

    fun label(c: Context, s: String, sp: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(c)
        t.text = s
        t.textSize = sp
        t.setTextColor(color)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        return t
    }

    fun card(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.VERTICAL
        val p = dp(c, 18)
        l.setPadding(p, p, p, p)
        l.background = shape(c, CARD, 16, 0, 0)
        return l
    }

    fun button(c: Context, s: String, primary: Boolean, onClick: () -> Unit): Button {
        val b = Button(c)
        b.text = s
        b.isAllCaps = false
        b.textSize = 16f
        b.setTextColor(if (primary) ONACC else TEXT)
        b.stateListAnimator = null
        b.background = focusBg(c, if (primary) ACCENT else ITEM)
        b.isFocusable = true
        b.setOnClickListener { onClick() }
        return b
    }

    /** One choice per row, with a round marker. Call styleOption again to change the marker. */
    fun option(c: Context, title: String, desc: String, selected: Boolean, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(c)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val p = dp(c, 14)
        row.setPadding(p, p, p, p)
        row.isFocusable = true
        row.isClickable = true
        row.setOnClickListener { onClick() }
        row.addView(View(c), LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)))
        val col = LinearLayout(c)
        col.orientation = LinearLayout.VERTICAL
        col.addView(label(c, title, 17f, TEXT, true))
        col.addView(label(c, desc, 13f, SUB))
        val cp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        cp.leftMargin = dp(c, 14)
        row.addView(col, cp)
        styleOption(row, selected)
        return row
    }

    fun styleOption(row: LinearLayout, selected: Boolean) {
        val c = row.context
        row.background = focusBg(c, if (selected) PICKED else ITEM)
        val dot = GradientDrawable()
        dot.shape = GradientDrawable.OVAL
        if (selected) {
            dot.setColor(ACCENT)
            dot.setStroke(dp(c, 4), ONACC)
        } else {
            dot.setColor(Color.TRANSPARENT)
            dot.setStroke(dp(c, 2), SUB)
        }
        row.getChildAt(0).background = dot
    }

    /** Row of equal buttons where one is highlighted. select(-1) highlights none. */
    class Chips(
        private val c: Context,
        names: List<String>,
        selected: Int,
        private val textSp: Float = 14f,
        private val onPick: (Int) -> Unit
    ) {
        val row = LinearLayout(c)
        private val btns = ArrayList<Button>()

        init {
            row.orientation = LinearLayout.HORIZONTAL
            for (i in names.indices) {
                val b = button(c, names[i], false) {
                    select(i)
                    onPick(i)
                }
                b.textSize = textSp
                b.isSingleLine = true
                b.minWidth = 0
                b.minimumWidth = 0
                b.setPadding(dp(c, 4), dp(c, 8), dp(c, 4), dp(c, 8))
                val p = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (i > 0) p.leftMargin = dp(c, 8)
                row.addView(b, p)
                btns.add(b)
            }
            select(selected)
        }

        fun select(sel: Int) {
            for (i in btns.indices) {
                btns[i].background = focusBg(c, if (i == sel) ACCENT else ITEM)
                btns[i].setTextColor(if (i == sel) ONACC else TEXT)
            }
        }
    }

    /** Title on the left, minus and plus buttons on the right. */
    fun stepper(c: Context, title: String, onMinus: () -> Unit, onPlus: () -> Unit): LinearLayout {
        val row = LinearLayout(c)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val t = label(c, title, 16f, TEXT, true)
        row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val minus = button(c, "-", false) { onMinus() }
        val plus = button(c, "+", true) { onPlus() }
        minus.textSize = 22f
        plus.textSize = 22f
        row.addView(minus, LinearLayout.LayoutParams(dp(c, 72), ViewGroup.LayoutParams.WRAP_CONTENT))
        val pp = LinearLayout.LayoutParams(dp(c, 72), ViewGroup.LayoutParams.WRAP_CONTENT)
        pp.leftMargin = dp(c, 10)
        row.addView(plus, pp)
        return row
    }

    /** A whole row you press to flip ON / OFF. */
    fun toggle(c: Context, title: String, desc: String, initial: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        var on = initial
        val row = LinearLayout(c)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val p = dp(c, 14)
        row.setPadding(p, p, p, p)
        row.background = focusBg(c, ITEM)
        row.isFocusable = true
        row.isClickable = true
        val col = LinearLayout(c)
        col.orientation = LinearLayout.VERTICAL
        col.addView(label(c, title, 17f, TEXT, true))
        col.addView(label(c, desc, 13f, SUB))
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val pill = label(c, "", 14f, Color.WHITE, true)
        pill.gravity = Gravity.CENTER
        pill.setPadding(dp(c, 16), dp(c, 6), dp(c, 16), dp(c, 6))
        row.addView(pill)
        fun draw() {
            pill.text = if (on) "ON" else "OFF"
            pill.background = shape(c, if (on) GOOD else OFF, 20, 0, 0)
        }
        draw()
        row.setOnClickListener {
            on = !on
            draw()
            onChange(on)
        }
        return row
    }

    /** Scrolling dark page, centered and not wider than 720dp. */
    fun scroller(a: Activity, content: LinearLayout): ScrollView {
        val frame = FrameLayout(a)
        val w = minOf(dp(a, 720), a.resources.displayMetrics.widthPixels)
        val fp = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        fp.gravity = Gravity.CENTER_HORIZONTAL
        frame.addView(content, fp)
        val sv = ScrollView(a)
        sv.setBackgroundColor(BG)
        sv.isFillViewport = true
        sv.addView(
            frame,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return sv
    }

    fun page(a: Activity, content: LinearLayout) {
        a.setContentView(scroller(a, content))
    }

    /** Text box. multi = several lines, monospace. */
    fun edit(c: Context, hint: String, text: String, multi: Boolean): EditText {
        val e = EditText(c)
        e.hint = hint
        e.setText(text)
        e.setTextColor(TEXT)
        e.setHintTextColor(SUB)
        e.textSize = 15f
        e.background = focusBg(c, ITEM)
        e.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10))
        if (multi) {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            e.minLines = 5
            e.gravity = Gravity.TOP or Gravity.START
            e.typeface = Typeface.MONOSPACE
            e.textSize = 13f
        } else {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            e.isSingleLine = true
        }
        return e
    }

    /** Round icon button: a square with a drawn icon. tint = 0 means the normal text colour. */
    fun iconBtn(c: Context, kind: Int, primary: Boolean, tint: Int, onClick: () -> Unit): FrameLayout {
        val f = FrameLayout(c)
        f.isFocusable = true
        f.isClickable = true
        f.background = focusBg(c, if (primary) ACCENT else ITEM)
        val col = if (tint != 0) tint else if (primary) ONACC else TEXT
        val iv = IconView(c, kind, col)
        val s = dp(c, 24)
        val p = FrameLayout.LayoutParams(s, s)
        p.gravity = Gravity.CENTER
        f.addView(iv, p)
        f.setOnClickListener {
            if (Prefs.haptic(c)) f.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        }
        return f
    }

    /** Thin progress bar. frac is 0..1. */
    class Meter(c: Context) : View(c) {
        var frac = 0f
            set(v) {
                field = v.coerceIn(0f, 1f)
                invalidate()
            }
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(cv: android.graphics.Canvas) {
            val h = height.toFloat()
            val w = width.toFloat()
            p.color = blend(ITEM, SUB, 0.25f)
            cv.drawRoundRect(android.graphics.RectF(0f, 0f, w, h), h / 2, h / 2, p)
            p.color = if (frac > 0.9f) WARN else ACCENT
            val fw = maxOf(h, w * frac)
            cv.drawRoundRect(android.graphics.RectF(0f, 0f, fw, h), h / 2, h / 2, p)
        }
    }
}
