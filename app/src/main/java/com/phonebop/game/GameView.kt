package com.phonebop.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** The whole game: rules, touch and motion handling, and all the drawing. */
class GameView(context: Context) : View(context) {

    // Hooks the activity fills in
    var speak: (String, Float) -> Unit = { _, _ -> }
    var vibrate: (Long) -> Unit = {}
    var saveBest: (Int) -> Unit = {}
    var synth: Synth? = null

    enum class State { MENU, PLAY, BETWEEN, INTRO, OVER }

    var state = State.MENU
        private set

    private var best = 0
    private var score = 0
    private var lives = 3
    private var streak = 0
    private var unlocked = Move.START_MOVES
    private var want: Move? = null
    private var last1: Move? = null
    private var last2: Move? = null
    private var windowMs = 3200L
    private var cmdAt = 0L
    private var deadline = 0L
    private var armedAt = 0L
    private var nextAt = 0L
    private var introMove: Move? = null
    private var overAt = 0L
    private var newBest = false
    private var missAt = -9999L
    private var hitAt = -9999L
    private var banner = ""
    private var bannerColor = Color.WHITE
    private var bannerAt = -9999L
    private var lastMissText = ""

    // touch
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var touchDone = false
    private var touching = false

    // motion
    private val grav = FloatArray(3)
    private var flipStage = 0
    private var tiltReady = false
    private var lastShake = 0L

    // visuals
    private val dp = resources.displayMetrics.density
    private val stars = List(70) { floatArrayOf(Random.nextFloat(), Random.nextFloat() * 0.6f, Random.nextFloat() * 6.28f, 0.5f + Random.nextFloat()) }
    private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val color: Int)
    private val parts = ArrayList<Spark>()
    private var lastFrame = 0L
    private var scroll = 0f
    private var bgShader: Shader? = null
    private var sunShader: Shader? = null
    private var glowShader: Shader? = null

    private val heavy: Typeface = Typeface.create(Typeface.create("sans-serif-black", Typeface.NORMAL), Typeface.ITALIC)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = heavy
        textAlign = Paint.Align.CENTER
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        color = Color.parseColor("#D9D2FF")
    }
    private val path = Path()
    private val rect = RectF()

    private val pink = Color.parseColor("#FF2E88")
    private val cyan = Color.parseColor("#2EF2FF")
    private val gold = Color.parseColor("#FFD23F")

    fun setBest(b: Int) { best = b }

    private fun now() = SystemClock.uptimeMillis()

    // ---------------------------------------------------------------- game rules

    fun startGame() {
        score = 0; lives = 3; streak = 0; unlocked = Move.START_MOVES
        windowMs = 3200L; last1 = null; last2 = null; want = null
        newBest = false; parts.clear()
        state = State.BETWEEN
        nextAt = now() + 1300
        banner = "GET READY"; bannerColor = cyan; bannerAt = now()
        synth?.sfx(Synth.START)
        synth?.bpm = 108f; synth?.intensity = 0f; synth?.musicOn = true
        speak("Let's bop!", 1.2f)
        invalidate()
    }

    fun stopGame() {
        if (state == State.MENU || state == State.OVER) return
        synth?.musicOn = false
        state = State.MENU
        invalidate()
    }

    private fun pool() = Move.unlockOrder.take(unlocked)

    private fun nextCommand(force: Move? = null) {
        val p = pool()
        var m: Move
        if (force != null) m = force else {
            do { m = p[Random.nextInt(p.size)] } while (p.size > 1 && m == last1 && m == last2)
        }
        last2 = last1; last1 = m; want = m
        flipStage = 0; tiltReady = abs(grav[0]) < 4f
        val t = now()
        cmdAt = t; armedAt = t + 220; deadline = t + windowMs
        state = State.PLAY
        val rate = 1.15f + min(score, 40) * 0.012f
        val hype = when {
            streak > 0 && streak % 10 == 0 -> listOf("On fire! ", "Unstoppable! ", "Legendary! ")[(streak / 10 - 1) % 3]
            else -> ""
        }
        speak(hype + m.say, rate)
    }

    private fun attempt(m: Move) {
        if (state != State.PLAY || now() < armedAt) return
        if (m != want) { miss("WRONG MOVE"); return }
        val t = now()
        score++; streak++
        hitAt = t
        burst(want!!.color, 46)
        synth?.sfx(Synth.HIT)
        vibrate(30)
        windowMs = max(1000L, (3200 * 0.965.pow(score)).toLong())
        synth?.bpm = 108f + min(score, 40) * 1.6f
        synth?.intensity = min(1f, score / 25f)

        if (streak % 5 == 0) {
            banner = listOf("NICE!", "GREAT!", "ON FIRE!", "AMAZING!", "UNSTOPPABLE!", "LEGENDARY!")[min(streak / 5 - 1, 5)]
            bannerColor = gold; bannerAt = t
        }
        if (streak % 15 == 0 && lives < 5) {
            lives++
            banner = "+1 LIFE"; bannerColor = Color.parseColor("#7CFF5B"); bannerAt = t
            synth?.sfx(Synth.LIFE)
        }

        if (score % Move.POINTS_PER_UNLOCK == 0 && unlocked < Move.unlockOrder.size) {
            introMove = Move.unlockOrder[unlocked]
            unlocked++
            state = State.INTRO
            nextAt = t + 2400
            synth?.sfx(Synth.NEW_MOVE)
            speak("New move! " + introMove!!.say, 1.15f)
        } else {
            state = State.BETWEEN
            nextAt = t + 320
        }
    }

    private fun miss(why: String) {
        val t = now()
        lives--; streak = 0
        missAt = t; lastMissText = why
        synth?.sfx(Synth.MISS)
        vibrate(280)
        if (lives <= 0) { gameOver(); return }
        state = State.BETWEEN
        nextAt = t + 1150
    }

    private fun gameOver() {
        state = State.OVER
        overAt = now()
        synth?.musicOn = false
        synth?.sfx(Synth.OVER)
        if (score > best) { best = score; newBest = true; saveBest(best) }
        speak(if (newBest) "Game over! New high score! $score!" else "Game over! You scored $score.", 1.05f)
    }

    // ---------------------------------------------------------------- input

    /** Volume buttons. Returns true when the game takes the press. */
    fun onButton(m: Move): Boolean {
        if (state == State.MENU || state == State.OVER) return false
        attempt(m)
        return true
    }

    fun buttonsCaptured() = state != State.MENU && state != State.OVER

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val t = now()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downAt = t; touchDone = false; touching = true
                if (state == State.MENU) { startGame(); touchDone = true }
                else if (state == State.OVER && t - overAt > 1300) { startGame(); touchDone = true }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!touchDone && hypot(e.x - downX, e.y - downY) > 70 * dp) {
                    touchDone = true
                    attempt(Move.SWIPE)
                }
            }
            MotionEvent.ACTION_UP -> {
                touching = false
                if (!touchDone && t - downAt < 400) attempt(Move.BOP)
                touchDone = true
            }
            MotionEvent.ACTION_CANCEL -> { touching = false; touchDone = true }
        }
        return true
    }

    private fun checkHold(t: Long) {
        if (touching && !touchDone && t - downAt > 600) {
            touchDone = true
            attempt(Move.HOLD)
        }
    }

    fun onAccel(x: Float, y: Float, z: Float) {
        val a = 0.85f
        grav[0] = a * grav[0] + (1 - a) * x
        grav[1] = a * grav[1] + (1 - a) * y
        grav[2] = a * grav[2] + (1 - a) * z
        if (state != State.PLAY) return
        val w = want ?: return
        when (w) {
            Move.FLIP -> {
                if (flipStage == 0 && grav[2] < -7f) { flipStage = 1; synth?.sfx(Synth.HALF); vibrate(15) }
                else if (flipStage == 1 && grav[2] > 7f) attempt(Move.FLIP)
            }
            Move.TILT -> {
                if (abs(grav[0]) < 4f) tiltReady = true
                if (tiltReady && abs(grav[0]) > 6.5f) attempt(Move.TILT)
            }
            Move.SHAKE -> {
                val lx = x - grav[0]; val ly = y - grav[1]; val lz = z - grav[2]
                val force = sqrt(lx * lx + ly * ly + lz * lz)
                val t = now()
                if (force > 15f && t - lastShake > 500) { lastShake = t; attempt(Move.SHAKE) }
            }
            else -> {}
        }
    }

    fun onGyro(x: Float, y: Float, z: Float) {
        if (state != State.PLAY || want != Move.TWIST) return
        val ay = abs(y)
        if (ay > 5.5f && ay > 1.4f * abs(x) && ay > 1.4f * abs(z)) attempt(Move.TWIST)
    }

    // ---------------------------------------------------------------- frame loop

    private fun update(t: Long, dt: Float) {
        when (state) {
            State.PLAY -> {
                checkHold(t)
                if (t >= deadline) miss("TOO SLOW")
            }
            State.BETWEEN -> if (t >= nextAt) nextCommand()
            State.INTRO -> if (t >= nextAt) nextCommand(introMove)
            else -> {}
        }
        val bpm = synth?.bpm ?: 100f
        scroll = (scroll + dt * bpm / 60f * (if (state == State.MENU || state == State.OVER) 0.35f else 1f)) % 1f

        val g = 900 * dp
        val iter = parts.iterator()
        while (iter.hasNext()) {
            val p = iter.next()
            p.x += p.vx * dt; p.y += p.vy * dt; p.vy += g * dt * 0.5f
            p.life -= dt * 1.3f
            if (p.life <= 0) iter.remove()
        }
    }

    private fun burst(color: Int, n: Int) {
        val cx = width / 2f; val cy = height * 0.47f
        repeat(n) {
            val ang = Random.nextFloat() * 6.283f
            val sp = (250 + Random.nextFloat() * 700) * dp
            parts.add(Spark(cx + cos(ang) * 40 * dp, cy + sin(ang) * 40 * dp, cos(ang) * sp, sin(ang) * sp, 1f, color))
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        bgShader = LinearGradient(0f, 0f, 0f, h * 0.62f,
            intArrayOf(Color.parseColor("#05010F"), Color.parseColor("#1B0638"), Color.parseColor("#4A0E52")),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        val r = w * 0.34f
        val hy = h * 0.62f
        sunShader = LinearGradient(0f, hy - r, 0f, hy,
            intArrayOf(Color.parseColor("#FFE45C"), Color.parseColor("#FF5E7E"), Color.parseColor("#C2187A")),
            null, Shader.TileMode.CLAMP)
        glowShader = RadialGradient(w / 2f, h * 0.47f, max(w, h) * 0.55f,
            intArrayOf(Color.argb(120, 255, 46, 136), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val t = now()
        val dt = if (lastFrame == 0L) 0.016f else min(0.05f, (t - lastFrame) / 1000f)
        lastFrame = t
        update(t, dt)

        val w = width.toFloat(); val h = height.toFloat()
        val kickAge = (System.nanoTime() - (synth?.lastKickNs ?: 0L)) / 1e9f
        val beat = if (synth?.musicOn == true) exp(-kickAge * 7f) else 0f

        // screen shake after a miss
        val missAge = (t - missAt) / 1000f
        c.save()
        if (missAge < 0.4f) {
            val k = (1 - missAge / 0.4f) * 14 * dp
            c.translate((Random.nextFloat() - 0.5f) * k, (Random.nextFloat() - 0.5f) * k)
        }

        drawBackground(c, w, h, t, beat)

        when (state) {
            State.MENU -> drawMenu(c, w, h, t)
            State.OVER -> drawOver(c, w, h, t)
            State.INTRO -> drawIntro(c, w, h, t)
            else -> drawPlay(c, w, h, t, beat)
        }

        // particles
        for (p in parts) {
            fill.color = p.color
            fill.alpha = (255 * min(1f, p.life)).toInt()
            c.drawCircle(p.x, p.y, 4 * dp * p.life + 1.5f * dp, fill)
        }
        fill.alpha = 255

        if (state != State.MENU) drawHud(c, w, h)
        drawBanner(c, w, h, t)

        // red flash on a miss, green flash on a hit
        if (missAge < 0.35f) {
            fill.color = Color.argb((150 * (1 - missAge / 0.35f)).toInt(), 255, 20, 60)
            c.drawRect(0f, 0f, w, h, fill)
        }
        val hitAge = (t - hitAt) / 1000f
        if (hitAge < 0.2f) {
            fill.color = Color.argb((60 * (1 - hitAge / 0.2f)).toInt(), 255, 255, 255)
            c.drawRect(0f, 0f, w, h, fill)
        }
        c.restore()
        postInvalidateOnAnimation()
    }

    // ---------------------------------------------------------------- drawing

    private fun drawBackground(c: Canvas, w: Float, h: Float, t: Long, beat: Float) {
        fill.shader = bgShader
        c.drawRect(0f, 0f, w, h, fill)
        fill.shader = null

        // stars
        for (s in stars) {
            val tw = 0.5f + 0.5f * sin(t / 600f * s[3] + s[2])
            fill.color = Color.argb((60 + 160 * tw).toInt(), 255, 255, 255)
            c.drawCircle(s[0] * w, s[1] * h, (0.8f + tw) * dp, fill)
        }

        // the sun with its stripes
        val hy = h * 0.62f
        val r = w * 0.34f
        c.save()
        c.clipRect(0f, 0f, w, hy)
        fill.shader = sunShader
        fill.alpha = if (state == State.MENU || state == State.OVER) 255 else 150
        c.drawCircle(w / 2, hy, r * (1 + beat * 0.03f), fill)
        fill.shader = null; fill.alpha = 255
        fill.color = Color.parseColor("#2A0840")
        var y = hy - r * 0.5f
        var gap = 3f * dp
        while (y < hy) {
            c.drawRect(0f, y, w, y + gap, fill)
            gap += 1.4f * dp
            y += gap * 2.4f
        }
        c.restore()

        // pulsing glow on the beat
        if (beat > 0.01f) {
            fill.shader = glowShader
            fill.alpha = (255 * beat * 0.8f).toInt()
            c.drawRect(0f, 0f, w, h, fill)
            fill.shader = null; fill.alpha = 255
        }

        // neon grid floor
        fill.color = Color.parseColor("#0B0118")
        c.drawRect(0f, hy, w, h, fill)
        stroke.color = pink
        stroke.strokeWidth = 1.6f * dp
        val lines = 14
        for (i in 0 until lines) {
            val z = ((i + scroll) / lines)
            val yy = hy + (h - hy) * z * z
            stroke.alpha = (40 + 200 * z).toInt()
            c.drawLine(0f, yy, w, yy, stroke)
        }
        stroke.alpha = 150
        for (i in -10..10) {
            val xb = w / 2 + i * w * 0.16f
            c.drawLine(w / 2 + i * w * 0.012f, hy, xb, h, stroke)
        }
        stroke.alpha = 255
        // horizon glow line
        glowLine(c, 0f, hy, w, hy, cyan, 2f * dp)
    }

    private fun glowLine(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.alpha = 45; stroke.strokeWidth = width * 4; c.drawLine(x0, y0, x1, y1, stroke)
        stroke.alpha = 110; stroke.strokeWidth = width * 2; c.drawLine(x0, y0, x1, y1, stroke)
        stroke.alpha = 255; stroke.strokeWidth = width; c.drawLine(x0, y0, x1, y1, stroke)
    }

    private fun glowPath(c: Canvas, p: Path, color: Int, width: Float) {
        stroke.color = color
        stroke.alpha = 45; stroke.strokeWidth = width * 3.5f; c.drawPath(p, stroke)
        stroke.alpha = 110; stroke.strokeWidth = width * 2f; c.drawPath(p, stroke)
        stroke.alpha = 255; stroke.strokeWidth = width; c.drawPath(p, stroke)
        stroke.color = Color.WHITE; stroke.alpha = 170; stroke.strokeWidth = width * 0.35f; c.drawPath(p, stroke)
        stroke.alpha = 255
    }

    private fun neonText(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, maxW: Float) {
        text.textSize = size
        val mw = text.measureText(s)
        if (mw > maxW) text.textSize = size * maxW / mw
        text.color = color
        text.setShadowLayer(14 * dp, 0f, 0f, color)
        c.drawText(s, x, y, text)
        text.setShadowLayer(4 * dp, 0f, 0f, color)
        text.color = Color.WHITE
        text.alpha = 235
        c.drawText(s, x, y, text)
        text.clearShadowLayer()
        text.alpha = 255
    }

    private fun drawMenu(c: Canvas, w: Float, h: Float, t: Long) {
        val flick = if ((t / 90) % 37 == 0L) 0.4f else 1f
        neonText(c, "PHONE", w / 2, h * 0.2f, 72 * dp, cyan, w * 0.86f)
        text.alpha = 255
        val pc = Color.argb((255 * flick).toInt(), 255, 46, 136)
        neonText(c, "BOP", w / 2, h * 0.2f + 84 * dp, 104 * dp, pc, w * 0.86f)

        val pulse = 0.6f + 0.4f * sin(t / 260f)
        small.textSize = 15 * dp
        small.alpha = 255
        c.drawText("BEST  $best", w / 2, h * 0.43f, small)

        neonText(c, "TAP TO START", w / 2, h * 0.75f, 34 * dp, Color.argb((255 * pulse).toInt(), 255, 210, 63), w * 0.86f)
        small.textSize = 14 * dp
        c.drawText("Set your volume first.", w / 2, h * 0.82f, small)
        c.drawText("During a game the volume buttons are controls.", w / 2, h * 0.82f + 20 * dp, small)
        c.drawText("New moves unlock as you score.", w / 2, h * 0.82f + 40 * dp, small)
    }

    private fun drawOver(c: Canvas, w: Float, h: Float, t: Long) {
        neonText(c, "GAME OVER", w / 2, h * 0.2f, 56 * dp, pink, w * 0.9f)
        neonText(c, "$score", w / 2, h * 0.42f, 130 * dp, Color.WHITE, w * 0.8f)
        small.textSize = 16 * dp
        c.drawText(if (score == 1) "POINT" else "POINTS", w / 2, h * 0.42f + 30 * dp, small)
        if (newBest) {
            val p = 0.7f + 0.3f * sin(t / 150f)
            neonText(c, "NEW HIGH SCORE!", w / 2, h * 0.53f, 30 * dp, Color.argb((255 * p).toInt(), 255, 210, 63), w * 0.9f)
        } else {
            c.drawText("BEST  $best", w / 2, h * 0.52f, small)
        }
        if (t - overAt > 1300) {
            val pulse = 0.6f + 0.4f * sin(t / 260f)
            neonText(c, "TAP TO PLAY AGAIN", w / 2, h * 0.78f, 28 * dp, Color.argb((255 * pulse).toInt(), 46, 242, 255), w * 0.9f)
        }
    }

    private fun drawIntro(c: Canvas, w: Float, h: Float, t: Long) {
        val m = introMove ?: return
        val age = (t - (nextAt - 2400)) / 1000f
        neonText(c, "NEW MOVE!", w / 2, h * 0.2f, 40 * dp, gold, w * 0.9f)
        val cx = w / 2; val cy = h * 0.45f
        val r = min(w, h) * 0.24f
        val s = 1f + 0.25f * exp(-age * 6f)
        c.save(); c.scale(s, s, cx, cy)
        drawIcon(c, m, cx, cy, r, t)
        c.restore()
        neonText(c, m.label, w / 2, h * 0.68f, 52 * dp, m.color, w * 0.9f)
        small.textSize = 18 * dp
        c.drawText(m.hint, w / 2, h * 0.68f + 34 * dp, small)
    }

    private fun drawPlay(c: Canvas, w: Float, h: Float, t: Long, beat: Float) {
        val cx = w / 2; val cy = h * 0.47f
        val r = min(w, h) * 0.3f
        val m = want

        // timer ring
        val left = if (state == State.PLAY) max(0f, (deadline - t).toFloat() / windowMs) else 0f
        rect.set(cx - r, cy - r, cx + r, cy + r)
        stroke.color = Color.parseColor("#2A1450")
        stroke.alpha = 255
        stroke.strokeWidth = 14 * dp
        c.drawOval(rect, stroke)
        if (m != null && state == State.PLAY) {
            val danger = left < 0.3f
            val col = if (danger && (t / 120) % 2 == 0L) Color.parseColor("#FF2E4D") else m.color
            path.reset()
            path.addArc(rect, -90f, 360f * left)
            glowPath(c, path, col, 10 * dp)
        }

        // the move picture
        if (m != null && (state == State.PLAY || (t - hitAt) < 300)) {
            val age = (t - cmdAt) / 1000f
            val s = 1f + 0.35f * exp(-age * 10f) + beat * 0.03f
            c.save(); c.scale(s, s, cx, cy)
            drawIcon(c, m, cx, cy, r * 0.62f, t)
            c.restore()
        }

        // command words
        if (state == State.PLAY && m != null) {
            val age = (t - cmdAt) / 1000f
            val s = 1f + 0.5f * exp(-age * 12f)
            c.save(); c.scale(s, s, cx, h * 0.2f)
            neonText(c, m.label, cx, h * 0.2f, 58 * dp, m.color, w * 0.9f)
            c.restore()
            small.textSize = 17 * dp
            c.drawText(m.hint, cx, cy + r + 44 * dp, small)
        } else if (state == State.BETWEEN && (t - missAt) < 1150) {
            neonText(c, lastMissText, cx, h * 0.2f, 50 * dp, Color.parseColor("#FF2E4D"), w * 0.9f)
        }

        if (streak >= 3 && state != State.INTRO) {
            small.textSize = 15 * dp
            small.color = gold
            c.drawText("STREAK $streak", cx, cy + r + 70 * dp, small)
            small.color = Color.parseColor("#D9D2FF")
        }
    }

    private fun drawHud(c: Canvas, w: Float, h: Float) {
        val top = 52 * dp
        text.textSize = 34 * dp
        text.textAlign = Paint.Align.LEFT
        text.color = Color.WHITE
        text.setShadowLayer(10 * dp, 0f, 0f, cyan)
        c.drawText("$score", 20 * dp, top, text)
        text.clearShadowLayer()
        text.textAlign = Paint.Align.CENTER
        small.textAlign = Paint.Align.LEFT
        small.textSize = 12 * dp
        c.drawText("SCORE", 21 * dp, top + 16 * dp, small)
        small.textAlign = Paint.Align.RIGHT
        c.drawText("BEST $best", w - 20 * dp, top + 16 * dp, small)
        small.textAlign = Paint.Align.CENTER

        // hearts
        val size = 13 * dp
        for (i in 0 until max(lives, 3)) {
            val x = w - 26 * dp - i * (size * 2.4f)
            heart(c, x, top - 12 * dp, size, if (i < lives) pink else Color.parseColor("#3A2160"))
        }
    }

    private fun heart(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
        path.reset()
        path.moveTo(x, y + s * 0.9f)
        path.cubicTo(x - s * 1.6f, y - s * 0.2f, x - s * 0.7f, y - s * 1.3f, x, y - s * 0.4f)
        path.cubicTo(x + s * 0.7f, y - s * 1.3f, x + s * 1.6f, y - s * 0.2f, x, y + s * 0.9f)
        path.close()
        fill.color = color
        fill.setShadowLayer(6 * dp, 0f, 0f, color)
        c.drawPath(path, fill)
        fill.clearShadowLayer()
    }

    private fun drawBanner(c: Canvas, w: Float, h: Float, t: Long) {
        val age = (t - bannerAt) / 1000f
        if (age > 1.1f) return
        val a = if (age < 0.8f) 1f else 1 - (age - 0.8f) / 0.3f
        val y = h * 0.32f - age * 30 * dp
        val s = 1f + 0.4f * exp(-age * 10f)
        c.save(); c.scale(s, s, w / 2, y)
        neonText(c, banner, w / 2, y, 40 * dp, Color.argb((255 * a).toInt(), Color.red(bannerColor), Color.green(bannerColor), Color.blue(bannerColor)), w * 0.9f)
        c.restore()
    }

    // A neon picture of each move
    private fun phone(cx: Float, cy: Float, s: Float, angle: Float = 0f) {
        val pw = s * 0.55f; val ph = s * 1.0f
        path.reset()
        rect.set(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2)
        path.addRoundRect(rect, s * 0.1f, s * 0.1f, Path.Direction.CW)
        path.moveTo(cx - s * 0.08f, cy + ph / 2 - s * 0.09f)
        path.lineTo(cx + s * 0.08f, cy + ph / 2 - s * 0.09f)
        if (angle != 0f) {
            val mtx = android.graphics.Matrix()
            mtx.setRotate(angle, cx, cy)
            path.transform(mtx)
        }
    }

    private fun drawIcon(c: Canvas, m: Move, cx: Float, cy: Float, s: Float, t: Long) {
        val lw = s * 0.07f
        val col = m.color
        when (m) {
            Move.VOL_UP, Move.VOL_DOWN -> {
                phone(cx - s * 0.15f, cy, s)
                glowPath(c, path, Color.parseColor("#BFB3FF"), lw * 0.8f)
                val ex = cx - s * 0.15f + s * 0.275f + lw * 1.2f
                val up = m == Move.VOL_UP
                val by = if (up) cy - s * 0.3f else cy - s * 0.05f
                val other = if (up) cy - s * 0.05f else cy - s * 0.3f
                glowLine(c, ex, other, ex, other + s * 0.17f, Color.parseColor("#6A5A99"), lw)
                val blink = (t / 160) % 2 == 0L
                glowLine(c, ex, by, ex, by + s * 0.17f, if (blink) col else Color.WHITE, lw * 1.3f)
                // arrow
                val ax = cx + s * 0.55f
                path.reset()
                if (up) {
                    path.moveTo(ax, cy + s * 0.3f); path.lineTo(ax, cy - s * 0.3f)
                    path.moveTo(ax - s * 0.18f, cy - s * 0.12f); path.lineTo(ax, cy - s * 0.3f); path.lineTo(ax + s * 0.18f, cy - s * 0.12f)
                } else {
                    path.moveTo(ax, cy - s * 0.3f); path.lineTo(ax, cy + s * 0.3f)
                    path.moveTo(ax - s * 0.18f, cy + s * 0.12f); path.lineTo(ax, cy + s * 0.3f); path.lineTo(ax + s * 0.18f, cy + s * 0.12f)
                }
                glowPath(c, path, col, lw)
            }
            Move.SHAKE -> {
                val jig = sin(t / 35f) * s * 0.06f
                phone(cx + jig, cy, s)
                glowPath(c, path, col, lw)
                for (side in listOf(-1f, 1f)) {
                    for (k in 0..1) {
                        val x0 = cx + side * (s * 0.42f + k * s * 0.16f)
                        path.reset()
                        path.moveTo(x0, cy - s * 0.25f)
                        path.lineTo(x0 + side * s * 0.08f, cy - s * 0.08f)
                        path.lineTo(x0 - side * s * 0.02f, cy + s * 0.08f)
                        path.lineTo(x0 + side * s * 0.06f, cy + s * 0.25f)
                        glowPath(c, path, col, lw * 0.8f)
                    }
                }
            }
            Move.BOP -> {
                val p = ((t % 900) / 900f)
                path.reset(); path.addCircle(cx, cy, s * (0.25f + p * 0.6f), Path.Direction.CW)
                stroke.alpha = 255
                glowPath(c, path, Color.argb((255 * (1 - p)).toInt(), Color.red(col), Color.green(col), Color.blue(col)), lw)
                fill.color = col
                fill.setShadowLayer(20 * dp, 0f, 0f, col)
                c.drawCircle(cx, cy, s * 0.24f, fill)
                fill.clearShadowLayer()
                fill.color = Color.WHITE
                c.drawCircle(cx, cy, s * 0.12f, fill)
            }
            Move.FLIP -> {
                val ang = (t % 1400) / 1400f * 360f
                val sc = cos(Math.toRadians(ang.toDouble())).toFloat()
                c.save(); c.scale(1f, max(0.08f, abs(sc)), cx, cy)
                phone(cx, cy, s * 0.9f)
                glowPath(c, path, if (sc >= 0) col else Color.WHITE, lw)
                c.restore()
                path.reset()
                rect.set(cx - s * 0.75f, cy - s * 0.75f, cx + s * 0.75f, cy + s * 0.75f)
                path.addArc(rect, 200f, 140f)
                glowPath(c, path, col, lw * 0.8f)
                path.reset()
                val ex = cx + s * 0.75f * cos(Math.toRadians(340.0)).toFloat()
                val ey = cy + s * 0.75f * sin(Math.toRadians(340.0)).toFloat()
                path.moveTo(ex - s * 0.18f, ey - s * 0.05f); path.lineTo(ex, ey); path.lineTo(ex - s * 0.02f, ey + s * 0.18f)
                glowPath(c, path, col, lw * 0.8f)
            }
            Move.SWIPE -> {
                val p = (t % 800) / 800f
                val x = cx - s * 0.5f + p * s
                path.reset()
                path.moveTo(cx - s * 0.7f, cy); path.lineTo(cx + s * 0.7f, cy)
                path.moveTo(cx + s * 0.42f, cy - s * 0.28f); path.lineTo(cx + s * 0.7f, cy); path.lineTo(cx + s * 0.42f, cy + s * 0.28f)
                glowPath(c, path, col, lw * 1.2f)
                fill.color = Color.WHITE
                fill.setShadowLayer(16 * dp, 0f, 0f, col)
                c.drawCircle(x, cy - s * 0.42f, s * 0.12f, fill)
                fill.clearShadowLayer()
            }
            Move.TWIST -> {
                val a = sin(t / 160f) * 35f
                phone(cx, cy, s * 0.9f, a)
                glowPath(c, path, col, lw)
                path.reset()
                rect.set(cx - s * 0.72f, cy - s * 0.72f, cx + s * 0.72f, cy + s * 0.72f)
                path.addArc(rect, -60f, 120f)
                path.addArc(rect, 120f, 120f)
                glowPath(c, path, col, lw * 0.8f)
            }
            Move.HOLD -> {
                val held = if (touching && state == State.PLAY) min(1f, (now() - downAt) / 600f) else 0f
                fill.color = col
                fill.setShadowLayer(18 * dp, 0f, 0f, col)
                c.drawCircle(cx, cy, s * 0.3f, fill)
                fill.clearShadowLayer()
                path.reset()
                rect.set(cx - s * 0.6f, cy - s * 0.6f, cx + s * 0.6f, cy + s * 0.6f)
                path.addArc(rect, -90f, 360f * max(held, 0.02f))
                glowPath(c, path, Color.WHITE, lw)
                small.textSize = s * 0.2f
                small.color = Color.parseColor("#1A0630")
                c.drawText("HOLD", cx, cy + s * 0.07f, small)
                small.color = Color.parseColor("#D9D2FF")
            }
            Move.TILT -> {
                val a = sin(t / 300f) * 40f
                phone(cx, cy + s * 0.05f, s * 0.9f, a)
                glowPath(c, path, col, lw)
                path.reset()
                rect.set(cx - s * 0.8f, cy - s * 0.8f, cx + s * 0.8f, cy + s * 0.8f)
                path.addArc(rect, 200f, 40f)
                path.addArc(rect, 300f, 40f)
                glowPath(c, path, col, lw * 0.8f)
            }
        }
    }
}
