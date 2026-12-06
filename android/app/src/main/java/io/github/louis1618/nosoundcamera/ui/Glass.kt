package io.github.louis1618.nosoundcamera.ui

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

val CameraYellow = Color(0xFFFFD60A)
val RecordRed = Color(0xFFFF3B30)
/** iOS system colours (dark appearance). */
val IosBlue = Color(0xFF0A84FF)
val IosGreen = Color(0xFF30D158)
val IosRed = Color(0xFFFF453A)
val IosOrange = Color(0xFFFF9F0A)
val LabelSecondary = Color(0x99EBEBF5)
val LabelTertiary = Color(0x4DEBEBF5)
val Separator = Color(0x33FFFFFF)

/** What glass controls blur and refract: the camera preview, or a screen's content. */
val LocalBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }

/** Device orientation (0/90/180/270) for upright icons. */
val LocalDeviceOrientation = staticCompositionLocalOf { 0 }

/**
 * Which glass a control is, in Liquid Glass UI's terms (see LiquidGlass.kt).
 *
 * - [Clear] and [Regular]: a button's or a bar's clear glass, bending what is behind it under 60%
 *   tint. Taller than 72 dp it is a surface (a panel), as [Thick].
 * - [Thick]: a surface that opens over the page (sheets, alerts, menus): frosted, then bent.
 *
 * Without the platform's shader (Android 12) the glass is blurred and tinted, without the lens;
 * without blur (Android 10–11) it is an opaque tint, so it never looks like bare plastic.
 */
enum class GlassStyle(
    val blur: Dp,
    val saturation: Float,
    val fallback: Color,
) {
    Clear(blur = 3.dp, saturation = 1f, fallback = Color(0x991C1C1E)),
    Regular(blur = 3.dp, saturation = 1f, fallback = Color(0xEB262628)),
    Thick(blur = LiquidTune.SURFACE_BLUR_DP.dp, saturation = LiquidTune.SURFACE_SATURATION, fallback = Color(0xF71C1C1E)),
}

private val platformBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Liquid Glass, as Liquid Glass UI draws it (its lens ported to AGSL, LiquidGlass.kt): what is
 * behind the control is bent in at the rim with its colours split, blurred more at the rim,
 * covered 60% by the tint, and lit by a rim light, inner shading and a warm caustic. A pressed
 * button swells (1.08) and lets light in where the press landed; any glass under a finger is lit
 * from within. Surfaces (sheets, panels) are frosted before they are bent.
 */
@Composable
fun Modifier.glass(
    shape: Shape,
    tint: Color = Color.Unspecified,
    clear: Boolean = false,
    pressed: Boolean = false,
    style: GlassStyle = if (clear) GlassStyle.Clear else GlassStyle.Regular,
): Modifier {
    val backdrop = LocalBackdrop.current
    val motion = rememberGlassMotion()
    GlassMotionEffect(motion, pressed)
    val thick = style == GlassStyle.Thick
    val density = LocalDensity.current.density
    val glass = if (liquidLensSupported) {
        this.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                liquidLens(liquidKindOf(tint, size.height, density, thick), tint, shape, motion)
            },
            highlight = null,
            shadow = { liquidShadow(motion, tint, thick, density) },
            layerBlock = {
                scaleX = motion.scale
                scaleY = motion.scale
            },
        )
    } else {
        this.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                if (style.saturation != 1f) colorControls(saturation = style.saturation)
                blur(style.blur.toPx())
            },
            highlight = { Highlight(width = 0.6.dp, alpha = if (thick) 0.79f else 0.5f) },
            shadow = { liquidShadow(motion, tint, thick, density) },
            layerBlock = {
                scaleX = motion.scale
                scaleY = motion.scale
            },
            onDrawSurface = {
                when {
                    tint != Color.Unspecified -> drawRect(tint)
                    !platformBlur -> drawRect(style.fallback)
                    else -> drawRect(Color.Black.copy(alpha = LiquidTune.TINT))
                }
                val l = motion.light.value
                if (l > 0.004f) drawRect(Color.White.copy(alpha = (l * LiquidTune.LIGHT_STRENGTH_DARK).coerceIn(0f, 1f)))
            },
        )
    }
    return glass.glassTouch(motion)
}

/**
 * The glass's drop shadow: a button's follows its press (0.12 × 0.55–1, 34 units soft, 22 units
 * down, units of 1/120 of its height); a surface's is GlassDialog's CSS shadow.
 */
internal fun liquidShadow(motion: GlassMotion, tint: Color, thick: Boolean, density: Float): Shadow {
    val h = motion.size.height.toFloat()
    val surface = thick || (tint == Color.Unspecified && h > 0f && h > 72f * density)
    if (surface) return Shadow(radius = 46.dp, offset = DpOffset(0.dp, 21.dp), color = Color.Black.copy(alpha = 0.14f))
    val pc = motion.press.value.coerceIn(0f, 1f)
    val unitDp = h / density / LiquidTune.DESIGN_HEIGHT
    return Shadow(
        radius = (34f * glassLerp(0.6f, 1f, pc) * unitDp).dp,
        offset = DpOffset(0.dp, (22f * glassLerp(0.5f, 1f, pc) * unitDp).dp),
        color = Color.Black.copy(alpha = 0.12f * glassLerp(0.55f, 1f, pc)),
    )
}

/** Glass that is a button: it swells under a press and lets light in where the press lands. */
@Composable
fun Modifier.glassClickable(
    shape: Shape,
    tint: Color = Color.Unspecified,
    style: GlassStyle = GlassStyle.Regular,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    return this
        .glass(shape, tint = tint, pressed = pressed, style = style)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
}

fun capsule() = RoundedCornerShape(percent = 50)

/** Keeps content upright while the UI stays in portrait (rotates the short way round). */
@Composable
fun Modifier.upright(): Modifier {
    val orientation = LocalDeviceOrientation.current
    var target by remember { mutableFloatStateOf(-orientation.toFloat()) }
    LaunchedEffect(orientation) {
        val desired = -orientation.toFloat()
        val delta = ((desired - target) % 360f + 540f) % 360f - 180f
        target += delta
    }
    val angle by animateFloatAsState(target, spring(dampingRatio = 0.8f, stiffness = 300f), label = "upright")
    return this.rotate(angle)
}

/** Round glass button with an icon, as used all over the iOS 26 camera and Photos. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    tint: Color = Color.Unspecified,
    iconTint: Color? = null,
    style: GlassStyle = GlassStyle.Regular,
    rotateWithDevice: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier
            .size(size)
            .glass(CircleShape, tint = tint, pressed = pressed, style = style)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = iconTint ?: if (active) CameraYellow else Color.White,
            modifier = Modifier.size(size * 0.5f).then(if (rotateWithDevice) Modifier.upright() else Modifier),
        )
    }
}
