package io.github.louis1618.nosoundcamera.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

val CameraYellow = Color(0xFFFFD60A)
val RecordRed = Color(0xFFFF3B30)

/** The live camera preview, recorded so glass controls can blur and refract it. */
val LocalBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }

/** Device orientation (0/90/180/270) for upright icons. */
val LocalDeviceOrientation = staticCompositionLocalOf { 0 }

/**
 * Liquid Glass material: the camera image behind the control is blurred, saturated and bent
 * at the rim (lens refraction), with a specular highlight and a soft shadow. Pressing an
 * interactive control swells it slightly, like iOS 26 glass.
 */
@Composable
fun Modifier.glass(
    shape: Shape,
    tint: Color = Color.Unspecified,
    clear: Boolean = false,
    pressed: Boolean = false,
): Modifier {
    val backdrop = LocalBackdrop.current
    val scale by animateFloatAsState(if (pressed) 1.1f else 1f, spring(dampingRatio = 0.6f, stiffness = 500f), label = "glassScale")
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(if (clear) 2.dp.toPx() else 8.dp.toPx())
            lens(refractionHeight = 12.dp.toPx(), refractionAmount = 24.dp.toPx(), depthEffect = true)
        },
        highlight = { Highlight.Default },
        shadow = { Shadow(radius = 16.dp, color = Color.Black.copy(alpha = 0.12f)) },
        layerBlock = {
            scaleX = scale
            scaleY = scale
        },
        onDrawSurface = {
            val surface = when {
                tint != Color.Unspecified -> tint.copy(alpha = 0.85f)
                clear -> Color.White.copy(alpha = 0.04f)
                else -> Color(0x33FFFFFF)
            }
            drawRect(surface)
            drawRect(Color.Black.copy(alpha = if (clear) 0.06f else 0.12f))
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

/** Round glass button with an icon, as used all over the iOS 26 camera. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    tint: Color = Color.Unspecified,
    iconTint: Color? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier
            .size(size)
            .glass(CircleShape, tint = tint, pressed = pressed)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = iconTint ?: if (active) CameraYellow else Color.White,
            modifier = Modifier.size(size * 0.5f).upright(),
        )
    }
}
