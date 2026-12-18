package com.phonebop.game

import android.graphics.Color

enum class Kind { BUTTON, TOUCH, MOTION }

enum class Move(
    val label: String,
    val say: String,
    val hint: String,
    val color: Int,
    val kind: Kind
) {
    VOL_UP("VOLUME UP", "Volume up!", "Press volume UP", Color.parseColor("#FFD23F"), Kind.BUTTON),
    VOL_DOWN("VOLUME DOWN", "Volume down!", "Press volume DOWN", Color.parseColor("#3FE0FF"), Kind.BUTTON),
    SHAKE("SHAKE IT", "Shake it!", "Shake the phone hard", Color.parseColor("#FF3D8B"), Kind.MOTION),
    BOP("BOP IT", "Bop it!", "Tap the screen", Color.parseColor("#7CFF5B"), Kind.TOUCH),
    FLIP("FLIP IT", "Flip it!", "Face down, then face up", Color.parseColor("#B57BFF"), Kind.MOTION),
    SWIPE("SWIPE IT", "Swipe it!", "Swipe across the screen", Color.parseColor("#FF8A3D"), Kind.TOUCH),
    TWIST("TWIST IT", "Twist it!", "Twist like a doorknob", Color.parseColor("#3DFFC5"), Kind.MOTION),
    HOLD("HOLD IT", "Hold it!", "Press and hold the screen", Color.parseColor("#FF5BF0"), Kind.TOUCH),
    TILT("TILT IT", "Tilt it!", "Lean it hard left or right", Color.parseColor("#5B8CFF"), Kind.MOTION);

    companion object {
        /** The order moves join the game. The first three are there from the start. */
        val unlockOrder = listOf(VOL_UP, VOL_DOWN, SHAKE, BOP, FLIP, SWIPE, TWIST, HOLD, TILT)
        const val START_MOVES = 3
        const val POINTS_PER_UNLOCK = 4
    }
}
