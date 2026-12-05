package io.github.louis1618.nosoundcamera.util

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Short system haptics matching the iPhone camera's taps and detents. */
object Haptics {
    private var vibrator: Vibrator? = null
    var enabled = true

    fun init(context: Context) {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }

    private fun play(effect: Int) {
        if (!enabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        runCatching { v.vibrate(VibrationEffect.createPredefined(effect)) }
    }

    /** Detent of a dial or the mode switcher. */
    fun tick() = play(VibrationEffect.EFFECT_TICK)

    /** Button press. */
    fun tap() = play(VibrationEffect.EFFECT_CLICK)

    /** Shutter. */
    fun capture() = play(VibrationEffect.EFFECT_HEAVY_CLICK)

    fun success() = play(VibrationEffect.EFFECT_DOUBLE_CLICK)
}
