package io.github.louis1618.nosoundcamera.ui

import android.graphics.RenderEffect
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.effect
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/*
 * Liquid Glass on Android: the glass of Liquid Glass UI (https://liquidglass.onemorethink.dev,
 * MIT, github.com/bilalgursen/liquid-glass), its WebGL2 lens (engine.ts) ported to AGSL with the
 * same numbers. A 120-unit design lens; a bevel height field whose normal drives the inner
 * shading, a rim light with fresnel and a warm caustic; the backdrop bent in at the rim with its
 * colours split, blurred more at the rim than in the middle; 60% of the glass's tint over it
 * (black on a dark page); a press that swells the glass, lets light in where it lands (GLOW) and
 * lights it from within (LIGHT).
 *
 * Not ported (web-only or page-wide): melting into neighbouring glass (COHESION), the rim
 * mirroring the page around it (MIRROR), the cursor light, pulling glass after a held pointer
 * (PULL), and the frost's sharp share on surfaces (frostMix 0.89 is drawn as 1).
 */

/** Which of the library's glasses a surface is. */
enum class LiquidKind {
    /** A button's clear glass: bends the backdrop under 60% tint. */
    Button,
    /** A button's tinted glass: its own colour, thinning towards the rim. */
    Tinted,
    /** What opens over the page (GlassDialog's pane, GlassPopup's surfaces): 10.25 px frost, 60% tint. */
    Surface,
}

/** The library's numbers (engine.ts, glass-layer.tsx, glass-dialog.tsx, glass-popup.tsx). */
object LiquidTune {
    const val DESIGN_HEIGHT = 120f
    const val PRESS_SCALE = 1.08f
    /** Clear glass: how much tint covers the backdrop (GlassLayer's default); black on a dark page. */
    const val TINT = 0.6f
    const val SURFACE_BLUR_DP = 10.25f
    const val SURFACE_SATURATION = 1.5f
    const val SURFACE_BEND_CURVE = 12f
    const val SURFACE_BEND_DEPTH = 0.7f
    /** A surface's edge: a 0.3 px line, white at 79% on dark glass. */
    const val SURFACE_LINE_ALPHA = 0.79f
    const val SURFACE_LINE_DP = 0.3f
    /** SPRINGS.press (omega 16, zeta 0.6), as Compose takes it: stiffness = omega². */
    const val PRESS_STIFFNESS = 16f * 16f
    const val PRESS_DAMPING = 0.6f
    /** SPRINGS.dropletOut / dropletIn. */
    const val DROPLET_OUT_STIFFNESS = 5f * 5f
    const val DROPLET_OUT_DAMPING = 0.72f
    const val DROPLET_IN_STIFFNESS = 13f * 13f
    const val DROPLET_IN_DAMPING = 0.7f
    /** GLOW: a press lets light in (GLOW for wide controls, GLOW_SMALL for small ones). */
    const val GLOW_AMOUNT = 3.55f
    const val GLOW_STACK = 3f
    const val GLOW_HOLD_MS = 200L
    const val GLOW_REACH = 1.65f
    const val GLOW_REACH_SMALL = 0.7f
    const val GLOW_SPREAD = 3f
    const val GLOW_SPREAD_SMALL = 0.7f
    const val GLOW_RISE = 60f
    const val GLOW_RISE_SMALL = 24f
    const val GLOW_FADE = 5.5f
    const val GLOW_SPREAD_SPEED = 5f
    /** LIGHT: white laid over the glass under a press (dark page). */
    const val LIGHT_STRENGTH_DARK = 0.16f
    const val LIGHT_SIZE = 0.9f
    const val LIGHT_MIN_DP = 36f
    const val LIGHT_MAX_DP = 180f
    const val LIGHT_RISE_S = 0.24f
    const val LIGHT_RISE_BOUNCE = 0.2f
    const val LIGHT_FADE_S = 0.42f
    /** MIRROR.bounce: the rim light's far side, × the lit side. */
    const val BOUNCE = 0.6f
    /** DROPLET_GAP: between the separated droplet and the body, × the height. */
    const val DROPLET_GAP = 0.25f
}

internal const val LIQUID_GLASS_AGSL = """
uniform shader content;
uniform float2 uLayer;
uniform float2 uOrigin;
uniform float uUnit;
uniform float uDevicePx;
uniform float2 uCenter;
uniform float2 uHalf;
uniform float4 uCorners;
uniform float4 uFieldCorners;
uniform float uBand;
uniform float uBodyX;
uniform float3 uDrop;
uniform float uBevel;
uniform float uRim;
uniform float uCaustic;
uniform float uInner;
uniform float uTopRefl;
uniform float uTopBase;
uniform float uRimWidth;
uniform float uFresnel;
uniform float uEdgeClear;
uniform float3 uSurface;
uniform float3 uColor;
uniform float4 uBorder;
uniform float uBorderWidth;
uniform float uTextured;
uniform float uFrosted;
uniform float uRefract;
uniform float uMag;
uniform float uDisp;
uniform float uBlurCenter;
uniform float uBlurEdge;
uniform float uBlurShift;
uniform float uFrost;
uniform float uSaturation;
uniform float uBendCurve;
uniform float uEdgeBand;
uniform float4 uGlow;
uniform float4 uLight;
uniform float uBounce;

const float3 LUMA = float3(0.2126, 0.7152, 0.0722);

// What lies beneath, at a point given in design units from the glass's top left.
float3 under(float2 d) {
  float2 p = clamp(uOrigin + d * uUnit, float2(0.5), uLayer - 0.5);
  half4 c = content.eval(p);
  return float3(c.rgb) + (1.0 - float(c.a)) * uSurface;
}
// The backdrop blurred as a mip level of that many halvings would show it.
float3 backdrop(float2 d, float lod) {
  if (lod < 0.3) return under(d);
  float r = 0.5 * exp2(lod) * uDevicePx;
  float3 s = under(d) * 2.0;
  s += under(d + float2(r, r));
  s += under(d + float2(-r, r));
  s += under(d + float2(r, -r));
  s += under(d + float2(-r, -r));
  return s / 6.0;
}
// The sharp bend: the backdrop at p pushed by bend, its colours split slightly.
float3 bent(float2 p, float2 bend, float split, float lod) {
  if (length(bend) * split * uUnit < 0.2) return backdrop(p + bend, lod);
  return float3(
    backdrop(p + bend * (1.0 + split), lod).r,
    backdrop(p + bend, lod).g,
    backdrop(p + bend * (1.0 - split), lod).b);
}
float roundRect(float2 p, float2 b, float r) {
  float2 q = abs(p) - b + r;
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
float bodyRect(float2 p, float4 r) {
  return roundRect(p, uHalf, p.x < 0.0 ? (p.y < 0.0 ? r.x : r.w) : (p.y < 0.0 ? r.y : r.z));
}
// The glass shape: the body, smoothly unioned with a separating droplet.
float shape(float2 p) {
  float body = bodyRect(p - float2(uBodyX, 0.0), uCorners);
  if (uDrop.y > 0.0) {
    float d = length(p - float2(uDrop.x, 0.0)) - uDrop.y;
    float k = max(uDrop.z, 0.001);
    float h = clamp(0.5 + 0.5 * (d - body) / k, 0.0, 1.0);
    body = mix(d, body, h) - k * h * (1.0 - h);
  }
  return body;
}
float field(float2 p) {
  return bodyRect(p - float2(uBodyX, 0.0), uFieldCorners);
}
float dim1(float k) { return pow(clamp(k, 0.0, 1.0), 1.0 / 2.2); }
float3 dim3(float3 k) { return pow(clamp(k, 0.0, 1.0), float3(1.0 / 2.2)); }
float height(float2 p, float bevel) {
  float t = pow(clamp(-shape(p) / bevel, 0.0, 1.0), 1.0 / 1.4);
  return sqrt(1.0 - (1.0 - t) * (1.0 - t));
}

half4 main(float2 fragCoord) {
  float2 local = (fragCoord - uOrigin) / uUnit - uCenter;
  float dist = shape(local);
  // fwidth(dist) of the original: one device px across the edge.
  float aa = uDevicePx;
  float mask = 1.0 - smoothstep(-aa, aa, dist);
  if (mask <= 0.0) return half4(0.0);

  float scale = 1.0;
  float bevel = uBevel;
  float ny = local.y / uHalf.y;
  float nx = (local.x - uBodyX) / uHalf.x;
  float ly = local.y;

  // Surface normal from the bevel height field.
  float e = 1.25 * scale;
  float h = height(local, bevel);
  float2 grad = float2(height(local + float2(e, 0.0), bevel) - h, height(local + float2(0.0, e), bevel) - h) / e;
  float3 normal = normalize(float3(-grad * 42.0 * scale, 1.0));
  float depth = clamp(1.0 - h, 0.0, 1.0);
  float edge = 1.0 - smoothstep(0.0, bevel * uEdgeBand, -dist);
  float2 dir = normalize(float2(shape(local + float2(e, 0.0)) - dist, shape(local + float2(0.0, e)) - dist) + 0.000001);

  float3 glass;
  if (uTextured > 0.5) {
    // Refraction: magnify the middle, bend inwards at the rim, split colours slightly.
    float bendEdge = edge;
    float2 bendDir = dir;
    if (uBand > 0.0) {
      float fd = field(local);
      bendDir = normalize(float2(field(local + float2(e, 0.0)) - fd, field(local + float2(0.0, e)) - fd) + 0.000001);
      bendEdge = 1.0 - smoothstep(0.0, uBand, -fd);
    }
    float2 magnified = local / (uMag * h + 1.0);
    float2 bend = -bendDir * uRefract * pow(bendEdge, uBendCurve);
    float2 at = uCenter + magnified;
    if (uFrosted > 0.5) {
      // Frosted beforehand: the frost hides the colour split, so one bent point is enough.
      glass = under(at + bend);
    } else {
      float lod = max(mix(uBlurCenter, uBlurEdge, pow(bendEdge, 1.3)) + uBlurShift, 0.0);
      glass = bent(at, bend, uDisp * 0.35, lod);
    }
    if (uSaturation != 1.0) glass = max(mix(float3(dot(glass, LUMA)), glass, uSaturation), 0.0);
  } else {
    // Tinted glass: its own colour in the middle, thinning towards the rim.
    glass = mix(uSurface, uColor, 1.0 - edge * uEdgeClear);
  }

  // Top reflection.
  float top = (1.0 - smoothstep(-0.05, 0.75, ny)) * (1.0 - nx * 0.12) * uTopRefl * 0.6 + uTopBase;
  glass *= dim3(1.0 - float3(1.0, 1.0, 0.72) * top);

  // Frosted resting state: the tint covers the clear glass.
  glass = mix(glass, uColor, uFrost * step(0.5, uTextured));

  // Inner shading: just inside the rim, a wide band on the left, a deep ring.
  float up = clamp(-dir.y, 0.0, 1.0);
  float right = clamp(dir.x, 0.0, 1.0);
  float left = clamp(-dir.x, 0.0, 1.0);
  float down = clamp(dir.y, 0.0, 1.0);
  float innerBand = smoothstep(bevel * -0.19, bevel * -0.024, dist);
  glass *= dim1(1.0 - innerBand * (up + left * 0.6 + right * 0.3 + down * 0.15) * uInner * 2.2);
  float deepBand = smoothstep(bevel * -0.73, bevel * -0.13, dist);
  glass *= dim1(1.0 - deepBand * left * uInner * 2.0);
  float hx = (dist + bevel * 0.45) / (bevel * 0.26);
  float ring = exp(-hx * hx);
  glass *= dim1(1.0 - ring * (right * 0.9 + up * 0.5 + left * 0.4 + down * 0.3) * uInner * 1.5);

  // Rim light + fresnel, lit from above (no cursor): white where it lands, its far side bounced.
  float fresnel = pow(clamp(1.0 - normal.z, 0.0, 1.0), 6.0);
  float rimW = max(uDevicePx * 1.1, scale) * uRimWidth;
  float rimLine = 1.0 - smoothstep(0.0, rimW * 1.6, abs(dist + rimW * 1.8));
  float fall = exp(-(ly / (30.0 * scale)) * (ly / (30.0 * scale)));
  float studio = right * right * fall * 0.9 + down * down * 0.2 + left * left * 0.55;
  float3 rimCol = mix(float3(1.0), float3(uBounce), left * 0.85);
  glass += rimCol * (rimLine * studio * uRim + fresnel * right * uFresnel * step(0.001, uRim));

  // Glow: light let in where a press landed (it brightens what is there, keeping its colour).
  if (uGlow.w > 0.0) {
    float glassL = max(dot(glass, LUMA), 0.0001);
    float2 gd = (local - uGlow.xy) / max(uGlow.z, 1.0);
    float glowAt = uGlow.w * exp(-dot(gd, gd));
    glass *= pow(glassL, 1.0 / (1.0 + glowAt)) / glassL;
  }
  // Press light: white, strongest where the press landed, falling off evenly to its radius.
  float white = uLight.w * max(1.0 - length(local - uLight.xy) / max(uLight.z, 0.001), 0.0);
  if (white > 0.0) glass = mix(glass, float3(1.0), min(white, 1.0));

  // Caustic: warm light gathering inside the bottom edge.
  glass += float3(1.0, 0.92, 0.86) * smoothstep(0.72, 0.98, depth) * down * uCaustic;

  // A flat line just inside the edge (surfaces).
  glass = mix(glass, uBorder.rgb, smoothstep(-uBorderWidth - aa, -uBorderWidth + aa, dist) * uBorder.a * step(0.0001, uBorderWidth));

  return half4(half3(clamp(glass, 0.0, 1.0) * mask), half(mask));
}
"""

/** Press, glow and light of one glass, on the library's springs (SPRINGS.press, GLOW, LIGHT). */
@Stable
class GlassMotion {
    internal val press = Animatable(0f)
    internal val glow = Animatable(0f)
    internal val spread = Animatable(0f)
    internal val light = Animatable(0f)
    /** Where the latest press landed, px from the glass's top left. */
    internal var at by mutableStateOf(Offset.Unspecified)
    internal var touching by mutableStateOf(false)
    internal var size by mutableStateOf(IntSize.Zero)
    private var holdUntil = 0L

    /** The swell of a pressed button (PRESS_SCALE), following the press spring. */
    val scale: Float get() = 1f + (LiquidTune.PRESS_SCALE - 1f) * press.value.coerceIn(-0.12f, 1.15f)

    /** How "small" the glass is for GLOW: 1 for an icon, 0 for a label wider than 2.4 × its height. */
    internal val small: Float get() = 1f - glassSmooth(2f, 2.4f, size.width / max(size.height, 1).toFloat())

    /** A press lands (GLOW's `flash`): presses before the last has faded add up, to `stack`. */
    internal suspend fun flash() = coroutineScope {
        if (glow.value < 0.08f) spread.snapTo(0f)
        val level = min(max(glow.value, 0f) + 1f, LiquidTune.GLOW_STACK)
        holdUntil = SystemClock.uptimeMillis() + LiquidTune.GLOW_HOLD_MS
        val rise = glassLerp(LiquidTune.GLOW_RISE, LiquidTune.GLOW_RISE_SMALL, small)
        launch { spread.animateTo(1f, spring(1f, LiquidTune.GLOW_SPREAD_SPEED * LiquidTune.GLOW_SPREAD_SPEED)) }
        glow.animateTo(level, spring(1f, rise * rise))
    }

    /** The press lets go: the light holds for GLOW's `hold` at least, then fades as it spreads. */
    internal suspend fun release() = coroutineScope {
        if (glow.value <= 0.004f) return@coroutineScope
        val wait = holdUntil - SystemClock.uptimeMillis()
        if (wait > 0) delay(wait)
        launch { spread.animateTo(1f, spring(1f, LiquidTune.GLOW_SPREAD_SPEED * LiquidTune.GLOW_SPREAD_SPEED)) }
        glow.animateTo(0f, spring(1f, LiquidTune.GLOW_FADE * LiquidTune.GLOW_FADE))
    }

    /** LIGHT comes up in `rise` seconds with a little bounce, and sinks back in `fade`, without. */
    internal suspend fun lightTo(on: Boolean) {
        val period = if (on) LiquidTune.LIGHT_RISE_S else LiquidTune.LIGHT_FADE_S
        val omega = 2f * PI.toFloat() / period
        light.animateTo(if (on) 1f else 0f, spring(if (on) 1f - LiquidTune.LIGHT_RISE_BOUNCE else 1f, omega * omega))
    }

    /**
     * Swells once as if pressed at its centre, for [holdMillis] (GlassLayer's `pulse`, which takes
     * the light of a press too).
     */
    suspend fun pulse(holdMillis: Long = 160L) = coroutineScope {
        at = Offset(size.width / 2f, size.height / 2f)
        launch { press.animateTo(1f, spring(LiquidTune.PRESS_DAMPING, LiquidTune.PRESS_STIFFNESS)) }
        launch { lightTo(true) }
        val lit = launch { flash() }
        delay(holdMillis)
        lit.cancel()
        launch { lightTo(false) }
        launch { release() }
        press.animateTo(0f, spring(LiquidTune.PRESS_DAMPING, LiquidTune.PRESS_STIFFNESS))
    }
}

@Composable
fun rememberGlassMotion(): GlassMotion = remember { GlassMotion() }

/**
 * Drives [motion]: [pressed] swells it and lets light in where the press landed (a button's
 * GLOW); a finger held anywhere on it lights it from within (LIGHT, every glass).
 */
@Composable
internal fun GlassMotionEffect(motion: GlassMotion, pressed: Boolean) {
    val lit = pressed || motion.touching
    LaunchedEffect(motion, lit) { motion.lightTo(lit) }
    LaunchedEffect(motion, pressed) {
        launch { motion.press.animateTo(if (pressed) 1f else 0f, spring(LiquidTune.PRESS_DAMPING, LiquidTune.PRESS_STIFFNESS)) }
        if (pressed) motion.flash() else motion.release()
    }
}

/** Notes the glass's size, where a finger lands on it and while it is held, without taking the touch. */
fun Modifier.glassTouch(motion: GlassMotion): Modifier = this
    .onSizeChanged { motion.size = it }
    .pointerInput(motion) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            motion.at = down.position
            motion.touching = true
            try {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    if (ev.changes.none { it.pressed }) break
                }
            } finally {
                motion.touching = false
            }
        }
    }

internal fun glassSmooth(a: Float, b: Float, v: Float): Float {
    val t = ((v - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun glassLerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Corner radii (top left, top right, bottom right, bottom left) in px. */
internal fun BackdropEffectScope.cornerRadii(shape: Shape): FloatArray {
    val s = size
    if (shape !is CornerBasedShape) return floatArrayOf(0f, 0f, 0f, 0f)
    val cap = s.minDimension / 2f
    val ltr = layoutDirection == LayoutDirection.Ltr
    val ts = shape.topStart.toPx(s, this)
    val te = shape.topEnd.toPx(s, this)
    val be = shape.bottomEnd.toPx(s, this)
    val bs = shape.bottomStart.toPx(s, this)
    return floatArrayOf(
        min(if (ltr) ts else te, cap),
        min(if (ltr) te else ts, cap),
        min(if (ltr) be else bs, cap),
        min(if (ltr) bs else be, cap),
    )
}

/**
 * A droplet at the body's right end (GlassActionButton): [apart] is the droplet spring (0 merged,
 * 1 apart, overshooting a little), [closing] how far it is on its way in (0–1).
 */
class LiquidDroplet(val apart: Float, val closing: Float)

/** The lens is drawn by the platform: Android 13+ (AGSL). */
val liquidLensSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/** What [liquidLens] makes of a glass of this size (px, dp density) and look. */
fun liquidKindOf(tint: Color, heightPx: Float, density: Float, thick: Boolean): LiquidKind = when {
    tint != Color.Unspecified -> LiquidKind.Tinted
    thick || heightPx > 72f * density -> LiquidKind.Surface
    else -> LiquidKind.Button
}

/**
 * Adds the library's lens to a Backdrop effect chain (Android 13+). [color] is a
 * [LiquidKind.Tinted] glass's own colour. [droplet] gives the body a droplet at its right end.
 */
fun BackdropEffectScope.liquidLens(kind: LiquidKind, color: Color, shape: Shape, motion: GlassMotion, droplet: LiquidDroplet? = null) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val w = size.width
    val h = size.height
    if (w < 2f || h < 2f) return
    val unit = h / LiquidTune.DESIGN_HEIGHT
    val pc = motion.press.value.coerceIn(0f, 1f)
    val surface = kind == LiquidKind.Surface
    val radii = cornerRadii(shape)
    val pill = droplet != null || radii.all { it >= min(w, h) / 2f - 0.5f }
    val bendDepth = if (surface) LiquidTune.SURFACE_BEND_DEPTH else 1f
    val bendCurve = if (surface) LiquidTune.SURFACE_BEND_CURVE else 1.6f
    val corner = radii.max()
    val bevelFull = glassLerp(LiquidTune.DESIGN_HEIGHT * 0.42f, 62f, pc)
    // Shading bands deeper than a square corner would meet in diagonal seams: the bevel stays
    // within the corner, and the bend keeps the depth it has on a pill.
    val bevel = if (pill) bevelFull else min(bevelFull, corner / unit * 1.2f)
    val band = if (pill) 0f else bevelFull * 0.35f * bendDepth

    // The droplet (glass-layer.tsx): apart, the body pulls back by its height and a quarter;
    // the droplet sits at the right end, as tall as the body.
    val hy = h / 2f
    val t = droplet?.apart?.coerceIn(0f, 1.06f) ?: 0f
    val pull = h * (1f + LiquidTune.DROPLET_GAP) * t
    val hx = w / 2f - pull / 2f
    val bodyX = -pull / 2f
    val dropX = w / 2f - h / 2f
    // The gooey bridge opens as the droplet leaves and closes once it has snapped; on its way
    // in it only fills the dip between the two, so the end stays as tall as the rest.
    val bridge = h * 0.34f * glassSmooth(0f, 0.15f, t) * (1f - glassSmooth(0.8f, 1f, t))
    val dip = hypot(hy, pull / 2f) - hy
    val dropK = if (droplet != null) glassLerp(bridge, min(bridge, 4f * dip), droplet.closing.coerceIn(0f, 1f)) else 0f

    if (surface) {
        // The frost: a 10.25 px gaussian (CSS blur), as the platform's blur takes its radius.
        val sigma = LiquidTune.SURFACE_BLUR_DP * density
        blur(max(0f, (sigma - 0.5f) / 0.57735f))
    }
    val shader = obtainRuntimeShader("LiquidGlass", LIQUID_GLASS_AGSL)
    val origin = padding
    shader.setFloatUniform("uLayer", w + 2f * origin, h + 2f * origin)
    shader.setFloatUniform("uOrigin", origin, origin)
    shader.setFloatUniform("uUnit", unit)
    shader.setFloatUniform("uDevicePx", 1f / unit)
    shader.setFloatUniform("uCenter", w / 2f / unit, h / 2f / unit)
    shader.setFloatUniform("uHalf", max(hx / unit, 0.5f), max(hy / unit, 0.5f))
    val cap = (min(hx, hy) - 0.5f).coerceAtLeast(0f) / unit
    val c = FloatArray(4) { i -> if (pill) cap else min(radii[i] / unit, cap) }
    shader.setFloatUniform("uCorners", c[0], c[1], c[2], c[3])
    shader.setFloatUniform("uFieldCorners", min(max(c[0], band), cap), min(max(c[1], band), cap), min(max(c[2], band), cap), min(max(c[3], band), cap))
    shader.setFloatUniform("uBand", band)
    shader.setFloatUniform("uBodyX", bodyX / unit)
    if (droplet != null && t > 0.001f) {
        shader.setFloatUniform("uDrop", dropX / unit, hy / unit, dropK / unit)
    } else {
        shader.setFloatUniform("uDrop", 0f, 0f, 0f)
    }
    shader.setFloatUniform("uBevel", max(bevel, 2f))
    // The light at strength 1: rim, caustic, inner shading, top reflection, fresnel.
    shader.setFloatUniform("uRim", 0.55f)
    shader.setFloatUniform("uCaustic", 0.08f)
    shader.setFloatUniform("uInner", 0.1f)
    shader.setFloatUniform("uTopRefl", 0.3f)
    shader.setFloatUniform("uTopBase", 0.02f)
    shader.setFloatUniform("uRimWidth", 1f)
    shader.setFloatUniform("uFresnel", 0.02f)
    shader.setFloatUniform("uEdgeClear", 0.2f)
    // A dark page: the surface under the glass is black, and so is clear glass's tint.
    shader.setFloatUniform("uSurface", 0f, 0f, 0f)
    if (kind == LiquidKind.Tinted) {
        val a = color.alpha
        shader.setFloatUniform("uColor", color.red * a, color.green * a, color.blue * a)
    } else {
        shader.setFloatUniform("uColor", 0f, 0f, 0f)
    }
    if (surface) {
        shader.setFloatUniform("uBorder", 1f, 1f, 1f, LiquidTune.SURFACE_LINE_ALPHA)
        shader.setFloatUniform("uBorderWidth", LiquidTune.SURFACE_LINE_DP * density / unit)
    } else {
        shader.setFloatUniform("uBorder", 0f, 0f, 0f, 0f)
        shader.setFloatUniform("uBorderWidth", 0f)
    }
    val textured = kind != LiquidKind.Tinted
    shader.setFloatUniform("uTextured", if (textured) 1f else 0f)
    shader.setFloatUniform("uFrosted", if (surface) 1f else 0f)
    shader.setFloatUniform("uRefract", glassLerp(44f, 37f, pc))
    shader.setFloatUniform("uMag", 0f)
    shader.setFloatUniform("uDisp", 0.12f)
    shader.setFloatUniform("uBlurCenter", 0.35f)
    shader.setFloatUniform("uBlurEdge", 2.2f)
    // The blur level follows the screen's density (reference: 2.27 device px per design unit).
    shader.setFloatUniform("uBlurShift", ln(max(unit / 2.27f, 1e-3f)) / ln(2f))
    shader.setFloatUniform("uFrost", if (textured) LiquidTune.TINT else 0f)
    shader.setFloatUniform("uSaturation", if (surface) LiquidTune.SURFACE_SATURATION else 1f)
    shader.setFloatUniform("uBendCurve", bendCurve)
    shader.setFloatUniform("uEdgeBand", 0.35f * bendDepth)
    shader.setFloatUniform("uBounce", LiquidTune.BOUNCE)

    // Where the press landed, from the lens centre (inside the glass).
    val at = motion.at
    val ax = if (at != Offset.Unspecified) (at.x - w / 2f).coerceIn(-w / 2f, w / 2f) else 0f
    val ay = if (at != Offset.Unspecified) (at.y - h / 2f).coerceIn(-h / 2f, h / 2f) else 0f
    // GLOW (buttons): its reach (× the height) widens as it fades.
    val g = motion.glow.value
    if (!surface && g > 0.004f) {
        val small = motion.small
        val reach = glassLerp(LiquidTune.GLOW_REACH, LiquidTune.GLOW_REACH_SMALL, small) +
            glassLerp(LiquidTune.GLOW_SPREAD, LiquidTune.GLOW_SPREAD_SMALL, small) * motion.spread.value.coerceIn(0f, 1f)
        shader.setFloatUniform("uGlow", ax / unit, ay / unit, h * reach / unit, g * LiquidTune.GLOW_AMOUNT)
    } else {
        shader.setFloatUniform("uGlow", 0f, 0f, 1f, 0f)
    }
    // LIGHT (every glass): radius 0.9 × the longer side, 36–180 px.
    val l = motion.light.value
    if (l > 0.004f) {
        val span = (LiquidTune.LIGHT_SIZE * max(w, h) / density).coerceIn(LiquidTune.LIGHT_MIN_DP, LiquidTune.LIGHT_MAX_DP) * density
        shader.setFloatUniform("uLight", ax / unit, ay / unit, span / unit, l.coerceIn(0f, 1.2f) * LiquidTune.LIGHT_STRENGTH_DARK)
    } else {
        shader.setFloatUniform("uLight", 0f, 0f, 1f, 0f)
    }
    effect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
}
