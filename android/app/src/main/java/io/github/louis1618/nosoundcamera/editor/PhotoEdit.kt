package io.github.louis1618.nosoundcamera.editor

/**
 * A non-destructive photo edit: everything needed to re-render the photo from the original at
 * any resolution (the preview and the full-size export run the same pipeline).
 */
data class PhotoEdit(
    val adjust: Adjustments = Adjustments(),
    val filter: PhotoFilter = PhotoFilter.ORIGINAL,
    val filterIntensity: Float = 1f,
    val geometry: Geometry = Geometry(),
    /** Brush strokes (pen, highlighter, mosaic, blur) in output coordinates (0..1). */
    val strokes: List<Stroke> = emptyList(),
    val texts: List<TextLayer> = emptyList(),
) {
    val isIdentity: Boolean
        get() = adjust == Adjustments() && filter == PhotoFilter.ORIGINAL && geometry == Geometry() && strokes.isEmpty() && texts.isEmpty()
}

/** The iOS Photos adjustments. Every value is -1..1 (0 = unchanged) unless noted. */
data class Adjustments(
    val exposure: Float = 0f,
    val brilliance: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val contrast: Float = 0f,
    val brightness: Float = 0f,
    val blackPoint: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    /** 0..1 */
    val sharpness: Float = 0f,
    /** -1..1: local contrast. */
    val definition: Float = 0f,
    /** 0..1 */
    val noiseReduction: Float = 0f,
    /** -1..1: darkens (positive) or lightens (negative) the corners. */
    val vignette: Float = 0f,
    /** 0..1: film grain (CapCut). */
    val grain: Float = 0f,
    /** -1..1: fades blacks (CapCut "Fade"). */
    val fade: Float = 0f,
) {
    operator fun get(key: AdjustKey): Float = when (key) {
        AdjustKey.EXPOSURE -> exposure
        AdjustKey.BRILLIANCE -> brilliance
        AdjustKey.HIGHLIGHTS -> highlights
        AdjustKey.SHADOWS -> shadows
        AdjustKey.CONTRAST -> contrast
        AdjustKey.BRIGHTNESS -> brightness
        AdjustKey.BLACK_POINT -> blackPoint
        AdjustKey.SATURATION -> saturation
        AdjustKey.VIBRANCE -> vibrance
        AdjustKey.WARMTH -> warmth
        AdjustKey.TINT -> tint
        AdjustKey.SHARPNESS -> sharpness
        AdjustKey.DEFINITION -> definition
        AdjustKey.NOISE_REDUCTION -> noiseReduction
        AdjustKey.VIGNETTE -> vignette
        AdjustKey.GRAIN -> grain
        AdjustKey.FADE -> fade
    }

    fun with(key: AdjustKey, v: Float): Adjustments = when (key) {
        AdjustKey.EXPOSURE -> copy(exposure = v)
        AdjustKey.BRILLIANCE -> copy(brilliance = v)
        AdjustKey.HIGHLIGHTS -> copy(highlights = v)
        AdjustKey.SHADOWS -> copy(shadows = v)
        AdjustKey.CONTRAST -> copy(contrast = v)
        AdjustKey.BRIGHTNESS -> copy(brightness = v)
        AdjustKey.BLACK_POINT -> copy(blackPoint = v)
        AdjustKey.SATURATION -> copy(saturation = v)
        AdjustKey.VIBRANCE -> copy(vibrance = v)
        AdjustKey.WARMTH -> copy(warmth = v)
        AdjustKey.TINT -> copy(tint = v)
        AdjustKey.SHARPNESS -> copy(sharpness = v)
        AdjustKey.DEFINITION -> copy(definition = v)
        AdjustKey.NOISE_REDUCTION -> copy(noiseReduction = v)
        AdjustKey.VIGNETTE -> copy(vignette = v)
        AdjustKey.GRAIN -> copy(grain = v)
        AdjustKey.FADE -> copy(fade = v)
    }
}

enum class AdjustKey(val min: Float = -1f) {
    EXPOSURE, BRILLIANCE, HIGHLIGHTS, SHADOWS, CONTRAST, BRIGHTNESS, BLACK_POINT, SATURATION, VIBRANCE,
    WARMTH, TINT, SHARPNESS(0f), DEFINITION, NOISE_REDUCTION(0f), VIGNETTE, GRAIN(0f), FADE(0f),
}

/**
 * The iOS Photos filters, expressed as adjustment offsets plus a colour balance, so that the
 * intensity slider simply scales them.
 */
enum class PhotoFilter(
    val adjust: Adjustments = Adjustments(),
    val mono: Boolean = false,
    /** Extra red/blue balance (warm > 0). */
    val warm: Float = 0f,
) {
    ORIGINAL,
    VIVID(Adjustments(contrast = 0.18f, saturation = 0.32f, vibrance = 0.2f, brightness = 0.04f)),
    VIVID_WARM(Adjustments(contrast = 0.18f, saturation = 0.28f, vibrance = 0.2f, brightness = 0.04f), warm = 0.35f),
    VIVID_COOL(Adjustments(contrast = 0.18f, saturation = 0.28f, vibrance = 0.2f, brightness = 0.04f), warm = -0.35f),
    DRAMATIC(Adjustments(contrast = 0.32f, saturation = -0.2f, brightness = -0.1f, highlights = -0.25f, shadows = -0.1f, definition = 0.25f)),
    DRAMATIC_WARM(Adjustments(contrast = 0.32f, saturation = -0.12f, brightness = -0.1f, highlights = -0.25f, definition = 0.25f), warm = 0.4f),
    DRAMATIC_COOL(Adjustments(contrast = 0.32f, saturation = -0.12f, brightness = -0.1f, highlights = -0.25f, definition = 0.25f), warm = -0.4f),
    MONO(Adjustments(contrast = 0.05f), mono = true),
    SILVERTONE(Adjustments(contrast = -0.12f, brightness = 0.1f, blackPoint = -0.15f), mono = true),
    NOIR(Adjustments(contrast = 0.5f, blackPoint = 0.12f, definition = 0.3f, vignette = 0.25f), mono = true),
    // CapCut-style looks.
    FILM(Adjustments(contrast = 0.1f, saturation = -0.15f, fade = 0.35f, grain = 0.35f), warm = 0.15f),
    FADED(Adjustments(contrast = -0.2f, saturation = -0.3f, fade = 0.5f, brightness = 0.06f)),
    CINEMATIC(Adjustments(contrast = 0.22f, saturation = -0.1f, highlights = -0.2f, shadows = 0.1f, vignette = 0.2f), warm = -0.15f),
}

/** Rotation, mirroring, straightening and crop. The crop rect is in the rotated image (0..1). */
data class Geometry(
    /** 0, 90, 180, 270 clockwise. */
    val quarterTurns: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    /** -45..45 degrees. */
    val straighten: Float = 0f,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
) {
    val cropWidth: Float get() = cropRight - cropLeft
    val cropHeight: Float get() = cropBottom - cropTop
    val isCropped: Boolean get() = cropLeft > 0.001f || cropTop > 0.001f || cropRight < 0.999f || cropBottom < 0.999f
}

enum class StrokeKind { PEN, MARKER, HIGHLIGHTER, MOSAIC, BLUR }

/** A freehand stroke; [width] is a fraction of the output width. */
data class Stroke(val kind: StrokeKind, val color: Int, val width: Float, val points: List<Pair<Float, Float>>)

enum class TextStyle { PLAIN, BACKGROUND, OUTLINE, SHADOW }

/** A text box centred at (x, y) (0..1 of the output), sized as a fraction of the output width. */
data class TextLayer(
    val id: Long,
    val text: String,
    val color: Int = 0xFFFFFFFF.toInt(),
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val size: Float = 0.07f,
    val rotation: Float = 0f,
    val style: TextStyle = TextStyle.SHADOW,
    val bold: Boolean = true,
)
