package io.github.louis1618.nosoundcamera.camera

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * Persistent settings, equivalent to Settings › Camera on iPhone. Every property is backed
 * by Compose state so the UI recomposes when it changes.
 */
class CameraSettings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("camera", Context.MODE_PRIVATE)

    var enginePreference by enumPref("engine", StillEnginePreference.AUTO)

    // Record Video
    var videoQuality by enumPref("videoQuality", VideoQuality.UHD)
    var videoFps by intPref("videoFps", 30)
    var hdrVideo by boolPref("hdrVideo", true)
    var enhancedStabilization by boolPref("stabilization", true)
    var lockCameraWhileRecording by boolPref("lockCamera", false)

    // Slo-mo
    var slomoFps by intPref("slomoFps", 240)

    // Composition
    var showGrid by boolPref("grid", false)
    var showLevel by boolPref("level", true)
    var mirrorFrontCamera by boolPref("mirrorFront", true)

    // Photo capture
    var prioritizeFasterShooting by boolPref("fasterShooting", true)
    /** Highest-resolution stills (slower, bigger files), like Resolution Control on iPhone. */
    var maxResolution by boolPref("maxResolution", false)
    /** Show a chip for QR codes and barcodes the camera sees. */
    var scanCodes by boolPref("scanCodes", true)
    var showDetectedText by boolPref("showDetectedText", true)
    var volumeForBurst by boolPref("volumeBurst", false)
    var locationTags by boolPref("location", false)
    var haptics by boolPref("haptics", true)

    // Preserve settings
    var preserveMode by boolPref("preserveMode", false)
    var preserveCreativeControls by boolPref("preserveCreative", false)
    var preserveExposure by boolPref("preserveExposure", false)
    var preserveLivePhoto by boolPref("preserveLive", true)

    // Last-used values (restored when the matching "preserve" switch is on)
    var lastMode by enumPref("lastMode", CameraMode.PHOTO)
    var livePhoto by boolPref("livePhoto", true)
    var lastStyle by stringPref("lastStyle", PhotoStyle.STANDARD.name)
    var lastExposure by floatPref("lastExposure", 0f)
    var lastAspect by enumPref("lastAspect", AspectRatio.RATIO_4_3)
    var lastFlash by enumPref("lastFlash", FlashSetting.OFF)

    private fun boolPref(key: String, def: Boolean) = Pref(key, prefs.getBoolean(key, def)) { putBoolean(key, it) }
    private fun intPref(key: String, def: Int) = Pref(key, prefs.getInt(key, def)) { putInt(key, it) }
    private fun floatPref(key: String, def: Float) = Pref(key, prefs.getFloat(key, def)) { putFloat(key, it) }
    private fun stringPref(key: String, def: String) = Pref(key, prefs.getString(key, def) ?: def) { putString(key, it) }
    private inline fun <reified E : Enum<E>> enumPref(key: String, def: E): Pref<E> {
        val stored = prefs.getString(key, null)
        val initial = enumValues<E>().firstOrNull { it.name == stored } ?: def
        return Pref(key, initial) { putString(key, it.name) }
    }

    private inner class Pref<T>(
        private val key: String,
        initial: T,
        private val write: SharedPreferences.Editor.(T) -> Unit,
    ) : ReadWriteProperty<Any?, T> {
        private val state = mutableStateOf(initial)
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            if (state.value == value) return
            state.value = value
            prefs.edit { write(value) }
        }
    }
}
