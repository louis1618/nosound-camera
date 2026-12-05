package io.github.louis1618.nosoundcamera.camera

import android.content.Context
import android.media.MediaActionSound
import android.os.Build
import android.telephony.TelephonyManager
import java.util.Locale

/**
 * Decides how stills are taken without a sound.
 *
 * CameraX never plays a shutter sound itself, but in some regions (Korea, Japan) device
 * firmware forces one for every still-capture request, whatever the app does. There the
 * Silent Frame Engine builds photos from full-resolution preview-pipeline frames instead, which
 * never trigger the forced sound. Video goes through MediaCodec and is silent everywhere.
 */
object SilentPolicy {
    private val forcedRegions = setOf("KR", "JP")

    fun regionForcesShutterSound(context: Context): Boolean {
        val tm = context.getSystemService(TelephonyManager::class.java)
        val countries = listOfNotNull(
            runCatching { tm?.simCountryIso }.getOrNull(),
            runCatching { tm?.networkCountryIso }.getOrNull(),
            Locale.getDefault().country,
        ).map { it.uppercase(Locale.ROOT) }
        return countries.any { it in forcedRegions }
    }

    /** Android 13+ reports whether the device is required to play a shutter sound. */
    fun platformRequiresShutterSound(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) MediaActionSound.mustPlayShutterSound() else false

    /** True when the camera HAL's still pipeline can be used without risking a forced sound. */
    fun systemEngineAllowed(context: Context): Boolean =
        !regionForcesShutterSound(context) && !platformRequiresShutterSound()

    fun choose(preference: StillEnginePreference, context: Context): StillEngineKind = when (preference) {
        StillEnginePreference.FRAME -> StillEngineKind.FRAME
        // Hard guard: the system pipeline is never used where the sound could be forced.
        StillEnginePreference.SYSTEM, StillEnginePreference.AUTO ->
            if (systemEngineAllowed(context)) StillEngineKind.SYSTEM else StillEngineKind.FRAME
    }
}
