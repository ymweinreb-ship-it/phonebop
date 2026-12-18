package com.phonebop.game

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Makes all the game audio live: a driving synthwave beat that speeds up as you play,
 * plus the sound effects. Nothing is loaded from files.
 */
class Synth : Thread("phonebop-synth") {

    companion object {
        const val HIT = 1
        const val MISS = 2
        const val NEW_MOVE = 3
        const val OVER = 4
        const val START = 5
        const val HALF = 6
        const val LIFE = 7
    }

    @Volatile var running = true
    @Volatile var musicOn = false
    @Volatile var bpm = 110f
    @Volatile var intensity = 0f
    @Volatile var duck = false
    @Volatile var lastKickNs = 0L

    private val queue = ConcurrentLinkedQueue<Int>()
    fun sfx(id: Int) { queue.add(id) }

    private val sr = 44100
    private var seed = 22222

    private fun noise(): Double {
        seed = seed * 1103515245 + 12345
        return ((seed ushr 16) and 0x7fff) / 16384.0 - 1.0
    }

    private fun midi(n: Int) = 440.0 * 2.0.pow((n - 69) / 12.0)

    override fun run() {
        val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuf, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            return
        }
        track.play()

        val buf = ShortArray(1024)
        val twoPi = 2.0 * PI
        val prog = intArrayOf(0, -4, 3, -2)                 // Am  F  C  G
        val minor = intArrayOf(0, 3, 7, 12)
        val major = intArrayOf(0, 4, 7, 12)
        val bassLine = intArrayOf(0, 0, 12, 0, 10, 0, 7, 10)

        var wasOn = false
        var stepPos = 0.0
        var step = 15
        var bar = -1

        var kT = 9.0; var kPh = 0.0
        var cT = 9.0
        var hT = 9.0; var hAmp = 1.0; var prevN = 0.0
        var bT = 9.0; var bF = 55.0; var bPh = 0.0; var bLp = 0.0
        var lT = 9.0; var lF = 440.0; var lPh = 0.0; var lLp = 0.0
        var sType = 0; var sT = 9.0; var sPh = 0.0; var sLp = 0.0
        val dt = 1.0 / sr

        while (running) {
            queue.poll()?.let { sType = it; sT = 0.0; sPh = 0.0 }
            val on = musicOn
            if (on && !wasOn) { stepPos = 1e9; step = 15; bar = -1 }
            wasOn = on
            val sps = sr * 60.0 / bpm / 4.0
            val inten = intensity.toDouble()

            for (i in buf.indices) {
                var music = 0.0
                if (on) {
                    stepPos += 1.0
                    if (stepPos >= sps) {
                        stepPos = if (stepPos > sps * 2) 0.0 else stepPos - sps
                        step = (step + 1) % 16
                        if (step == 0) bar++
                        val chord = (max(bar, 0) / 2) % 4
                        val root = prog[chord]
                        val tones = if (chord == 0) minor else major

                        if (step % 4 == 0 || (inten > 0.6 && step == 14)) {
                            kT = 0.0; kPh = 0.0; lastKickNs = System.nanoTime()
                        }
                        if (step == 4 || step == 12) cT = 0.0
                        if (step % 2 == 1 || inten > 0.5) { hT = 0.0; hAmp = if (step % 2 == 1) 1.0 else 0.5 }
                        if (step % 2 == 0) { bT = 0.0; bF = midi(33 + root + bassLine[step / 2]) }
                        if (inten > 0.25 && (inten > 0.55 || step % 2 == 0)) {
                            lT = 0.0; lF = midi(69 + root + tones[(step + bar) % 4])
                        }
                    }
                    if (kT < 0.5) {
                        val f = 45.0 + 110.0 * exp(-kT * 35.0)
                        kPh += f * dt
                        music += sin(twoPi * kPh) * exp(-kT * 9.0) * 0.95
                    }
                    if (cT < 0.3) music += noise() * exp(-cT * 22.0) * 0.32
                    if (hT < 0.1) {
                        val n = noise(); val hp = n - prevN; prevN = n
                        music += hp * exp(-hT * 70.0) * 0.14 * hAmp
                    }
                    bPh += bF * dt
                    val saw = 2.0 * (bPh - Math.floor(bPh)) - 1.0
                    val a = 0.04 + 0.12 * inten + 0.12 * exp(-bT * 20.0)
                    bLp += a * (saw - bLp)
                    music += bLp * exp(-bT * 4.5) * 0.6
                    if (lT < 0.4) {
                        lPh += lF * dt
                        val sq = if (lPh - Math.floor(lPh) < 0.5) 1.0 else -1.0
                        lLp += 0.22 * (sq - lLp)
                        music += lLp * exp(-lT * 14.0) * 0.16 * (0.4 + inten)
                    }
                    kT += dt; cT += dt; hT += dt; bT += dt; lT += dt
                    music *= 0.5 * (if (duck) 0.45 else 1.0)
                }

                var fx = 0.0
                when (sType) {
                    HIT -> if (sT < 0.35) {
                        val f = if (sT < 0.07) 1046.5 else 1568.0
                        sPh += f * dt
                        fx = (sin(twoPi * sPh) + 0.3 * sin(twoPi * sPh * 2)) * exp(-sT * 8.0) * 0.5
                    }
                    MISS -> if (sT < 0.45) {
                        sPh += 200.0 * exp(-sT * 2.5) * dt
                        val s = 2.0 * (sPh - Math.floor(sPh)) - 1.0
                        sLp += 0.3 * (s - sLp)
                        fx = sLp * (1.0 - sT / 0.45) * 0.7
                    }
                    NEW_MOVE -> if (sT < 0.6) {
                        sPh += (300.0 + 1500.0 * (sT / 0.6)) * dt
                        fx = (sin(twoPi * sPh) + 0.4 * sin(twoPi * sPh * 1.5)) * (1.0 - sT / 0.6) * 0.4
                    }
                    OVER -> if (sT < 1.5) {
                        sPh += 330.0 * exp(-sT * 1.5) * dt
                        val s = 2.0 * (sPh - Math.floor(sPh)) - 1.0
                        sLp += 0.15 * (s - sLp)
                        fx = sLp * (1.0 - sT / 1.5) * 0.8
                    }
                    START -> if (sT < 0.35) {
                        sPh += (220.0 + 900.0 * (sT / 0.35)) * dt
                        fx = sin(twoPi * sPh) * (1.0 - sT / 0.35) * 0.45
                    }
                    HALF -> if (sT < 0.09) {
                        sPh += 880.0 * dt
                        fx = sin(twoPi * sPh) * (1.0 - sT / 0.09) * 0.35
                    }
                    LIFE -> if (sT < 0.5) {
                        val f = when { sT < 0.1 -> 784.0; sT < 0.2 -> 988.0; else -> 1319.0 }
                        sPh += f * dt
                        fx = sin(twoPi * sPh) * exp(-(sT % 0.1) * 6.0) * 0.4
                    }
                }
                sT += dt

                var x = music + fx
                x = x * (27 + x * x) / (27 + 9 * x * x)      // soft clip
                if (abs(x) > 1) x = if (x > 0) 1.0 else -1.0
                buf[i] = (x * 30000).toInt().toShort()
            }
            track.write(buf, 0, buf.size)
        }
        try { track.stop() } catch (_: Exception) {}
        track.release()
    }
}
