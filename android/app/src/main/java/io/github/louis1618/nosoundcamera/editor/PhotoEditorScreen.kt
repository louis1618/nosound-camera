package io.github.louis1618.nosoundcamera.editor

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.ChangeHistory
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.FilterCenterFocus
import androidx.compose.material.icons.rounded.Flare
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.InvertColors
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoFilter
import androidx.compose.material.icons.rounded.Rotate90DegreesCcw
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vignette
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle as UiTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.ui.CameraYellow
import io.github.louis1618.nosoundcamera.ui.GlassAction
import io.github.louis1618.nosoundcamera.ui.GlassActionRole
import io.github.louis1618.nosoundcamera.ui.GlassAlert
import io.github.louis1618.nosoundcamera.ui.GlassButton
import io.github.louis1618.nosoundcamera.ui.rememberGlassActionState
import io.github.louis1618.nosoundcamera.ui.GlassActionButton
import io.github.louis1618.nosoundcamera.ui.GlassChip
import io.github.louis1618.nosoundcamera.ui.GlassIconButton
import io.github.louis1618.nosoundcamera.ui.GlassOverlayHost
import io.github.louis1618.nosoundcamera.ui.GlassSlider
import io.github.louis1618.nosoundcamera.ui.GlassToolbar
import io.github.louis1618.nosoundcamera.ui.LabelSecondary
import io.github.louis1618.nosoundcamera.ui.LocalBackdrop
import io.github.louis1618.nosoundcamera.ui.RulerDial
import io.github.louis1618.nosoundcamera.ui.ToolbarIcon
import io.github.louis1618.nosoundcamera.ui.capsule
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PhotoTool(@StringRes val title: Int, val icon: ImageVector) {
    ADJUST(R.string.tool_adjust, Icons.Rounded.Tune),
    FILTERS(R.string.tool_filters, Icons.Rounded.PhotoFilter),
    CROP(R.string.tool_crop, Icons.Rounded.Crop),
    MARKUP(R.string.tool_markup, Icons.Rounded.Draw),
    TEXT(R.string.tool_text, Icons.Rounded.TextFields),
    MOSAIC(R.string.tool_mosaic, Icons.Rounded.BlurOn),
}

val AdjustKey.title: Int
    get() = when (this) {
        AdjustKey.EXPOSURE -> R.string.adj_exposure
        AdjustKey.BRILLIANCE -> R.string.adj_brilliance
        AdjustKey.HIGHLIGHTS -> R.string.adj_highlights
        AdjustKey.SHADOWS -> R.string.adj_shadows
        AdjustKey.CONTRAST -> R.string.adj_contrast
        AdjustKey.BRIGHTNESS -> R.string.adj_brightness
        AdjustKey.BLACK_POINT -> R.string.adj_black_point
        AdjustKey.SATURATION -> R.string.adj_saturation
        AdjustKey.VIBRANCE -> R.string.adj_vibrance
        AdjustKey.WARMTH -> R.string.adj_warmth
        AdjustKey.TINT -> R.string.adj_tint
        AdjustKey.SHARPNESS -> R.string.adj_sharpness
        AdjustKey.DEFINITION -> R.string.adj_definition
        AdjustKey.NOISE_REDUCTION -> R.string.adj_noise
        AdjustKey.VIGNETTE -> R.string.adj_vignette
        AdjustKey.GRAIN -> R.string.adj_grain
        AdjustKey.FADE -> R.string.adj_fade
    }

val AdjustKey.icon: ImageVector
    get() = when (this) {
        AdjustKey.EXPOSURE -> Icons.Rounded.Exposure
        AdjustKey.BRILLIANCE -> Icons.Rounded.Flare
        AdjustKey.HIGHLIGHTS -> Icons.Rounded.LightMode
        AdjustKey.SHADOWS -> Icons.Rounded.DarkMode
        AdjustKey.CONTRAST -> Icons.Rounded.Contrast
        AdjustKey.BRIGHTNESS -> Icons.Rounded.Brightness6
        AdjustKey.BLACK_POINT -> Icons.Rounded.Circle
        AdjustKey.SATURATION -> Icons.Rounded.InvertColors
        AdjustKey.VIBRANCE -> Icons.Rounded.Palette
        AdjustKey.WARMTH -> Icons.Rounded.Thermostat
        AdjustKey.TINT -> Icons.Rounded.Colorize
        AdjustKey.SHARPNESS -> Icons.Rounded.ChangeHistory
        AdjustKey.DEFINITION -> Icons.Rounded.FilterCenterFocus
        AdjustKey.NOISE_REDUCTION -> Icons.Rounded.BlurOn
        AdjustKey.VIGNETTE -> Icons.Rounded.Vignette
        AdjustKey.GRAIN -> Icons.Rounded.Grain
        AdjustKey.FADE -> Icons.Rounded.Gradient
    }

val PhotoFilter.title: Int
    get() = when (this) {
        PhotoFilter.ORIGINAL -> R.string.filter_original
        PhotoFilter.VIVID -> R.string.filter_vivid
        PhotoFilter.VIVID_WARM -> R.string.filter_vivid_warm
        PhotoFilter.VIVID_COOL -> R.string.filter_vivid_cool
        PhotoFilter.DRAMATIC -> R.string.filter_dramatic
        PhotoFilter.DRAMATIC_WARM -> R.string.filter_dramatic_warm
        PhotoFilter.DRAMATIC_COOL -> R.string.filter_dramatic_cool
        PhotoFilter.MONO -> R.string.filter_mono
        PhotoFilter.SILVERTONE -> R.string.filter_silvertone
        PhotoFilter.NOIR -> R.string.filter_noir
        PhotoFilter.FILM -> R.string.filter_film
        PhotoFilter.FADED -> R.string.filter_faded
        PhotoFilter.CINEMATIC -> R.string.filter_cinematic
    }

val Swatches = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF00C7BE, 0xFF007AFF, 0xFFAF52DE, 0xFFFF2D55,
).map { it.toInt() }

/** Crop aspect presets: null = free, 0 = the photo's own ratio. */
private val aspectPresets: List<Pair<Int?, Float?>> = listOf(
    R.string.aspect_free to null, R.string.aspect_original to 0f, R.string.aspect_square to 1f,
    null to 9f / 16f, null to 16f / 9f, null to 4f / 5f, null to 5f / 4f, null to 3f / 4f, null to 4f / 3f, null to 2f / 3f, null to 3f / 2f,
)
private val aspectLabels = listOf(null, null, null, "9:16", "16:9", "4:5", "5:4", "3:4", "4:3", "2:3", "3:2")

/**
 * The iOS Photos editor with CapCut extras: Adjust (17 dials + Auto), Filters with intensity,
 * Crop (aspect presets, free crop, rotate, flip, straighten), Markup (pen, marker,
 * highlighter), Text boxes (move, pinch, rotate, styles) and Mosaic/Blur brushes.
 * Undo/redo, hold-to-compare, and a full-resolution export that keeps the original.
 */
@Composable
fun PhotoEditorScreen(
    source: Bitmap,
    saving: Boolean,
    onCancel: () -> Unit,
    onSave: suspend (PhotoEdit) -> Unit,
    onSaved: () -> Unit,
    initialTool: PhotoTool = PhotoTool.ADJUST,
    demo: PhotoEdit? = null,
) {
    var edit by remember { mutableStateOf(PhotoEdit()) }
    var committed by remember { mutableStateOf(PhotoEdit()) }
    val undo = remember { mutableStateListOf<PhotoEdit>() }
    val redo = remember { mutableStateListOf<PhotoEdit>() }
    var tool by remember { mutableStateOf(initialTool) }
    var adjustKey by remember { mutableStateOf(AdjustKey.EXPOSURE) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var showOriginal by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var selectedText by remember { mutableStateOf<Long?>(null) }
    var editingText by remember { mutableStateOf<TextLayer?>(null) }
    var brush by remember { mutableStateOf(StrokeKind.PEN) }
    var localBrush by remember { mutableStateOf(StrokeKind.MOSAIC) }
    var brushColor by remember { mutableStateOf(Swatches[2]) }
    var brushWidth by remember { mutableFloatStateOf(0.012f) }
    var localWidth by remember { mutableFloatStateOf(0.06f) }
    var aspect by remember { mutableStateOf<Float?>(null) }
    var autoOn by remember { mutableStateOf(false) }
    val sourceImage = remember(source) { source.asImageBitmap() }
    val saveState = rememberGlassActionState()
    // Test hook: a sample edit, then Save pressed as a finger would.
    LaunchedEffect(demo) {
        if (demo == null) return@LaunchedEffect
        edit = demo
        delay(1500)
        saveState.press()
    }

    // Commit to the undo history once a change settles (a slider drag is one step).
    LaunchedEffect(edit) {
        delay(450)
        if (edit != committed) {
            undo.add(committed)
            redo.clear()
            committed = edit
        }
    }
    fun flush() {
        if (edit != committed) {
            undo.add(committed)
            redo.clear()
            committed = edit
        }
    }
    fun doUndo() {
        flush()
        if (undo.isEmpty()) return
        redo.add(edit)
        edit = undo.removeAt(undo.lastIndex)
        committed = edit
        Haptics.tick()
    }
    fun doRedo() {
        if (redo.isEmpty()) return
        undo.add(edit)
        edit = redo.removeAt(redo.lastIndex)
        committed = edit
        Haptics.tick()
    }

    BackHandler {
        when {
            editingText != null -> editingText = null
            !edit.isIdentity -> confirmDiscard = true
            else -> onCancel()
        }
    }

    // MARK: rendering (latest edit wins; the previous render is cancelled)
    val cropping = tool == PhotoTool.CROP
    val renderEdit = remember(edit, cropping) {
        if (cropping) {
            edit.copy(geometry = edit.geometry.copy(cropLeft = 0f, cropTop = 0f, cropRight = 1f, cropBottom = 1f), strokes = emptyList(), texts = emptyList())
        } else {
            edit.copy(texts = emptyList(), strokes = edit.strokes.filter { it.kind == StrokeKind.MOSAIC || it.kind == StrokeKind.BLUR })
        }
    }
    LaunchedEffect(renderEdit, cropping) {
        val bmp = withContext(Dispatchers.Default) { PhotoRenderer.render(source, renderEdit, overlays = false, crop = !cropping) }
        preview = bmp.asImageBitmap()
    }
    val filterThumbs = remember { mutableStateOf<Map<PhotoFilter, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(tool, edit.geometry) {
        if (tool != PhotoTool.FILTERS) return@LaunchedEffect
        filterThumbs.value = withContext(Dispatchers.Default) {
            val small = PhotoRenderer.applyGeometry(source, edit.geometry).let { g ->
                val s = 160f / max(g.width, g.height)
                Bitmap.createScaledBitmap(g, max(1, (g.width * s).roundToInt()), max(1, (g.height * s).roundToInt()), true)
            }
            PhotoFilter.entries.associateWith { f -> PhotoRenderer.render(small, PhotoEdit(filter = f), overlays = false).asImageBitmap() }
        }
    }

    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    GlassOverlayHost {
        val backdrop = rememberLayerBackdrop()
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Column(Modifier.fillMaxSize().layerBackdrop(backdrop).background(Color.Black)) {
                Spacer(Modifier.height(top + 62.dp))
                // MARK: canvas
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    val img = if (showOriginal) sourceImage else preview ?: sourceImage
                    val density = LocalDensity.current
                    val boxW = with(density) { maxWidth.toPx() }
                    val boxH = with(density) { maxHeight.toPx() }
                    val scale = min(boxW / img.width, boxH / img.height)
                    val dispW = img.width * scale
                    val dispH = img.height * scale
                    val dispWdp = with(density) { dispW.toDp() }
                    val dispHdp = with(density) { dispH.toDp() }
                    Box(Modifier.size(dispWdp, dispHdp)) {
                        Image(img, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                        if (cropping) {
                            val (cw, ch) = PhotoRenderer.canvasSize(source.width, source.height, edit.geometry)
                            CropOverlay(
                                geometry = edit.geometry,
                                pixelAspect = cw.toFloat() / ch,
                                aspect = aspect?.let { if (it == 0f) cw.toFloat() / ch else it },
                                onChange = { edit = edit.copy(geometry = it) },
                            )
                        } else if (!showOriginal) {
                            EditorCanvas(
                                edit = edit,
                                tool = tool,
                                selectedText = selectedText,
                                editingTextId = editingText?.id,
                                brush = if (tool == PhotoTool.MOSAIC) localBrush else brush,
                                brushColor = brushColor,
                                brushWidth = if (tool == PhotoTool.MOSAIC) localWidth else brushWidth,
                                onEdit = { edit = it },
                                onSelectText = { selectedText = it },
                                onEditText = { editingText = it },
                                onCompare = { showOriginal = it },
                            )
                        }
                    }
                    if (showOriginal) {
                        GlassChip(stringResource(R.string.original_label), modifier = Modifier.align(Alignment.TopCenter))
                    }
                }
                Spacer(Modifier.height(232.dp + bottom))
            }

            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                // MARK: top bar
                Row(
                    Modifier.fillMaxWidth().padding(top = top + 8.dp, start = 14.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassIconButton(Icons.Rounded.Close, stringResource(R.string.cancel), rotateWithDevice = false, onClick = {
                        if (edit.isIdentity) onCancel() else confirmDiscard = true
                    })
                    Spacer(Modifier.weight(1f))
                    GlassToolbar {
                        ToolbarIcon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.undo), enabled = undo.isNotEmpty() || edit != committed, onClick = ::doUndo)
                        ToolbarIcon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.redo), enabled = redo.isNotEmpty(), onClick = ::doRedo)
                    }
                    Spacer(Modifier.weight(1f))
                    GlassActionButton(
                        label = stringResource(R.string.save),
                        pendingLabel = stringResource(R.string.save_pending),
                        successLabel = stringResource(R.string.save_done),
                        errorLabel = stringResource(R.string.save_retry),
                        onAction = { flush(); onSave(edit) },
                        onSuccess = onSaved,
                        state = saveState,
                        tint = CameraYellow,
                        enabled = !edit.isIdentity,
                    )
                }

                // MARK: tool panel + tabs
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = bottom + 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth().height(162.dp), contentAlignment = Alignment.BottomCenter) {
                        when (tool) {
                            PhotoTool.ADJUST -> AdjustPanel(
                                adjust = edit.adjust,
                                selected = adjustKey,
                                autoOn = autoOn,
                                onSelect = { adjustKey = it },
                                onAuto = {
                                    autoOn = !autoOn
                                    edit = if (autoOn) {
                                        val px = IntArray(source.width * source.height).also { source.getPixels(it, 0, source.width, 0, 0, source.width, source.height) }
                                        edit.copy(adjust = ColorPipeline.autoEnhance(px))
                                    } else {
                                        edit.copy(adjust = Adjustments())
                                    }
                                },
                                onChange = { edit = edit.copy(adjust = edit.adjust.with(adjustKey, it)) },
                            )
                            PhotoTool.FILTERS -> FiltersPanel(
                                selected = edit.filter,
                                intensity = edit.filterIntensity,
                                thumbs = filterThumbs.value,
                                onSelect = { edit = edit.copy(filter = it, filterIntensity = 1f); Haptics.tick() },
                                onIntensity = { edit = edit.copy(filterIntensity = it) },
                            )
                            PhotoTool.CROP -> CropPanel(
                                geometry = edit.geometry,
                                aspect = aspect,
                                onAspect = { a ->
                                    aspect = a
                                    val (cw, ch) = PhotoRenderer.canvasSize(source.width, source.height, edit.geometry)
                                    val target = a?.let { if (it == 0f) cw.toFloat() / ch else it }
                                    if (target != null) edit = edit.copy(geometry = fitAspect(edit.geometry, target, cw.toFloat() / ch))
                                },
                                onChange = { edit = edit.copy(geometry = it) },
                            )
                            PhotoTool.MARKUP -> BrushPanel(
                                kinds = listOf(StrokeKind.PEN to Icons.Rounded.Edit, StrokeKind.MARKER to Icons.Rounded.Brush, StrokeKind.HIGHLIGHTER to Icons.Rounded.BorderColor),
                                kind = brush,
                                onKind = { brush = it },
                                color = brushColor,
                                onColor = { brushColor = it },
                                width = brushWidth,
                                widthRange = 0.003f..0.05f,
                                onWidth = { brushWidth = it },
                            )
                            PhotoTool.MOSAIC -> BrushPanel(
                                kinds = listOf(StrokeKind.MOSAIC to Icons.Rounded.GridOn, StrokeKind.BLUR to Icons.Rounded.BlurOn),
                                kind = localBrush,
                                onKind = { localBrush = it },
                                color = null,
                                onColor = {},
                                width = localWidth,
                                widthRange = 0.02f..0.18f,
                                onWidth = { localWidth = it },
                            )
                            PhotoTool.TEXT -> TextPanel(
                                layer = edit.texts.firstOrNull { it.id == selectedText },
                                onAdd = {
                                    val layer = TextLayer(id = System.nanoTime(), text = "", y = 0.5f)
                                    edit = edit.copy(texts = edit.texts + layer)
                                    selectedText = layer.id
                                    editingText = layer
                                },
                                onUpdate = { l -> edit = edit.copy(texts = edit.texts.map { if (it.id == l.id) l else it }) },
                                onEdit = { editingText = it },
                                onDelete = { l ->
                                    edit = edit.copy(texts = edit.texts.filter { it.id != l.id })
                                    selectedText = null
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(tool.title).uppercase(), color = LabelSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(6.dp))
                    GlassToolbar {
                        PhotoTool.entries.forEach { t ->
                            ToolbarIcon(t.icon, stringResource(t.title), tint = if (t == tool) CameraYellow else Color.White) {
                                flush()
                                tool = t
                                if (t != PhotoTool.TEXT) selectedText = null
                            }
                        }
                    }
                }

                editingText?.let { layer ->
                    TextEntry(
                        layer = edit.texts.firstOrNull { it.id == layer.id } ?: layer,
                        onDone = { text ->
                            edit = if (text.isBlank()) {
                                edit.copy(texts = edit.texts.filter { it.id != layer.id })
                            } else {
                                edit.copy(texts = edit.texts.map { if (it.id == layer.id) it.copy(text = text) else it })
                            }
                            editingText = null
                        },
                    )
                }
                // While saving, the Save button says so itself; nothing else takes a touch.
                if (saving) {
                    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } })
                }
                GlassAlert(
                    visible = confirmDiscard,
                    title = stringResource(R.string.discard_title),
                    actions = listOf(
                        GlassAction(stringResource(R.string.discard_changes), GlassActionRole.DESTRUCTIVE) { confirmDiscard = false; onCancel() },
                        GlassAction(stringResource(R.string.cancel), GlassActionRole.CANCEL) { confirmDiscard = false },
                    ),
                    onDismiss = { confirmDiscard = false },
                )
            }
        }
    }
}

/** Largest rect of [ratio] (pixel aspect) centred on the current crop. */
fun fitAspect(g: Geometry, ratio: Float, canvasAspect: Float): Geometry {
    // In normalised units a crop of width w and height h has pixel aspect (w / h) * canvasAspect.
    val nr = ratio / canvasAspect
    var w = 1f
    var h = w / nr
    if (h > 1f) {
        h = 1f
        w = h * nr
    }
    val cx = ((g.cropLeft + g.cropRight) / 2f).coerceIn(w / 2, 1 - w / 2)
    val cy = ((g.cropTop + g.cropBottom) / 2f).coerceIn(h / 2, 1 - h / 2)
    return g.copy(cropLeft = cx - w / 2, cropRight = cx + w / 2, cropTop = cy - h / 2, cropBottom = cy + h / 2)
}

// MARK: canvas gestures (markup, text, compare)

@Composable
internal fun EditorCanvas(
    edit: PhotoEdit,
    tool: PhotoTool,
    selectedText: Long?,
    editingTextId: Long?,
    brush: StrokeKind,
    brushColor: Int,
    brushWidth: Float,
    onEdit: (PhotoEdit) -> Unit,
    onSelectText: (Long?) -> Unit,
    onEditText: (TextLayer) -> Unit,
    onCompare: (Boolean) -> Unit,
) {
    val current by rememberUpdatedState(edit)
    val selected by rememberUpdatedState(selectedText)
    var drawing by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    val drawingTool = tool == PhotoTool.MARKUP || tool == PhotoTool.MOSAIC
    val gestures = when {
        drawingTool -> Modifier.pointerInput(tool, brush, brushColor, brushWidth) {
            detectDragGestures(
                onDragStart = { p -> drawing = listOf(p.x / size.width to p.y / size.height) },
                onDragEnd = {
                    if (drawing.isNotEmpty()) {
                        val color = if (brush == StrokeKind.HIGHLIGHTER && brushColor == Swatches[0]) Swatches[4] else brushColor
                        onEdit(current.copy(strokes = current.strokes + Stroke(brush, color, brushWidth, drawing)))
                    }
                    drawing = emptyList()
                },
                onDragCancel = { drawing = emptyList() },
            ) { change, _ ->
                change.consume()
                val p = change.position
                drawing = drawing + ((p.x / size.width).coerceIn(0f, 1f) to (p.y / size.height).coerceIn(0f, 1f))
            }
        }
        tool == PhotoTool.TEXT -> Modifier
            .pointerInput(Unit) {
                fun hit(pos: Offset): TextLayer? = current.texts.lastOrNull { t ->
                    val r = PhotoRenderer.textBounds(t, size.width.toFloat(), size.height.toFloat())
                    r.contains(pos.x, pos.y)
                }
                detectTapGestures(
                    onTap = { pos -> onSelectText(hit(pos)?.id) },
                    onDoubleTap = { pos -> hit(pos)?.let { onSelectText(it.id); onEditText(it) } },
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, rotation ->
                    val id = selected ?: return@detectTransformGestures
                    onEdit(
                        current.copy(
                            texts = current.texts.map { t ->
                                if (t.id != id) {
                                    t
                                } else {
                                    t.copy(
                                        x = (t.x + pan.x / size.width).coerceIn(0f, 1f),
                                        y = (t.y + pan.y / size.height).coerceIn(0f, 1f),
                                        size = (t.size * zoom).coerceIn(0.02f, 0.4f),
                                        rotation = t.rotation + rotation,
                                    )
                                }
                            },
                        ),
                    )
                }
            }
        else -> Modifier.pointerInput(Unit) {
            detectTapGestures(onPress = {
                onCompare(true)
                tryAwaitRelease()
                onCompare(false)
            })
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .then(gestures)
            .drawWithContent {
                drawContent()
                drawIntoCanvas { c ->
                    PhotoRenderer.drawOverlays(c.nativeCanvas, size.width, size.height, edit, hideTextId = editingTextId)
                    if (drawing.isNotEmpty()) {
                        val preview = Stroke(
                            if (brush == StrokeKind.MOSAIC || brush == StrokeKind.BLUR) StrokeKind.HIGHLIGHTER else brush,
                            if (brush == StrokeKind.MOSAIC || brush == StrokeKind.BLUR) 0x88FFFFFF.toInt() else brushColor,
                            brushWidth,
                            drawing,
                        )
                        PhotoRenderer.drawOverlays(c.nativeCanvas, size.width, size.height, PhotoEdit(strokes = listOf(preview)))
                    }
                }
                if (tool == PhotoTool.TEXT) {
                    edit.texts.firstOrNull { it.id == selectedText }?.let { t ->
                        val r = PhotoRenderer.textBounds(t, size.width, size.height)
                        val cx = r.centerX()
                        val cy = r.centerY()
                        val rect = Rect(r.left, r.top, r.right, r.bottom)
                        drawContext.transform.rotate(t.rotation, Offset(cx, cy))
                        drawRect(Color.White, rect.topLeft, Size(rect.width, rect.height), style = DrawStroke(width = 1.5.dp.toPx()))
                        drawContext.transform.rotate(-t.rotation, Offset(cx, cy))
                    }
                }
            },
    )
}

// MARK: crop

internal enum class Handle { TL, TR, BL, BR, L, R, T, B, MOVE }

@Composable
private fun CropOverlay(geometry: Geometry, pixelAspect: Float, aspect: Float?, onChange: (Geometry) -> Unit) {
    val g by rememberUpdatedState(geometry)
    var active by remember { mutableStateOf(false) }
    val touch = with(LocalDensity.current) { 30.dp.toPx() }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(aspect, pixelAspect) {
                var handle = Handle.MOVE
                detectDragGestures(
                    onDragStart = { p ->
                        active = true
                        val l = g.cropLeft * size.width
                        val r = g.cropRight * size.width
                        val t = g.cropTop * size.height
                        val b = g.cropBottom * size.height
                        val nearL = abs(p.x - l) < touch
                        val nearR = abs(p.x - r) < touch
                        val nearT = abs(p.y - t) < touch
                        val nearB = abs(p.y - b) < touch
                        handle = when {
                            nearL && nearT -> Handle.TL
                            nearR && nearT -> Handle.TR
                            nearL && nearB -> Handle.BL
                            nearR && nearB -> Handle.BR
                            aspect == null && nearL -> Handle.L
                            aspect == null && nearR -> Handle.R
                            aspect == null && nearT -> Handle.T
                            aspect == null && nearB -> Handle.B
                            else -> Handle.MOVE
                        }
                    },
                    onDragEnd = { active = false },
                    onDragCancel = { active = false },
                ) { change, d ->
                    change.consume()
                    val dx = d.x / size.width
                    val dy = d.y / size.height
                    onChange(dragCrop(g, handle, dx, dy, aspect?.let { it / pixelAspect }))
                }
            }
            .drawWithContent {
                val l = g.cropLeft * size.width
                val r = g.cropRight * size.width
                val t = g.cropTop * size.height
                val b = g.cropBottom * size.height
                val dim = Color.Black.copy(alpha = 0.55f)
                drawRect(dim, Offset.Zero, Size(size.width, t))
                drawRect(dim, Offset(0f, b), Size(size.width, size.height - b))
                drawRect(dim, Offset(0f, t), Size(l, b - t))
                drawRect(dim, Offset(r, t), Size(size.width - r, b - t))
                drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = DrawStroke(1.dp.toPx()))
                if (active) {
                    for (i in 1..2) {
                        val x = l + (r - l) * i / 3f
                        val y = t + (b - t) * i / 3f
                        drawLine(Color.White.copy(alpha = 0.6f), Offset(x, t), Offset(x, b), 0.7.dp.toPx())
                        drawLine(Color.White.copy(alpha = 0.6f), Offset(l, y), Offset(r, y), 0.7.dp.toPx())
                    }
                }
                val hl = 22.dp.toPx()
                val hw = 3.5.dp.toPx()
                for ((cx, cy, sx, sy) in listOf(floatArrayOf(l, t, 1f, 1f), floatArrayOf(r, t, -1f, 1f), floatArrayOf(l, b, 1f, -1f), floatArrayOf(r, b, -1f, -1f))) {
                    drawLine(Color.White, Offset(cx, cy), Offset(cx + hl * sx, cy), hw)
                    drawLine(Color.White, Offset(cx, cy), Offset(cx, cy + hl * sy), hw)
                }
            },
    )
}

/** Moves one handle of the crop (normalised), keeping it inside the image and at [ratio] if set. */
internal fun dragCrop(g: Geometry, handle: Handle, dx: Float, dy: Float, ratio: Float?): Geometry {
    val min = 0.08f
    var l = g.cropLeft
    var t = g.cropTop
    var r = g.cropRight
    var b = g.cropBottom
    when (handle) {
        Handle.MOVE -> {
            val w = r - l
            val h = b - t
            l = (l + dx).coerceIn(0f, 1f - w); r = l + w
            t = (t + dy).coerceIn(0f, 1f - h); b = t + h
        }
        Handle.L -> l = (l + dx).coerceIn(0f, r - min)
        Handle.R -> r = (r + dx).coerceIn(l + min, 1f)
        Handle.T -> t = (t + dy).coerceIn(0f, b - min)
        Handle.B -> b = (b + dy).coerceIn(t + min, 1f)
        else -> {
            val left = handle == Handle.TL || handle == Handle.BL
            val topH = handle == Handle.TL || handle == Handle.TR
            if (left) l = (l + dx).coerceIn(0f, r - min) else r = (r + dx).coerceIn(l + min, 1f)
            if (ratio == null) {
                if (topH) t = (t + dy).coerceIn(0f, b - min) else b = (b + dy).coerceIn(t + min, 1f)
            } else {
                // Height follows width; if that leaves the image, shrink the width instead.
                var w = r - l
                var h = w / ratio
                val maxH = if (topH) b else 1f - t
                if (h > maxH) {
                    h = maxH
                    w = h * ratio
                    if (left) l = r - w else r = l + w
                }
                if (topH) t = b - h else b = t + h
            }
        }
    }
    return g.copy(cropLeft = l, cropTop = t, cropRight = r, cropBottom = b)
}

@Composable
private fun CropPanel(geometry: Geometry, aspect: Float?, onAspect: (Float?) -> Unit, onChange: (Geometry) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(aspectPresets.indices.toList()) { i ->
                val (title, ratio) = aspectPresets[i]
                val label = title?.let { stringResource(it) } ?: aspectLabels[i] ?: ""
                val selected = ratio == aspect
                Text(
                    label,
                    color = if (selected) Color.Black else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(capsule())
                        .background(if (selected) CameraYellow else Color.White.copy(alpha = 0.12f))
                        .clickable { Haptics.tick(); onAspect(ratio) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        RulerDial(
            value = geometry.straighten,
            range = -45f..45f,
            label = "%.1f°".format(geometry.straighten),
            pointsPerUnit = 9f,
            minorStep = 1f,
            majorMarks = listOf(-45f, -30f, -15f, 0f, 15f, 30f, 45f),
            onChange = { onChange(geometry.copy(straighten = (it * 10).roundToInt() / 10f)) },
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            GlassIconButton(Icons.Rounded.Rotate90DegreesCcw, stringResource(R.string.rotate), rotateWithDevice = false, onClick = {
                // Rotating keeps the crop: rotate the rect with the image.
                val g = geometry
                // A mirrored image turns the other way, so add the turn that looks counter-clockwise.
                val turn = if (g.flipH != g.flipV) 1 else 3
                onChange(
                    g.copy(
                        quarterTurns = (g.quarterTurns + turn) % 4,
                        cropLeft = g.cropTop, cropTop = 1f - g.cropRight, cropRight = g.cropBottom, cropBottom = 1f - g.cropLeft,
                    ),
                )
            })
            GlassIconButton(Icons.Rounded.Flip, stringResource(R.string.flip), rotateWithDevice = false, onClick = {
                val g = geometry
                onChange(g.copy(flipH = !g.flipH, cropLeft = 1f - g.cropRight, cropRight = 1f - g.cropLeft))
            })
            GlassButton(stringResource(R.string.reset), onClick = { onAspect(null); onChange(Geometry()) }, enabled = geometry != Geometry())
        }
    }
}

// MARK: adjust

@Composable
internal fun AdjustPanel(
    adjust: Adjustments,
    selected: AdjustKey,
    autoOn: Boolean,
    onSelect: (AdjustKey) -> Unit,
    onAuto: () -> Unit,
    onChange: (Float) -> Unit,
    keys: List<AdjustKey> = AdjustKey.entries,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val value = adjust[selected]
        Text(
            stringResource(selected.title).uppercase() + "  " + (value * 100).roundToInt(),
            color = if (value != 0f) CameraYellow else Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        )
        RulerDial(
            value = value * 100f,
            range = selected.min * 100f..100f,
            label = (value * 100).roundToInt().toString(),
            pointsPerUnit = 3.2f,
            minorStep = 5f,
            majorMarks = listOf(selected.min * 100f, 0f, 100f),
            onChange = { onChange((it / 100f).coerceIn(selected.min, 1f)) },
        )
        Spacer(Modifier.height(6.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item { AdjustDial(Icons.Rounded.AutoFixHigh, if (autoOn) 1f else 0f, selected = false, onClick = onAuto) }
            items(keys) { key ->
                AdjustDial(key.icon, adjust[key], selected = key == selected) { Haptics.tick(); onSelect(key) }
            }
        }
    }
}

@Composable
private fun AdjustDial(icon: ImageVector, value: Float, selected: Boolean, onClick: () -> Unit) {
    val ring = if (value != 0f) CameraYellow else Color.White.copy(alpha = if (selected) 0.9f else 0.35f)
    Box(
        Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .drawWithContent {
                drawContent()
                val stroke = 2.dp.toPx()
                drawCircle(Color.White.copy(alpha = 0.18f), radius = size.minDimension / 2 - stroke, style = DrawStroke(stroke))
                if (value != 0f) {
                    drawArc(
                        ring, startAngle = -90f, sweepAngle = 360f * value.coerceIn(-1f, 1f), useCenter = false,
                        topLeft = Offset(stroke, stroke), size = Size(size.width - 2 * stroke, size.height - 2 * stroke), style = DrawStroke(stroke),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = if (value != 0f) CameraYellow else Color.White, modifier = Modifier.size(22.dp))
    }
}

// MARK: filters

@Composable
internal fun FiltersPanel(
    selected: PhotoFilter,
    intensity: Float,
    thumbs: Map<PhotoFilter, ImageBitmap>,
    onSelect: (PhotoFilter) -> Unit,
    onIntensity: (Float) -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (selected != PhotoFilter.ORIGINAL) {
            Box(Modifier.padding(horizontal = 40.dp)) { GlassSlider(intensity, onIntensity, accent = CameraYellow) }
            Spacer(Modifier.height(8.dp))
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(PhotoFilter.entries) { f ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp).clickable { onSelect(f) }) {
                    Box(
                        Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1C1C1E))
                            .border(if (f == selected) 2.dp else 0.dp, if (f == selected) CameraYellow else Color.Transparent, RoundedCornerShape(12.dp)),
                    ) {
                        thumbs[f]?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                    Text(
                        stringResource(f.title), color = if (f == selected) CameraYellow else Color.White, fontSize = 11.sp,
                        maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

// MARK: brushes

@Composable
private fun BrushPanel(
    kinds: List<Pair<StrokeKind, ImageVector>>,
    kind: StrokeKind,
    onKind: (StrokeKind) -> Unit,
    color: Int?,
    onColor: (Int) -> Unit,
    width: Float,
    widthRange: ClosedFloatingPointRange<Float>,
    onWidth: (Float) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            kinds.forEach { (k, icon) ->
                GlassIconButton(icon, k.name, active = k == kind, rotateWithDevice = false, iconTint = if (k == kind) CameraYellow else Color.White) {
                    Haptics.tick(); onKind(k)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (color != null) {
            ColorSwatches(color, onColor)
            Spacer(Modifier.height(10.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.brush_size), color = LabelSecondary, fontSize = 12.sp, modifier = Modifier.width(52.dp))
            Box(Modifier.weight(1f)) { GlassSlider(width, onWidth, range = widthRange, accent = CameraYellow) }
        }
    }
}

@Composable
fun ColorSwatches(selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
        items(Swatches) { c ->
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(c))
                    .border(if (c == selected) 3.dp else 1.dp, if (c == selected) CameraYellow else Color.White.copy(alpha = 0.4f), CircleShape)
                    .clickable { Haptics.tick(); onSelect(c) },
            )
        }
    }
}

// MARK: text

@Composable
internal fun TextPanel(
    layer: TextLayer?,
    onAdd: () -> Unit,
    onUpdate: (TextLayer) -> Unit,
    onEdit: (TextLayer) -> Unit,
    onDelete: (TextLayer) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (layer == null) {
            GlassButton(stringResource(R.string.add_text), onClick = onAdd, icon = Icons.Rounded.TextFields, prominent = true, accent = CameraYellow)
            return@Column
        }
        ColorSwatches(layer.color) { onUpdate(layer.copy(color = it)) }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextStyle.entries.forEach { st ->
                val on = st == layer.style
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (on) CameraYellow else Color.White.copy(alpha = 0.12f))
                        .clickable { onUpdate(layer.copy(style = st)) },
                    contentAlignment = Alignment.Center,
                ) {
                    val fg = if (on) Color.Black else Color.White
                    when (st) {
                        TextStyle.PLAIN -> Text("Aa", color = fg, fontWeight = FontWeight.Bold)
                        TextStyle.BACKGROUND -> Text("Aa", color = if (on) CameraYellow else Color.Black, fontWeight = FontWeight.Bold, modifier = Modifier.background(fg, RoundedCornerShape(4.dp)).padding(horizontal = 3.dp))
                        TextStyle.OUTLINE -> Text("Aa", color = fg, fontWeight = FontWeight.Black, style = UiTextStyle(drawStyle = DrawStroke(2f)))
                        TextStyle.SHADOW -> Text("Aa", color = fg, fontWeight = FontWeight.Bold, style = UiTextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(2f, 2f), 4f)))
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            GlassIconButton(Icons.Rounded.FormatBold, stringResource(R.string.bold), size = 44.dp, active = layer.bold, rotateWithDevice = false) { onUpdate(layer.copy(bold = !layer.bold)) }
            GlassIconButton(Icons.Rounded.Edit, stringResource(R.string.edit), size = 44.dp, rotateWithDevice = false) { onEdit(layer) }
            GlassIconButton(Icons.Rounded.Delete, stringResource(R.string.delete), size = 44.dp, rotateWithDevice = false) { onDelete(layer) }
        }
    }
}

@Composable
internal fun TextEntry(layer: TextLayer, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(layer.text) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).imePadding().pointerInput(Unit) { detectTapGestures { onDone(text) } }) {
        GlassButton(
            stringResource(R.string.done), onClick = { onDone(text) }, prominent = true, accent = CameraYellow,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = top + 8.dp, end = 14.dp),
        )
        Box(Modifier.align(Alignment.Center).padding(horizontal = 24.dp)) {
            if (text.isEmpty()) {
                Text(stringResource(R.string.text_placeholder), color = Color.White.copy(alpha = 0.4f), fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = UiTextStyle(color = Color(layer.color), fontSize = 32.sp, fontWeight = if (layer.bold) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Center),
                cursorBrush = SolidColor(CameraYellow),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
    }
}
