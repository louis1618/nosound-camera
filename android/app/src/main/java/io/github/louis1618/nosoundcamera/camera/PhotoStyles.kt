package io.github.louis1618.nosoundcamera.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import io.github.louis1618.nosoundcamera.R
import kotlin.math.abs
import kotlin.math.pow

/**
 * Photographic styles. The iPhone's own styles are not available outside Apple's camera, so
 * the same 16 looks are rendered with colour matrices — identically in the live preview
 * (as a layer colour filter) and in the saved photo.
 */
enum class PhotoStyle(@param:StringRes val title: Int, val swatch: List<Color>) {
    STANDARD(R.string.style_standard, listOf(Color(0xE6FFFFFF), Color.Gray)),
    AMBER(R.string.style_amber, listOf(Color(1f, 0.75f, 0.4f), Color(0.6f, 0.35f, 0.1f))),
    GOLD(R.string.style_gold, listOf(Color(1f, 0.85f, 0.35f), Color(0.7f, 0.5f, 0.1f))),
    ROSE_GOLD(R.string.style_rose_gold, listOf(Color(1f, 0.75f, 0.7f), Color(0.7f, 0.4f, 0.4f))),
    NEUTRAL(R.string.style_neutral, listOf(Color(0.85f, 0.85f, 0.85f), Color(0.45f, 0.45f, 0.45f))),
    COOL_ROSE(R.string.style_cool_rose, listOf(Color(0.95f, 0.75f, 0.85f), Color(0.45f, 0.45f, 0.7f))),
    COOL(R.string.style_cool, listOf(Color(0.7f, 0.85f, 1f), Color(0.2f, 0.35f, 0.6f))),
    WARM(R.string.style_warm, listOf(Color(1f, 0.8f, 0.6f), Color(0.7f, 0.4f, 0.25f))),
    VIBRANT(R.string.style_vibrant, listOf(Color(1f, 0.35f, 0.4f), Color(0.2f, 0.6f, 1f))),
    RICH_CONTRAST(R.string.style_rich_contrast, listOf(Color(0.95f, 0.95f, 0.95f), Color(0.08f, 0.08f, 0.08f))),
    LUMINOUS(R.string.style_luminous, listOf(Color.White, Color(0.85f, 0.85f, 0.75f))),
    DRAMATIC(R.string.style_dramatic, listOf(Color(0.55f, 0.55f, 0.6f), Color(0.05f, 0.05f, 0.05f))),
    QUIET(R.string.style_quiet, listOf(Color(0.85f, 0.82f, 0.78f), Color(0.5f, 0.5f, 0.48f))),
    ETHEREAL(R.string.style_ethereal, listOf(Color(0.95f, 0.95f, 1f), Color(0.7f, 0.75f, 0.85f))),
    MUTED_BW(R.string.style_muted_bw, listOf(Color(0.8f, 0.8f, 0.8f), Color(0.35f, 0.35f, 0.35f))),
    STARK_BW(R.string.style_stark_bw, listOf(Color.White, Color.Black));

    val isMonochrome: Boolean get() = this == MUTED_BW || this == STARK_BW

    companion object {
        fun parse(name: String?): PhotoStyle = entries.firstOrNull { it.name == name } ?: STANDARD
    }
}

data class StyleParameters(
    val style: PhotoStyle = PhotoStyle.STANDARD,
    /** -1 … 1: vertical axis of the style pad (shadows / contrast). */
    val tone: Float = 0f,
    /** -1 … 1: horizontal axis of the style pad (colour intensity). */
    val color: Float = 0f,
    /** 0 … 1: palette slider. */
    val intensity: Float = 1f,
) {
    val isIdentity: Boolean get() = style == PhotoStyle.STANDARD && abs(tone) < 0.01f && abs(color) < 0.01f
}

object StyleRenderer {
    fun matrix(p: StyleParameters): ColorMatrix {
        val m = ColorMatrix()
        if (p.isIdentity) return m
        val k = p.intensity
        when (p.style) {
            PhotoStyle.STANDARD -> Unit
            PhotoStyle.AMBER -> { m.then(temperature(900 * k, 8 * k)); m.then(controls(1 + 0.05f * k, 1 + 0.04f * k)) }
            PhotoStyle.GOLD -> { m.then(temperature(700 * k, -6 * k)); m.then(saturation(1 + 0.15f * k)) }
            PhotoStyle.ROSE_GOLD -> { m.then(temperature(450 * k, 22 * k)); m.then(saturation(1 - 0.05f * k)) }
            PhotoStyle.NEUTRAL -> { m.then(temperature(-250 * k, 0f)); m.then(controls(1 - 0.12f * k, 1 - 0.03f * k)) }
            PhotoStyle.COOL_ROSE -> m.then(temperature(-500 * k, 18 * k))
            PhotoStyle.COOL -> m.then(temperature(-800 * k, -4 * k))
            PhotoStyle.WARM -> m.then(temperature(650 * k, 4 * k))
            PhotoStyle.VIBRANT -> m.then(controls(1 + 0.4f * k, 1 + 0.03f * k))
            PhotoStyle.RICH_CONTRAST -> { m.then(shadows(-0.25f * k)); m.then(controls(1 + 0.08f * k, 1 + 0.12f * k)) }
            PhotoStyle.LUMINOUS -> {
                m.then(shadows(0.35f * k)); m.then(exposure(0.15f * k)); m.then(controls(1 - 0.04f * k, 1 - 0.06f * k))
            }
            PhotoStyle.DRAMATIC -> { m.then(controls(1 - 0.3f * k, 1 + 0.18f * k)); m.then(exposure(-0.15f * k)) }
            PhotoStyle.QUIET -> { m.then(controls(1 - 0.28f * k, 1 - 0.14f * k)); m.then(fade(0.06f * k)) }
            PhotoStyle.ETHEREAL -> {
                m.then(shadows(0.4f * k)); m.then(temperature(-200 * k, 6 * k)); m.then(controls(1 - 0.25f * k, 1 - 0.1f * k))
            }
            PhotoStyle.MUTED_BW -> { m.then(controls(0f, 1 - 0.1f * k)); m.then(fade(0.04f * k)) }
            PhotoStyle.STARK_BW -> m.then(controls(0f, 1 + 0.3f * k))
        }
        if (abs(p.tone) > 0.01f) {
            m.then(shadows(-0.45f * p.tone))
            m.then(controls(1f, 1 + 0.1f * p.tone))
        }
        if (abs(p.color) > 0.01f && !p.style.isMonochrome) {
            m.then(saturation(1 + 0.6f * p.color))
        }
        return m
    }

    fun filter(p: StyleParameters): ColorMatrixColorFilter? =
        if (p.isIdentity) null else ColorMatrixColorFilter(matrix(p))

    /** Returns a new bitmap with the style applied (or the input when the style is identity). */
    fun apply(p: StyleParameters, input: Bitmap): Bitmap {
        val f = filter(p) ?: return input
        val out = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(input, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = f })
        return out
    }

    // Building blocks. ColorMatrix.postConcat(x) applies x after the current matrix.
    private fun ColorMatrix.then(next: ColorMatrix) { postConcat(next) }

    private fun scaleOffset(r: Float, g: Float, b: Float, offset: Float = 0f) = ColorMatrix(
        floatArrayOf(
            r, 0f, 0f, 0f, offset,
            0f, g, 0f, 0f, offset,
            0f, 0f, b, 0f, offset,
            0f, 0f, 0f, 1f, 0f,
        )
    )

    /** Warmth in approximate kelvin shift, tint positive towards magenta. */
    private fun temperature(warmth: Float, tint: Float): ColorMatrix {
        val w = warmth * 0.00012f
        val t = tint * 0.004f
        return scaleOffset(1 + w, 1 - t, 1 - w)
    }

    private fun saturation(s: Float) = ColorMatrix().apply { setSaturation(s.coerceAtLeast(0f)) }

    private fun contrast(c: Float) = scaleOffset(c, c, c, 128f * (1 - c))

    private fun controls(sat: Float, con: Float): ColorMatrix = saturation(sat).apply { postConcat(contrast(con)) }

    private fun exposure(ev: Float): ColorMatrix { val s = 2f.pow(ev); return scaleOffset(s, s, s) }

    /** Positive lifts shadows, negative deepens them. */
    private fun shadows(amount: Float): ColorMatrix {
        val o = amount * 34f
        val s = 1f - o / 255f
        return scaleOffset(s, s, s, o)
    }

    private fun fade(amount: Float) = scaleOffset(1 - amount, 1 - amount, 1 - amount, 128f * amount)
}
