package com.example.padbridge

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Tiny dependency-free UI kit: dark theme, rounded cards, accent buttons. */
object Ui {
    val BG = Color.parseColor("#0E1116")
    val CARD = Color.parseColor("#181C23")
    val CARD2 = Color.parseColor("#252B36")
    val ACCENT = Color.parseColor("#4F8CFF")
    val TEXT = Color.parseColor("#E8EAF0")
    val MUTED = Color.parseColor("#8A93A6")
    val GOOD = Color.parseColor("#35C46B")
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.rounded(fill: Int, radiusDp: Int = 16, stroke: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != 0) setStroke(dp(2), stroke)
    }

fun Context.tv(s: String, sp: Float = 15f, color: Int = Ui.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = s
        textSize = sp
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Ui.CARD)
    setPadding(dp(16), dp(16), dp(16), dp(16))
}

fun Context.button(label: String, primary: Boolean = true, onClick: () -> Unit): Button =
    Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(if (primary) Color.WHITE else Ui.TEXT)
        background = rounded(if (primary) Ui.ACCENT else Ui.CARD2, 12)
        stateListAnimator = null
        minHeight = dp(48)
        minimumHeight = dp(48)
        setOnClickListener { onClick() }
    }

/** Adds [v] with margins. weight > 0 gives it a share of a horizontal row. */
fun LinearLayout.put(
    v: View,
    top: Int = 0,
    left: Int = 0,
    weight: Float = 0f,
    width: Int = ViewGroup.LayoutParams.MATCH_PARENT,
    height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
) {
    val lp = if (weight > 0f) LinearLayout.LayoutParams(0, height, weight)
    else LinearLayout.LayoutParams(width, height)
    lp.topMargin = context.dp(top)
    lp.leftMargin = context.dp(left)
    addView(v, lp)
}

fun Activity.styleWindow() {
    window.statusBarColor = Ui.BG
    window.navigationBarColor = Ui.BG
}

fun Activity.screen(content: View): ScrollView = ScrollView(this).apply {
    setBackgroundColor(Ui.BG)
    fitsSystemWindows = true
    addView(content)
}

fun Activity.page(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(20), dp(24), dp(20), dp(32))
}
