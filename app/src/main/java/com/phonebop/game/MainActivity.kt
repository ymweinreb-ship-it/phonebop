package com.phonebop.game

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

enum class Move(val say: String, val label: String, val hint: String, val color: Int) {
    VOL_UP("Volume up!", "VOLUME UP", "Press the volume UP button", Color.parseColor("#FFCF1F")),
    VOL_DOWN("Volume down!", "VOLUME DOWN", "Press the volume DOWN button", Color.parseColor("#1FD1FF")),
    SHAKE("Shake it!", "SHAKE IT", "Shake the phone hard", Color.parseColor("#FF3D7F"))
}

class MainActivity : Activity(), SensorEventListener, TextToSpeech.OnInitListener {

    private enum class State { IDLE, PLAYING, BETWEEN }

    private val bg = Color.parseColor("#1A1033")
    private val good = Color.parseColor("#0F5A3A")
    private val bad = Color.parseColor("#7A0F2A")

    private lateinit var root: LinearLayout
    private lateinit var scoreText: TextView
    private lateinit var bestText: TextView
    private lateinit var livesText: TextView
    private lateinit var cmdText: TextView
    private lateinit var hintText: TextView
    private lateinit var ring: RingView
    private lateinit var startButton: Button

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var tone: ToneGenerator? = null
    private var vibrator: Vibrator? = null
    private lateinit var sensors: SensorManager
    private var accel: Sensor? = null
    private var linear = false
    private val grav = FloatArray(3)

    private var state = State.IDLE
    private var want: Move? = null
    private var last1: Move? = null
    private var last2: Move? = null
    private var windowMs = 3000L
    private var deadline = 0L
    private var armedAt = 0L
    private var lastShake = 0L
    private var score = 0
    private var lives = 3
    private var best = 0

    private val ticker = object : Runnable {
        override fun run() {
            if (state != State.PLAYING) return
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0) {
                ring.progress = 0f
                miss("Too slow!")
                return
            }
            ring.progress = left.toFloat() / windowMs
            handler.postDelayed(this, 16)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        volumeControlStream = AudioManager.STREAM_MUSIC

        best = getPreferences(Context.MODE_PRIVATE).getInt("best", 0)
        buildUi()

        tts = TextToSpeech(this, this)
        tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 80) } catch (e: Exception) { null }
        @Suppress("DEPRECATION")
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accel = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        linear = accel != null
        if (accel == null) accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun label(size: Float, color: Int = Color.WHITE, bold: Boolean = true) = TextView(this).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = if (bold) Typeface.create("sans-serif-black", Typeface.BOLD) else Typeface.DEFAULT
        gravity = Gravity.CENTER
    }

    private fun stat(name: String, value: TextView) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(label(14f, Color.parseColor("#CCC3E6"), false).apply { text = name })
        addView(value)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun buildUi() {
        val pad = dp(20f).toInt()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(bg)
            setPadding(pad, pad * 2, pad, pad)
        }

        root.addView(label(40f).apply {
            text = "PHONE BOP"
            setTextColor(Color.parseColor("#FFCF1F"))
        })

        scoreText = label(28f).apply { text = "0" }
        bestText = label(28f).apply { text = best.toString() }
        livesText = label(28f).apply { text = "3" }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, pad, 0, 0)
            addView(stat("Score", scoreText))
            addView(stat("Best", bestText))
            addView(stat("Lives", livesText))
        })

        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        cmdText = label(46f).apply { text = "Ready?" }
        middle.addView(cmdText)

        ring = RingView(this)
        val size = (minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) * 0.62f).toInt()
        middle.addView(ring, LinearLayout.LayoutParams(size, size).apply {
            topMargin = pad
            bottomMargin = pad
        })

        hintText = label(18f, Color.parseColor("#E6E0F5"), false).apply {
            text = "Set your volume now. Once the game starts, the volume buttons are game buttons."
        }
        middle.addView(hintText)
        root.addView(middle)

        startButton = Button(this).apply {
            text = "START"
            setTextColor(bg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            background = GradientDrawable().apply {
                cornerRadius = dp(40f)
                setColor(Color.parseColor("#FFCF1F"))
            }
            setPadding(pad * 2, pad / 2, pad * 2, pad / 2)
            setOnClickListener { startGame() }
        }
        root.addView(startButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(64f).toInt()))

        setContentView(root)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.setLanguage(Locale.US)
            tts?.setSpeechRate(1.3f)
            tts?.setPitch(1.25f)
            ttsReady = true
        }
    }

    private fun say(text: String) {
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "bop")
    }

    private fun beep(type: Int, ms: Int) {
        try { tone?.startTone(type, ms) } catch (_: Exception) {}
    }

    private fun buzz(ms: Long) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION") v.vibrate(ms)
        }
    }

    private fun flash(color: Int) {
        root.setBackgroundColor(color)
        handler.postDelayed({ root.setBackgroundColor(bg) }, 180)
    }

    private fun startGame() {
        score = 0
        lives = 3
        windowMs = 3000L
        last1 = null
        last2 = null
        scoreText.text = "0"
        livesText.text = "3"
        startButton.visibility = View.GONE
        cmdText.text = "Get ready"
        hintText.text = ""
        state = State.BETWEEN
        say("Let's bop!")
        handler.postDelayed({ nextCommand() }, 1200)
    }

    private fun nextCommand() {
        if (lives <= 0) return
        var m: Move
        do {
            m = Move.values()[Random.nextInt(Move.values().size)]
        } while (m == last1 && m == last2) // never three of the same in a row
        last2 = last1
        last1 = m
        want = m

        cmdText.text = m.label
        cmdText.setTextColor(m.color)
        hintText.text = m.hint
        ring.move = m
        ring.progress = 1f
        say(m.say)
        beep(ToneGenerator.TONE_PROP_BEEP, 60)

        val now = SystemClock.uptimeMillis()
        armedAt = now + 200
        deadline = now + windowMs
        state = State.PLAYING
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun attempt(m: Move) {
        if (state != State.PLAYING) return
        if (SystemClock.uptimeMillis() < armedAt) return
        if (m != want) {
            miss("Wrong one!")
            return
        }
        state = State.BETWEEN
        handler.removeCallbacks(ticker)
        score++
        scoreText.text = score.toString()
        flash(good)
        beep(ToneGenerator.TONE_PROP_ACK, 120)
        buzz(35)
        windowMs = max(1100L, (windowMs * 0.95).toLong())
        handler.postDelayed({ nextCommand() }, 350)
    }

    private fun miss(why: String) {
        state = State.BETWEEN
        handler.removeCallbacks(ticker)
        lives--
        livesText.text = lives.toString()
        flash(bad)
        beep(ToneGenerator.TONE_SUP_ERROR, 400)
        buzz(300)
        if (lives <= 0) {
            gameOver()
            return
        }
        cmdText.text = why
        cmdText.setTextColor(Color.WHITE)
        hintText.text = ""
        handler.postDelayed({ nextCommand() }, 1100)
    }

    private fun gameOver() {
        state = State.IDLE
        if (score > best) {
            best = score
            getPreferences(Context.MODE_PRIVATE).edit().putInt("best", best).apply()
        }
        bestText.text = best.toString()
        cmdText.text = "GAME OVER"
        cmdText.setTextColor(Color.WHITE)
        hintText.text = "You scored $score"
        ring.move = null
        ring.progress = 0f
        say("Game over. You scored $score")
        startButton.text = "PLAY AGAIN"
        startButton.visibility = View.VISIBLE
    }

    // While a game is running, the volume buttons are game buttons.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (state != State.IDLE && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event.repeatCount == 0) {
                attempt(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) Move.VOL_UP else Move.VOL_DOWN)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (state != State.IDLE && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val x: Float
        val y: Float
        val z: Float
        if (linear) {
            x = e.values[0]; y = e.values[1]; z = e.values[2]
        } else {
            val a = 0.8f
            grav[0] = a * grav[0] + (1 - a) * e.values[0]
            grav[1] = a * grav[1] + (1 - a) * e.values[1]
            grav[2] = a * grav[2] + (1 - a) * e.values[2]
            x = e.values[0] - grav[0]; y = e.values[1] - grav[1]; z = e.values[2] - grav[2]
        }
        val force = sqrt(x * x + y * y + z * z)
        val now = SystemClock.uptimeMillis()
        if (force > 14f && now - lastShake > 600) {
            lastShake = now
            attempt(Move.SHAKE)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onResume() {
        super.onResume()
        accel?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    override fun onPause() {
        super.onPause()
        sensors.unregisterListener(this)
        if (state != State.IDLE) {
            handler.removeCallbacksAndMessages(null)
            state = State.IDLE
            root.setBackgroundColor(bg)
            cmdText.text = "Paused"
            cmdText.setTextColor(Color.WHITE)
            hintText.text = "Game stopped when you left the app"
            ring.move = null
            ring.progress = 0f
            startButton.text = "START OVER"
            startButton.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        tts?.shutdown()
        tone?.release()
        super.onDestroy()
    }
}
