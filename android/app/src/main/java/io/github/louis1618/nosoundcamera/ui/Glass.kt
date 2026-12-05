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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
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
 * The three Liquid Glass materials of iOS 26.
 *
 * - [Clear]: small controls floating on media (camera buttons): barely frosted, a dimming layer
 *   keeps symbols legible.
 * - [Regular]: bars, panels, menus: clearly frosted with a light sheen.
 * - [Thick]: sheets, alerts, full pages: heavily frosted, almost opaque, like iOS sheets.
 *
 * Where the platform has no blur (Android 10–11) each material falls back to an opaque tint so
 * it never looks like bare transparent plastic.
 */
enum class GlassStyle(
    val blur: Dp,
    val refractionHeight: Dp,
    val refractionAmount: Dp,
    val saturation: Float,
    val fill: Color,
    val dim: Color,
    val sheen: Float,
    val fallback: Color,
    val shadowRadius: Dp,
    val shadowAlpha: Float,
    val highlightAlpha: Float,
) {
    Clear(
        blur = 3.dp, refractionHeight = 12.dp, refractionAmount = 22.dp, saturation = 1.25f,
        fill = Color(0x14FFFFFF), dim = Color(0x2E000000), sheen = 0.05f,
        fallback = Color(0x8C1C1C1E), shadowRadius = 14.dp, shadowAlpha = 0.14f, highlightAlpha = 0.65f,
    ),
    Regular(
        blur = 14.dp, refractionHeight = 14.dp, refractionAmount = 26.dp, saturation = 1.6f,
        fill = Color(0x6B2C2C2E), dim = Color(0x14000000), sheen = 0.07f,
        fallback = Color(0xEB262628), shadowRadius = 22.dp, shadowAlpha = 0.24f, highlightAlpha = 0.85f,
    ),
    Thick(
        blur = 28.dp, refractionHeight = 18.dp, refractionAmount = 22.dp, saturation = 1.8f,
        fill = Color(0xB81C1C1E), dim = Color(0x00000000), sheen = 0.06f,
        fallback = Color(0xF71C1C1E), shadowRadius = 34.dp, shadowAlpha = 0.38f, highlightAlpha = 0.9f,
    ),
}

private val platformBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Liquid Glass material: what is behind the control is blurred, saturated and bent at the rim
 * (lens refraction), with a specular rim highlight, a soft shadow and a tint layer. Pressing an
 * interactive control swells it slightly, like iOS 26 glass.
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
    val scale by animateFloatAsState(if (pressed) 1.08f else 1f, spring(dampingRatio = 0.6f, stiffness = 500f), label = "glassScale")
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            colorControls(saturation = style.saturation)
            blur(style.blur.toPx())
            lens(refractionHeight = style.refractionHeight.toPx(), refractionAmount = style.refractionAmount.toPx(), depthEffect = true)
        },
        highlight = { Highlight(width = 0.8.dp, alpha = style.highlightAlpha) },
        shadow = { Shadow(radius = style.shadowRadius, color = Color.Black.copy(alpha = style.shadowAlpha)) },
        layerBlock = {
            scaleX = scale
            scaleY = scale
        },
        onDrawSurface = {
            when {
                tint != Color.Unspecified -> drawRect(tint.copy(alpha = if (platformBlur) 0.86f else 0.95f))
                !platformBlur -> drawRect(style.fallback)
                else -> {
                    drawRect(style.fill)
                    if (style.dim.alpha > 0f) drawRect(style.dim)
                }
            }
            if (style.sheen > 0f) {
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = style.sheen),
                        0.5f to Color.Transparent,
                        startY = 0f,
                        endY = size.height,
                    ),
                )
            }
            if (pressed) drawRect(Color.White.copy(alpha = 0.08f))
        },
    )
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
