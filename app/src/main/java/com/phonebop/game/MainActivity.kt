package com.phonebop.game

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import java.util.Locale

class MainActivity : Activity(), SensorEventListener, TextToSpeech.OnInitListener {

    private lateinit var game: GameView
    private var synth: Synth? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var vibrator: Vibrator? = null
    private lateinit var sensors: SensorManager
    private var accel: Sensor? = null
    private var gyro: Sensor? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.parseColor("#0B0118")
        volumeControlStream = AudioManager.STREAM_MUSIC

        @Suppress("DEPRECATION")
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

        val prefs = getPreferences(Context.MODE_PRIVATE)
        game = GameView(this)
        game.setBest(prefs.getInt("best", 0))
        game.saveBest = { prefs.edit().putInt("best", it).apply() }
        game.vibrate = { buzz(it) }
        game.speak = { text, rate -> say(text, rate) }
        @Suppress("DEPRECATION")
        game.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN
        setContentView(game)

        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) return
        t.setLanguage(Locale.US)
        // Pick the best-sounding English voice installed on the phone
        try {
            val voices: Set<Voice>? = t.voices
            val best = voices
                ?.filter { it.locale.language == "en" && !it.isNetworkConnectionRequired }
                ?.maxByOrNull { it.quality * 10 + (if (it.locale.country == "US") 1 else 0) }
            if (best != null) t.voice = best
        } catch (_: Exception) {}
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { synth?.duck = true }
            override fun onDone(utteranceId: String?) { synth?.duck = false }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { synth?.duck = false }
        })
        ttsReady = true
    }

    private fun say(text: String, rate: Float) {
        val t = tts ?: return
        if (!ttsReady) return
        t.setSpeechRate(rate)
        t.setPitch(1.12f)
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "bop")
    }

    private fun buzz(ms: Long) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION") v.vibrate(ms)
        }
    }

    // While a game is running, the volume buttons are game buttons.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (game.buttonsCaptured()) {
                if (event.repeatCount == 0) {
                    game.onButton(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) Move.VOL_UP else Move.VOL_DOWN)
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) && game.buttonsCaptured()) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> game.onAccel(e.values[0], e.values[1], e.values[2])
            Sensor.TYPE_GYROSCOPE -> game.onGyro(e.values[0], e.values[1], e.values[2])
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onResume() {
        super.onResume()
        accel?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gyro?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        val s = Synth()
        s.start()
        synth = s
        game.synth = s
    }

    override fun onPause() {
        super.onPause()
        sensors.unregisterListener(this)
        game.stopGame()
        tts?.stop()
        synth?.running = false
        synth = null
        game.synth = null
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}
