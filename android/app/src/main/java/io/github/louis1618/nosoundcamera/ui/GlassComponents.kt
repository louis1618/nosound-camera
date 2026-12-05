package io.github.louis1618.nosoundcamera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// One set of Liquid Glass building blocks for every overlay, menu, sheet and list in the app.

// MARK: surfaces and buttons

@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    style: GlassStyle = GlassStyle.Regular,
    tint: Color = Color.Unspecified,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.glass(shape, tint = tint, style = style), content = content)
}

/** Capsule glass button. [prominent] fills it with the accent colour (iOS "prominent glass"). */
@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    prominent: Boolean = false,
    accent: Color = IosBlue,
    destructive: Boolean = false,
    enabled: Boolean = true,
    style: GlassStyle = GlassStyle.Regular,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fg = when {
        !enabled -> Color.White.copy(alpha = 0.35f)
        prominent -> if (accent == CameraYellow) Color.Black else Color.White
        destructive -> IosRed
        else -> Color.White
    }
    Row(
        modifier
            .heightIn(min = 44.dp)
            .glass(capsule(), tint = if (prominent && enabled) accent else Color.Unspecified, pressed = pressed, style = style)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                Haptics.tap()
                onClick()
            }
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(19.dp))
            if (text.isNotEmpty()) Spacer(Modifier.width(6.dp))
        }
        if (text.isNotEmpty()) {
            Text(text, color = fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Floating capsule bar holding glass buttons (Photos viewer toolbar, editor bars). */
@Composable
fun GlassToolbar(
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyle.Regular,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .glass(capsule(), style = style)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Plain icon inside a glass toolbar. */
@Composable
fun ToolbarIcon(icon: ImageVector, description: String, tint: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled) { Haptics.tap(); onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = if (enabled) tint else tint.copy(alpha = 0.3f), modifier = Modifier.size(23.dp))
    }
}

// MARK: top bar

/** Page header: glass back button, centred title, trailing glass actions (iOS 26 navigation bar). */
@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        modifier
            .fillMaxWidth()
            .padding(top = top + 4.dp, start = 12.dp, end = 12.dp, bottom = 4.dp)
            .height(48.dp),
    ) {
        if (onBack != null) {
            GlassIconButton(
                Icons.AutoMirrored.Rounded.ArrowBackIos, "Back",
                modifier = Modifier.align(Alignment.CenterStart),
                rotateWithDevice = false,
                onClick = onBack,
            )
        }
        Column(Modifier.align(Alignment.Center).widthIn(max = 220.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = LabelSecondary, fontSize = 12.sp, maxLines = 1)
        }
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

// MARK: sheet

/**
 * Bottom sheet in thick glass that floats above the content with rounded corners, like iOS 26.
 * Drag the grabber or header down, tap the dimmed area, or press back to dismiss.
 */
@Composable
fun GlassSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    fullHeight: Boolean = false,
    scrollable: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(enabled = visible) { onDismiss() }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val density = LocalDensity.current
    val dismissDistance = with(density) { 110.dp.toPx() }
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(visible = visible, enter = fadeIn(tween(220)), exit = fadeOut(tween(200))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            )
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = 420f)) { it },
            exit = slideOutVertically(tween(230)) { it },
        ) {
            val scope = rememberCoroutineScope()
            val drag = remember { Animatable(0f) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = top + 10.dp, start = 8.dp, end = 8.dp, bottom = bottom + 8.dp)
                    .then(if (fullHeight) Modifier.fillMaxHeight() else Modifier)
                    .offset { IntOffset(0, drag.value.roundToInt()) }
                    .glass(RoundedCornerShape(38.dp), style = GlassStyle.Thick)
                    // Swallow taps so they do not reach the scrim.
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (drag.value > dismissDistance) onDismiss()
                                    scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f)) }
                                },
                                onDragCancel = { scope.launch { drag.animateTo(0f) } },
                            ) { change, dy ->
                                change.consume()
                                scope.launch { drag.snapTo((drag.value + dy).coerceAtLeast(0f)) }
                            }
                        },
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 7.dp)
                            .size(width = 36.dp, height = 5.dp)
                            .clip(capsule())
                            .background(Color.White.copy(alpha = 0.28f)),
                    )
                    if (title != null || leading != null || trailing != null) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp).height(44.dp)) {
                            Box(Modifier.align(Alignment.CenterStart)) { leading?.invoke() }
                            if (title != null) {
                                Text(
                                    title,
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                            Box(Modifier.align(Alignment.CenterEnd)) {
                                if (trailing != null) {
                                    trailing()
                                } else {
                                    GlassIconButton(Icons.Rounded.Close, "Close", size = 36.dp, rotateWithDevice = false, onClick = onDismiss)
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(10.dp))
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(if (fullHeight) Modifier.weight(1f) else Modifier)
                        .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(bottom = 14.dp),
                    content = content,
                )
            }
        }
    }
}

// MARK: alert

enum class GlassActionRole { DEFAULT, PREFERRED, CANCEL, DESTRUCTIVE }

data class GlassAction(val label: String, val role: GlassActionRole = GlassActionRole.DEFAULT, val onClick: () -> Unit)

/** Centred alert (iOS 26: thick glass, large corner radius, capsule buttons). */
@Composable
fun GlassAlert(
    visible: Boolean,
    title: String,
    message: String? = null,
    actions: List<GlassAction>,
    onDismiss: () -> Unit,
) {
    BackHandler(enabled = visible) { onDismiss() }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).pointerInput(Unit) { detectTapGestures { } })
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.72f, stiffness = 520f), initialScale = 1.15f),
            exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.94f),
        ) {
            Column(
                Modifier
                    .width(300.dp)
                    .glass(RoundedCornerShape(34.dp), style = GlassStyle.Thick)
                    .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                if (message != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(message, color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(18.dp))
                if (actions.size == 2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        actions.forEach { ActionButton(it, Modifier.weight(1f)) }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        actions.forEach { ActionButton(it, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionButton(a: GlassAction, m: Modifier) {
    val fg = if (a.role == GlassActionRole.DESTRUCTIVE) IosRed else Color.White
    Box(
        m
            .height(48.dp)
            .clip(capsule())
            .background(if (a.role == GlassActionRole.PREFERRED) IosBlue else Color.White.copy(alpha = 0.12f))
            .clickable { Haptics.tap(); a.onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            a.label,
            color = fg,
            fontSize = 17.sp,
            fontWeight = if (a.role == GlassActionRole.CANCEL) FontWeight.Normal else FontWeight.SemiBold,
        )
    }
}

// MARK: menus

data class GlassMenuItem(
    val title: String,
    val icon: ImageVector? = null,
    val checked: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val subtitle: String? = null,
    val onClick: () -> Unit,
)

/** Shows menus above the whole screen; one host sits at the root of each screen. */
@Stable
class GlassOverlayState {
    internal var menu by mutableStateOf<MenuRequestHolder?>(null)

    fun showMenu(anchor: Rect, sections: List<List<GlassMenuItem>>, alignEnd: Boolean = true) {
        Haptics.tap()
        menu = MenuRequestHolder(anchor, sections, alignEnd)
    }

    fun dismiss() {
        menu = null
    }
}

class MenuRequestHolder internal constructor(val anchor: Rect, val sections: List<List<GlassMenuItem>>, val alignEnd: Boolean)

val LocalGlassOverlay = staticCompositionLocalOf<GlassOverlayState?> { null }

@Composable
fun rememberGlassOverlayState() = remember { GlassOverlayState() }

/** Root of a screen: provides [LocalGlassOverlay] and draws open menus above [content]. */
@Composable
fun GlassOverlayHost(state: GlassOverlayState = rememberGlassOverlayState(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGlassOverlay provides state) {
        Box(Modifier.fillMaxSize()) {
            content()
            GlassMenuLayer(state)
        }
    }
}

/** Remembers a composable's bounds (in root coordinates) so a menu can grow out of it. */
@Composable
fun rememberAnchor(): AnchorState = remember { AnchorState() }

@Stable
class AnchorState {
    var bounds by mutableStateOf(Rect.Zero)
        internal set
}

fun Modifier.anchor(state: AnchorState): Modifier = onGloballyPositioned { state.bounds = it.boundsInRoot() }

@Composable
private fun GlassMenuLayer(state: GlassOverlayState) {
    val request = state.menu
    BackHandler(enabled = request != null) { state.dismiss() }
    var last by remember { mutableStateOf<MenuRequestHolder?>(null) }
    androidx.compose.runtime.SideEffect { if (request != null && last !== request) last = request }
    val shown = request ?: last ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        if (request != null) {
            Box(Modifier.fillMaxSize().pointerInput(request) { detectTapGestures { state.dismiss() } })
        }
        val menuWidth = 250.dp
        val widthPx = with(density) { menuWidth.toPx() }
        val screenW = with(density) { maxWidth.toPx() }
        val screenH = with(density) { maxHeight.toPx() }
        val gap = with(density) { 8.dp.toPx() }
        val a = shown.anchor
        val x = (if (shown.alignEnd) a.right - widthPx else a.left).coerceIn(gap, screenW - widthPx - gap)
        val rows = shown.sections.sumOf { it.size }
        val estimate = with(density) { (rows * 46 + shown.sections.size * 8 + 12).dp.toPx() }
        val below = a.bottom + gap + estimate < screenH
        val y = if (below) a.bottom + gap else (a.top - gap - estimate).coerceAtLeast(gap)
        val origin = TransformOrigin(
            ((a.center.x - x) / widthPx).coerceIn(0f, 1f),
            if (below) 0f else 1f,
        )
        AnimatedVisibility(
            visible = request != null,
            modifier = Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) },
            enter = fadeIn(tween(120)) + scaleIn(spring(dampingRatio = 0.78f, stiffness = 600f), initialScale = 0.5f, transformOrigin = origin),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f, transformOrigin = origin),
        ) {
            Column(
                Modifier
                    .width(menuWidth)
                    .glass(RoundedCornerShape(26.dp), style = GlassStyle.Thick)
                    .padding(vertical = 6.dp),
            ) {
                shown.sections.forEachIndexed { si, section ->
                    if (si > 0) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(6.dp).background(Color.Black.copy(alpha = 0.18f)))
                    section.forEach { item ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .clickable(enabled = item.enabled) {
                                    Haptics.tap()
                                    state.dismiss()
                                    item.onClick()
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.width(22.dp)) {
                                if (item.checked) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(17.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    color = when {
                                        !item.enabled -> Color.White.copy(alpha = 0.3f)
                                        item.destructive -> IosRed
                                        else -> Color.White
                                    },
                                    fontSize = 16.sp,
                                )
                                if (item.subtitle != null) Text(item.subtitle, color = LabelSecondary, fontSize = 12.sp)
                            }
                            if (item.icon != null) {
                                Icon(item.icon, null, tint = if (item.destructive) IosRed else Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    if (request == null) {
        // Drop the last menu once its exit animation has had time to run.
        androidx.compose.runtime.LaunchedEffect(shown) {
            kotlinx.coroutines.delay(250)
            if (state.menu == null) last = null
        }
    }
}

// MARK: controls

/** iOS switch: green track; the knob stretches while pressed (iOS 26). */
@Composable
fun GlassToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val progress by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.72f, stiffness = 560f), label = "toggle")
    val knobWidth by animateDpAsState(if (pressed) 34.dp else 27.dp, spring(stiffness = 700f), label = "knob")
    Box(
        modifier
            .size(width = 51.dp, height = 31.dp)
            .clip(capsule())
            .background(lerp(Color(0x52787880), IosGreen, progress).copy(alpha = if (enabled) 1f else 0.4f))
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                Haptics.tap()
                onCheckedChange(!checked)
            },
    ) {
        Box(
            Modifier
                .padding(2.dp)
                .offset(x = (51.dp - 4.dp - knobWidth) * progress)
                .size(width = knobWidth, height = 27.dp)
                .shadow(3.dp, capsule())
                .background(Color.White, capsule()),
        )
    }
}

/** iOS slider: thin track, white knob that swells into glass while dragged. */
@Composable
fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    accent: Color = Color.White,
    centred: Boolean = false,
    onValueChangeFinished: () -> Unit = {},
) {
    var dragging by remember { mutableStateOf(false) }
    val knob by animateDpAsState(if (dragging) 34.dp else 24.dp, spring(stiffness = 600f), label = "sliderKnob")
    val span = range.endInclusive - range.start
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(range) {
                detectTapGestures { pos ->
                    val f = (pos.x / size.width).coerceIn(0f, 1f)
                    onValueChange(range.start + f * span)
                    onValueChangeFinished()
                }
            }
            .pointerInput(range) {
                detectDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false; onValueChangeFinished() },
                    onDragCancel = { dragging = false; onValueChangeFinished() },
                ) { change, _ ->
                    change.consume()
                    val f = (change.position.x / size.width).coerceIn(0f, 1f)
                    onValueChange(range.start + f * span)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val fraction = if (span == 0f) 0f else ((value - range.start) / span).coerceIn(0f, 1f)
        val w = maxWidth
        Box(Modifier.fillMaxWidth().height(4.dp).clip(capsule()).background(Color.White.copy(alpha = 0.2f)))
        if (centred) {
            val mid = 0.5f
            val lo = minOf(mid, fraction)
            val hi = maxOf(mid, fraction)
            Box(Modifier.offset(x = w * lo).width(w * (hi - lo)).height(4.dp).clip(capsule()).background(accent))
        } else {
            Box(Modifier.width(w * fraction).height(4.dp).clip(capsule()).background(accent))
        }
        Box(
            Modifier
                .offset(x = (w - knob) * fraction)
                .size(knob)
                .then(
                    if (dragging) Modifier.glass(CircleShape, style = GlassStyle.Clear)
                    else Modifier.shadow(4.dp, CircleShape).background(Color.White, CircleShape),
                ),
        )
    }
}

/** Segmented control with a sliding glass thumb. */
@Composable
fun GlassSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(capsule())
            .background(Color.White.copy(alpha = 0.1f)),
    ) {
        val segment = maxWidth / options.size.coerceAtLeast(1)
        val x by animateDpAsState(segment * selected, spring(dampingRatio = 0.8f, stiffness = 500f), label = "segment")
        Box(
            Modifier
                .offset(x = x)
                .padding(2.dp)
                .width(segment - 4.dp)
                .fillMaxHeight()
                .clip(capsule())
                .background(Color.White.copy(alpha = 0.24f)),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, label ->
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {
                            if (i != selected) Haptics.tick()
                            onSelect(i)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = Color.White, fontSize = 13.sp, fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

/** Floating tab bar (iOS 26): glass capsule with a glass lens over the selected tab. */
@Composable
fun GlassTabBar(
    items: List<Pair<ImageVector, String>>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = IosBlue,
) {
    Row(
        modifier
            .glass(capsule(), style = GlassStyle.Regular)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, (icon, label) ->
            val active = i == selected
            Column(
                Modifier
                    .clip(capsule())
                    .background(if (active) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable { if (!active) Haptics.tick(); onSelect(i) }
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon, null, tint = if (active) accent else Color.White, modifier = Modifier.size(22.dp))
                Text(label, color = if (active) accent else Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

// MARK: grouped lists (Settings, info panels)

/** Rows of a [GlassSection]. */
class GlassSectionScope {
    internal val rows = mutableListOf<@Composable () -> Unit>()
    fun row(content: @Composable () -> Unit) {
        rows += content
    }
}

/** A grouped section: optional header, rounded inset group with hairlines, optional footer. */
@Composable
fun GlassSection(
    title: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    build: GlassSectionScope.() -> Unit,
) {
    val rows = GlassSectionScope().apply(build).rows
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title != null) {
            Text(title, color = LabelSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(Color.White.copy(alpha = 0.08f)),
        ) {
            rows.forEachIndexed { i, row ->
                if (i > 0) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(Separator))
                row()
            }
        }
        if (footer != null) {
            Text(footer, color = LabelSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
        }
    }
}

@Composable
private fun RowShell(
    icon: ImageVector?,
    iconColor: Color,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(iconColor),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(19.dp)) }
            Spacer(Modifier.width(12.dp))
        }
        content()
    }
}

@Composable
fun GlassSwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconColor: Color = IosBlue,
    enabled: Boolean = true,
) {
    RowShell(icon, iconColor, onClick = if (enabled) ({ Haptics.tap(); onChange(!checked) }) else null) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Color.White else Color.White.copy(alpha = 0.4f), fontSize = 16.sp)
            if (subtitle != null) Text(subtitle, color = LabelSecondary, fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        GlassToggle(checked, onChange, enabled = enabled)
    }
}

@Composable
fun GlassValueRow(
    title: String,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    icon: ImageVector? = null,
    iconColor: Color = IosBlue,
    titleColor: Color = Color.White,
    chevron: Boolean = onClick != null,
) {
    RowShell(icon, iconColor, onClick) {
        Text(title, color = titleColor, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (value != null) Text(value, color = LabelSecondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
        if (chevron) {
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Rounded.ChevronRight, null, tint = LabelTertiary, modifier = Modifier.size(22.dp))
        }
    }
}

/** A choice shown as its current value; tapping opens a glass pull-down menu (iOS 26). */
@Composable
fun GlassChoiceRow(
    title: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    icon: ImageVector? = null,
    iconColor: Color = IosBlue,
    subtitle: String? = null,
) {
    val overlay = LocalGlassOverlay.current
    val anchor = rememberAnchor()
    RowShell(icon, iconColor, onClick = {
        overlay?.showMenu(anchor.bounds, listOf(options.mapIndexed { i, o -> GlassMenuItem(o, checked = i == selected) { onSelect(i) } }))
    }) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 16.sp)
            if (subtitle != null) Text(subtitle, color = LabelSecondary, fontSize = 12.sp)
        }
        Row(Modifier.anchor(anchor), verticalAlignment = Alignment.CenterVertically) {
            Text(options.getOrElse(selected) { "" }, color = LabelSecondary, fontSize = 16.sp, maxLines = 1)
            Icon(Icons.Rounded.UnfoldMore, null, tint = LabelSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

/** Small "pill" label on glass (badges, chips such as a detected QR code). */
@Composable
fun GlassChip(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = Color.Unspecified,
    textColor: Color = Color.White,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier
            .wrapContentSize()
            .glass(capsule(), tint = tint)
            .then(if (onClick != null) Modifier.clickable { Haptics.tap(); onClick() } else Modifier)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = textColor, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = textColor, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Gap used inside glass sheets. */
@Composable
fun SheetSpacer(height: Dp = 8.dp) = Spacer(Modifier.height(height))


// MARK: toasts

/**
 * Short confirmations on glass, app-wide. A message posted by a screen that is closing (the
 * editor after saving) is shown by the next [GlassToastHost] on screen.
 */
object GlassToasts {
    var message by mutableStateOf<String?>(null)
        private set
    private var serial = 0L
    internal var id by mutableStateOf(0L)
        private set

    fun show(text: String) {
        message = text
        id = ++serial
    }

    internal fun clear(shownId: Long) {
        if (id == shownId) message = null
    }
}

/** Draws [GlassToasts] below the status bar; put one at the root of each activity's content. */
@Composable
fun GlassToastHost(modifier: Modifier = Modifier) {
    val text = GlassToasts.message
    val id = GlassToasts.id
    // Keeps the text while the chip fades out (a plain holder: no state write in composition).
    val last = remember { arrayOf("") }
    if (text != null) last[0] = text
    androidx.compose.runtime.LaunchedEffect(id) {
        if (text != null) {
            kotlinx.coroutines.delay(2200)
            GlassToasts.clear(id)
        }
    }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            text != null,
            enter = fadeIn(tween(160)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = 500f)) { -it / 2 },
            exit = fadeOut(tween(200)),
            modifier = Modifier.padding(top = top + 56.dp),
        ) {
            GlassChip(last[0])
        }
    }
}
