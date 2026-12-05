package io.github.louis1618.nosoundcamera.camera

import androidx.annotation.StringRes
import io.github.louis1618.nosoundcamera.R

/** Capture modes in the same order as the iPhone Camera mode dial. */
enum class CameraMode(@param:StringRes val title: Int) {
    TIMELAPSE(R.string.mode_timelapse),
    SLOMO(R.string.mode_slomo),
    VIDEO(R.string.mode_video),
    PHOTO(R.string.mode_photo),
    PORTRAIT(R.string.mode_portrait),
    PANO(R.string.mode_pano),
    SCAN(R.string.mode_scan);

    val isVideo: Boolean get() = this == VIDEO || this == SLOMO || this == TIMELAPSE
    val isStill: Boolean get() = this == PHOTO || this == PORTRAIT
    val usesWidePreview: Boolean get() = isVideo

    companion object {
        fun parse(value: String?): CameraMode? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}

enum class FlashSetting { AUTO, ON, OFF }

/** Photo aspect ratios. [widthOverHeight] is for a portrait photo; FULL follows the screen. */
enum class AspectRatio(val label: String, val widthOverHeight: Float) {
    RATIO_4_3("4:3", 3f / 4f),
    RATIO_16_9("16:9", 9f / 16f),
    RATIO_1_1("1:1", 1f),
    FULL("Full", 0f);

    fun next(): AspectRatio = entries[(ordinal + 1) % entries.size]

    /** Portrait width/height, with [screen] (width/height of the display) for FULL. */
    fun portraitRatio(screen: Float): Float = if (this == FULL) screen else widthOverHeight
}

enum class TimerSetting(val seconds: Int) {
    OFF(0), THREE(3), FIVE(5), TEN(10);
    fun next(): TimerSetting = entries[(ordinal + 1) % entries.size]
}

enum class NightSetting { AUTO, OFF }

enum class StillEnginePreference(@param:StringRes val title: Int) {
    AUTO(R.string.engine_auto),
    FRAME(R.string.engine_frame),
    SYSTEM(R.string.engine_system),
}

enum class StillEngineKind(@param:StringRes val title: Int) {
    SYSTEM(R.string.engine_system),
    FRAME(R.string.engine_frame),
}

enum class VideoQuality(val label: String) {
    UHD("4K"), FHD("1080p"), HD("720p");
}

enum class PortraitLighting(@param:StringRes val title: Int) {
    NATURAL(R.string.lighting_natural),
    STUDIO(R.string.lighting_studio),
    CONTOUR(R.string.lighting_contour),
    STAGE(R.string.lighting_stage),
    STAGE_MONO(R.string.lighting_stage_mono),
    HIGH_KEY_MONO(R.string.lighting_high_key),
}

enum class PanoDirection { LEFT_TO_RIGHT, RIGHT_TO_LEFT }
