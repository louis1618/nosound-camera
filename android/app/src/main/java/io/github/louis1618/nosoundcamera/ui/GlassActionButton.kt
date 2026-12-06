package io.github.louis1618.nosoundcamera.ui

import android.util.Log
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.drawBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

/*
 * GlassActionButton, after Liquid Glass UI's (glass-action-button.tsx, MIT, github.com/bilalgursen/liquid-glass):
 * a button for one async action whose arrow is a separate glass droplet. Press it and the droplet
 * melts into the body and stays merged while the action runs and after it succeeds:
 *
 *   idle      [ Save ]  ( → )      the arrow floats apart as a droplet
 *   pending   [ Saving      ◌ ]    merged; a spinner turns where the arrow was
 *   success   [ Saved       ✓ ]    still merged; a check draws itself in and the glass swells
 *
 * If the action throws, the droplet splits off again and [errorLabel] takes the label's place
 * until the next press. Labels change letter by letter, each out of a blur and the dark.
 */

/** The library's three sizes (h-8 / h-10 / h-12): height, left padding, text, icon, and the end's room apart / merged. */
enum class GlassActionSize(val height: Dp, val padStart: Dp, val text: TextUnit, val icon: Dp, val apart: Dp, val merged: Dp) {
    Sm(32.dp, 16.dp, 13.sp, 14.dp, 52.dp, 30.dp),
    Md(40.dp, 20.dp, 14.sp, 16.dp, 65.dp, 36.dp),
    Lg(48.dp, 24.dp, 15.sp, 18.dp, 78.dp, 42.dp),
}

enum class GlassActionPhase { Idle, Pending, Success }

/** What a [GlassActionButton] is doing; hoist it to press or reset the button from outside. */
@Stable
class GlassActionState {
    var phase by mutableStateOf(GlassActionPhase.Idle)
        internal set
    /** The last action failed: the idle label gives way to the error label until the next press. */
    var failed by mutableStateOf(false)
        internal set
    /** Swaps animate only after the first press, never when the button first shows. */
    internal var touched by mutableStateOf(false)
    /** Counts the successes: each one swells the glass once. */
    internal var landed by mutableIntStateOf(0)
    internal var runId = 0
    internal var run: (() -> Unit)? = null

    /** Runs the action as a press does (only while idle). */
    fun press() {
        run?.invoke()
    }

    /** Back to idle: the droplet splits off again, and a running action's result is dropped. */
    fun reset() {
        runId++
        phase = GlassActionPhase.Idle
        failed = false
    }
}

@Composable
fun rememberGlassActionState(): GlassActionState = remember { GlassActionState() }

// Letter by letter: each letter takes 0.25 s on a strong ease-out and starts 0.01 s after the one before it.
private const val LETTER_MS = 250
private const val LETTER_GAP_MS = 10
// The check has drawn itself 0.54 s in; on a success the glass stays swollen until the label and
// the check are in, and this much longer.
private const val CHECK_MS = 540
private const val SUCCESS_WAIT_MS = 600
// Merged, the icon sits this far in from the droplet's centre.
private val MERGED_SHIFT = 3.dp
// A droplet splitting off or melting in swells the glass once, as a hover would (HOVER_SCALE 1.04, 0.16 s).
private const val NOD_MS = 160L
private const val NOD_AT = 0.15f
private val StrongEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
private val Ease = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private const val TAG = "GlassAction"

/**
 * A button for one async action. [onAction] runs on press; the button stays pending until it
 * returns, then shows [successLabel] with a check. [onSuccess] runs once the success has shown
 * (the glass has swollen and let go). [tint]: tinted glass of that colour; unspecified is clear
 * glass. [resetAfterMillis] splits the droplet off again after a success (0 stays merged).
 */
@Composable
fun GlassActionButton(
    label: String,
    onAction: suspend () -> Unit,
    modifier: Modifier = Modifier,
    state: GlassActionState = rememberGlassActionState(),
    pendingLabel: String = label,
    successLabel: String = label,
    errorLabel: String? = null,
    onActionError: ((Throwable) -> Unit)? = null,
    onSuccess: (() -> Unit)? = null,
    resetAfterMillis: Long = 0L,
    tint: Color = Color.Unspecified,
    contentColor: Color = if (tint == Color.Unspecified) Color.White else Color.Black,
    size: GlassActionSize = GlassActionSize.Md,
    enabled: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val action by rememberUpdatedState(onAction)
    val onError by rememberUpdatedState(onActionError)
    val landedCallback by rememberUpdatedState(onSuccess)
    val canRun by rememberUpdatedState(enabled)
    val phase = state.phase
    val shown = when (phase) {
        GlassActionPhase.Pending -> pendingLabel
        GlassActionPhase.Success -> successLabel
        GlassActionPhase.Idle -> if (state.failed) errorLabel ?: label else label
    }

    SideEffect {
        state.run = run@{
            if (state.phase != GlassActionPhase.Idle || !canRun) return@run
            val id = ++state.runId
            state.touched = true
            state.failed = false
            state.phase = GlassActionPhase.Pending
            scope.launch {
                try {
                    action()
                    if (id == state.runId) {
                        state.phase = GlassActionPhase.Success
                        state.landed++
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (id == state.runId) {
                        state.phase = GlassActionPhase.Idle
                        state.failed = true
                    }
                    onError?.invoke(e)
                }
            }
        }
    }
    LaunchedEffect(phase) {
        Log.i(TAG, "phase ${phase.name.lowercase()}: $shown")
        if (phase == GlassActionPhase.Success && resetAfterMillis > 0) {
            delay(resetAfterMillis)
            state.phase = GlassActionPhase.Idle
        }
    }

    val motion = rememberGlassMotion()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    GlassMotionEffect(motion, pressed && enabled && phase == GlassActionPhase.Idle)

    // The droplet: apart while idle and not pressed (a press already melts it in).
    val apart = phase == GlassActionPhase.Idle && !(pressed && enabled)
    val drop = remember { Animatable(if (apart) 1f else 0f) }
    val closing = remember { Animatable(if (apart) 0f else 1f) }
    val nod = remember { Animatable(0f) }
    var firstMode by remember { mutableStateOf(true) }
    LaunchedEffect(apart) {
        launch {
            drop.animateTo(
                if (apart) 1f else 0f,
                if (apart) spring(LiquidTune.DROPLET_OUT_DAMPING, LiquidTune.DROPLET_OUT_STIFFNESS)
                else spring(LiquidTune.DROPLET_IN_DAMPING, LiquidTune.DROPLET_IN_STIFFNESS),
            )
        }
        // How far it is on its way in, at 12 per second.
        launch {
            val to = if (apart) 0f else 1f
            closing.animateTo(to, tween((abs(to - closing.value) / 12f * 1000f).toInt().coerceAtLeast(1), easing = LinearEasing))
        }
        if (firstMode) {
            firstMode = false
            return@LaunchedEffect
        }
        // The nod: at once as it splits off; once it is nearly in as it melts in.
        if (!apart) snapshotFlow { drop.value }.first { it < NOD_AT }
        nod.animateTo(1f, spring(LiquidTune.PRESS_DAMPING, LiquidTune.PRESS_STIFFNESS))
        delay(NOD_MS)
        nod.animateTo(0f, spring(LiquidTune.PRESS_DAMPING, LiquidTune.PRESS_STIFFNESS))
    }

    // A success swells the glass as a press does (with its light), until the label and the check are in.
    LaunchedEffect(state.landed) {
        if (state.landed == 0) return@LaunchedEffect
        val entrance = LETTER_MS + LETTER_GAP_MS * max(0, successLabel.length - 1)
        motion.pulse((max(entrance, CHECK_MS) + SUCCESS_WAIT_MS).toLong())
        landedCallback?.invoke()
    }

    val spacer by animateDpAsState(if (phase == GlassActionPhase.Idle) size.apart - size.merged else 0.dp, tween(300, easing = Ease), label = "dropRoom")
    val shift by animateDpAsState(if (phase == GlassActionPhase.Idle) 0.dp else -MERGED_SHIFT, tween(300, easing = Ease), label = "dropShift")
    val capsuleShape = capsule()
    val glass = if (liquidLensSupported) {
        Modifier.drawBackdrop(
            backdrop = LocalBackdrop.current,
            shape = { RectangleShape },
            effects = {
                val kind = if (tint != Color.Unspecified) LiquidKind.Tinted else LiquidKind.Button
                liquidLens(kind, tint, capsuleShape, motion, LiquidDroplet(drop.value, closing.value))
            },
            highlight = null,
            shadow = null,
            layerBlock = {
                val s = motion.scale * (1f + 0.04f * nod.value)
                scaleX = s
                scaleY = s
            },
        )
    } else {
        // Without the lens it is a plain glass pill with a divider before the arrow.
        Modifier.glass(capsuleShape, tint = tint, pressed = pressed && phase == GlassActionPhase.Idle)
    }
    val description = shown
    Box(
        modifier
            .height(size.height)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .then(glass)
            .glassTouch(motion)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled && phase == GlassActionPhase.Idle, role = Role.Button) {
                state.press()
            }
            .semantics {
                contentDescription = description
                if (phase == GlassActionPhase.Pending) stateDescription = pendingLabel
            },
    ) {
        Row(Modifier.fillMaxHeight().padding(start = size.padStart, end = size.merged), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.animateContentSize(tween(300, easing = Ease)).wrapContentWidth()) {
                key(phase, state.failed) {
                    Row {
                        shown.forEachIndexed { i, ch ->
                            Letter(ch, i, state.touched, contentColor, size.text)
                        }
                    }
                }
            }
            Spacer(Modifier.width(spacer))
        }
        if (!liquidLensSupported && phase == GlassActionPhase.Idle) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .offset(x = -size.height)
                    .padding(vertical = 8.dp)
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(contentColor.copy(alpha = 0.2f)),
            )
        }
        Box(
            Modifier.align(Alignment.CenterEnd).size(size.height).offset(x = shift),
            contentAlignment = Alignment.Center,
        ) {
            key(phase) {
                SwapIn(state.touched) {
                    when (phase) {
                        GlassActionPhase.Pending -> SpinnerIcon(contentColor, size.icon)
                        GlassActionPhase.Success -> CheckIcon(contentColor, size.icon, state.touched)
                        GlassActionPhase.Idle -> ArrowIcon(contentColor, size.icon)
                    }
                }
            }
        }
    }
}

/** One letter of a label, coming out of a 10 px blur and the dark (glass-letter). */
@Composable
private fun Letter(ch: Char, index: Int, animate: Boolean, color: Color, fontSize: TextUnit) {
    val p = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (p.value < 1f) {
            delay((index * LETTER_GAP_MS).toLong())
            p.animateTo(1f, tween(LETTER_MS, easing = StrongEaseOut))
        }
    }
    val v = p.value
    Text(
        ch.toString(),
        color = lerp(Color.Black, color, v),
        fontSize = fontSize,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .alpha(v)
            .then(if (v < 1f) Modifier.blur((10f * (1f - v)).dp, BlurredEdgeTreatment.Unbounded) else Modifier),
    )
}

/** A swapped icon rises out of a soft blur (glass-in: 3 px, 4 px below, 0.25 s). */
@Composable
private fun SwapIn(animate: Boolean, content: @Composable () -> Unit) {
    val p = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(250, easing = StrongEaseOut)) }
    val v = p.value
    Box(
        Modifier
            .graphicsLayer {
                alpha = v
                translationY = (1f - v) * 4.dp.toPx()
            }
            .then(if (v < 1f) Modifier.blur((3f * (1f - v)).dp, BlurredEdgeTreatment.Unbounded) else Modifier),
    ) { content() }
}

private fun stroke(width: Float) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** The idle arrow, optically centred (24-unit box: M4 12h14, m11 5 7 7-7 7). */
@Composable
private fun ArrowIcon(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 24f
        val path = Path().apply {
            moveTo(4f * u, 12f * u); lineTo(18f * u, 12f * u)
            moveTo(11f * u, 5f * u); lineTo(18f * u, 12f * u); lineTo(11f * u, 19f * u)
        }
        drawPath(path, color, style = stroke(2f * u))
    }
}

/** A 9-unit arc of 288° turning once every 0.8 s. */
@Composable
private fun SpinnerIcon(color: Color, size: Dp) {
    val turn by rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Restart), label = "spinAngle",
    )
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 24f
        rotate(turn) {
            drawArc(color, startAngle = 0f, sweepAngle = 288f, useCenter = false, topLeft = Offset(3f * u, 3f * u), size = androidx.compose.ui.geometry.Size(18f * u, 18f * u), style = stroke(2.5f * u))
        }
    }
}

/** A check that draws itself in (glass-draw: 0.42 s, 0.12 s in, ease-in-out). */
@Composable
private fun CheckIcon(color: Color, size: Dp, animate: Boolean) {
    val p = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        delay(120)
        p.animateTo(1f, tween(420, easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)))
    }
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 24f
        val full = Path().apply {
            moveTo(4.5f * u, 12.75f * u); lineTo(10.5f * u, 18.75f * u); lineTo(19.5f * u, 5.25f * u)
        }
        val measure = PathMeasure().apply { setPath(full, false) }
        val part = Path()
        measure.getSegment(0f, measure.length * p.value, part, true)
        drawPath(part, color, style = stroke(2.5f * u))
    }
}
