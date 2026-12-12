package com.example.padbridge

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Live picture of the physical controller (what Android receives, before remapping). */
class PadView(ctx: Context) : View(ctx) {
    var state: GamepadState? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(wSpec), context.dp(210))
    }

    private fun dot(c: Canvas, x: Float, y: Float, r: Float, on: Boolean, label: String? = null) {
        p.style = Paint.Style.FILL
        p.color = if (on) Ui.ACCENT else Ui.CARD2
        c.drawCircle(x, y, r, p)
        if (label != null) {
            txt.textSize = r * 1.0f
            txt.color = if (on) Color.WHITE else Ui.MUTED
            c.drawText(label, x, y + r * 0.35f, txt)
        }
    }

    private fun bar(c: Canvas, l: Float, t: Float, r: Float, b: Float, frac: Float) {
        val rad = (b - t) / 2f
        p.style = Paint.Style.FILL
        p.color = Ui.CARD2
        c.drawRoundRect(RectF(l, t, r, b), rad, rad, p)
        if (frac > 0.02f) {
            p.color = Ui.ACCENT
            c.drawRoundRect(RectF(l, t, l + (r - l) * frac.coerceAtMost(1f), b), rad, rad, p)
        }
    }

    private fun stick(c: Canvas, cx: Float, cy: Float, r: Float, x: Float, y: Float, down: Boolean) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = r * 0.12f
        p.color = Ui.CARD2
        c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.FILL
        p.color = if (down) Ui.ACCENT else Ui.MUTED
        c.drawCircle(cx + x * r * 0.6f, cy + y * r * 0.6f, r * 0.42f, p)
    }

    private fun arm(c: Canvas, cx: Float, cy: Float, w: Float, h: Float, on: Boolean) {
        p.style = Paint.Style.FILL
        p.color = if (on) Ui.ACCENT else Ui.CARD2
        c.drawRoundRect(RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), w / 4, w / 4, p)
    }

    override fun onDraw(c: Canvas) {
        val s = state ?: return
        val w = width.toFloat()
        val h = height.toFloat()

        // triggers and shoulders
        val bh = h * 0.07f
        bar(c, w * 0.05f, h * 0.04f, w * 0.30f, h * 0.04f + bh, s.ltRaw)
        bar(c, w * 0.05f, h * 0.14f, w * 0.30f, h * 0.14f + bh, if (s.rawPressed(4)) 1f else 0f)
        bar(c, w * 0.70f, h * 0.04f, w * 0.95f, h * 0.04f + bh, s.rtRaw)
        bar(c, w * 0.70f, h * 0.14f, w * 0.95f, h * 0.14f + bh, if (s.rawPressed(5)) 1f else 0f)

        // left stick, d-pad
        stick(c, w * 0.20f, h * 0.48f, h * 0.17f, s.lx, s.ly, s.rawPressed(10))
        val dx = w * 0.37f
        val dy = h * 0.76f
        val a = h * 0.06f
        arm(c, dx, dy - a * 1.4f, a * 1.3f, a * 1.7f, s.dirY == -1)
        arm(c, dx, dy + a * 1.4f, a * 1.3f, a * 1.7f, s.dirY == 1)
        arm(c, dx - a * 1.4f, dy, a * 1.7f, a * 1.3f, s.dirX == -1)
        arm(c, dx + a * 1.4f, dy, a * 1.7f, a * 1.3f, s.dirX == 1)

        // centre buttons
        dot(c, w * 0.42f, h * 0.45f, h * 0.04f, s.rawPressed(8))
        dot(c, w * 0.50f, h * 0.36f, h * 0.05f, s.rawPressed(12))
        dot(c, w * 0.58f, h * 0.45f, h * 0.04f, s.rawPressed(9))

        // face buttons and right stick
        val fx = w * 0.80f
        val fy = h * 0.46f
        val d = h * 0.13f
        val r = h * 0.075f
        dot(c, fx, fy + d, r, s.rawPressed(0), "A")
        dot(c, fx + d, fy, r, s.rawPressed(1), "B")
        dot(c, fx - d, fy, r, s.rawPressed(2), "X")
        dot(c, fx, fy - d, r, s.rawPressed(3), "Y")
        stick(c, w * 0.63f, h * 0.76f, h * 0.15f, s.rx, s.ry, s.rawPressed(11))
    }
}
