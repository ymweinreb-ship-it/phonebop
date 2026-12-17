package com.phonebop.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** The countdown ring with a picture of the move in the middle. */
class RingView(context: Context) : View(context) {

    var progress = 1f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }

    var move: Move? = null
        set(v) { field = v; invalidate() }

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#2E2350")
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val box = RectF()
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val stroke = s * 0.07f
        track.strokeWidth = stroke
        arc.strokeWidth = stroke
        val r = s / 2f - stroke
        box.set(cx - r, cy - r, cx + r, cy + r)
        c.drawOval(box, track)

        val m = move ?: return
        arc.color = m.color
        c.drawArc(box, -90f, 360f * progress, false, arc)

        // phone body
        val pw = s * 0.26f
        val ph = s * 0.46f
        fill.color = Color.parseColor("#E6E0F5")
        box.set(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2)
        c.drawRoundRect(box, s * 0.04f, s * 0.04f, fill)
        fill.color = Color.parseColor("#1A1033")
        val inset = s * 0.025f
        box.set(cx - pw / 2 + inset, cy - ph / 2 + inset * 2, cx + pw / 2 - inset, cy + ph / 2 - inset * 2)
        c.drawRect(box, fill)

        val edge = cx + pw / 2
        val btnW = s * 0.035f
        val btnH = s * 0.09f
        fill.color = Color.parseColor("#8A80A8")
        line.color = m.color
        line.strokeWidth = s * 0.03f

        when (m) {
            Move.VOL_UP, Move.VOL_DOWN -> {
                val upTop = cy - ph / 2 + ph * 0.18f
                val downTop = upTop + btnH + s * 0.02f
                // side buttons, the active one lit
                fill.color = if (m == Move.VOL_UP) m.color else Color.parseColor("#8A80A8")
                box.set(edge, upTop, edge + btnW, upTop + btnH); c.drawRect(box, fill)
                fill.color = if (m == Move.VOL_DOWN) m.color else Color.parseColor("#8A80A8")
                box.set(edge, downTop, edge + btnW, downTop + btnH); c.drawRect(box, fill)
                // arrow on screen
                val a = s * 0.08f
                path.reset()
                if (m == Move.VOL_UP) {
                    path.moveTo(cx, cy + a); path.lineTo(cx, cy - a)
                    path.moveTo(cx - a * 0.7f, cy - a * 0.3f); path.lineTo(cx, cy - a); path.lineTo(cx + a * 0.7f, cy - a * 0.3f)
                } else {
                    path.moveTo(cx, cy - a); path.lineTo(cx, cy + a)
                    path.moveTo(cx - a * 0.7f, cy + a * 0.3f); path.lineTo(cx, cy + a); path.lineTo(cx + a * 0.7f, cy + a * 0.3f)
                }
                c.drawPath(path, line)
            }
            Move.SHAKE -> {
                // motion marks on both sides
                for (side in listOf(-1f, 1f)) {
                    val x0 = cx + side * (pw / 2 + s * 0.06f)
                    val x1 = cx + side * (pw / 2 + s * 0.12f)
                    path.reset()
                    path.moveTo(x0, cy - s * 0.12f); path.lineTo(x1, cy); path.lineTo(x0, cy + s * 0.12f)
                    c.drawPath(path, line)
                }
                fill.color = m.color
                c.drawCircle(cx, cy, s * 0.05f, fill)
            }
        }
    }
}
