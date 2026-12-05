package io.github.louis1618.nosoundcamera.editor

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoFilter
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem as ExoItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.gallery.formatDuration
import io.github.louis1618.nosoundcamera.ui.CameraYellow
import io.github.louis1618.nosoundcamera.ui.GlassAction
import io.github.louis1618.nosoundcamera.ui.GlassActionRole
import io.github.louis1618.nosoundcamera.ui.GlassAlert
import io.github.louis1618.nosoundcamera.ui.GlassButton
import io.github.louis1618.nosoundcamera.ui.GlassIconButton
import io.github.louis1618.nosoundcamera.ui.GlassOverlayHost
import io.github.louis1618.nosoundcamera.ui.GlassSlider
import io.github.louis1618.nosoundcamera.ui.GlassSurface
import io.github.louis1618.nosoundcamera.ui.GlassToggle
import io.github.louis1618.nosoundcamera.ui.GlassToolbar
import io.github.louis1618.nosoundcamera.ui.LabelSecondary
import io.github.louis1618.nosoundcamera.ui.LocalBackdrop
import io.github.louis1618.nosoundcamera.ui.ToolbarIcon
import io.github.louis1618.nosoundcamera.ui.capsule
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class VideoTool(@StringRes val title: Int, val icon: ImageVector) {
    TRIM(R.string.trim, Icons.Rounded.ContentCut),
    SPEED(R.string.speed, Icons.Rounded.Speed),
    AUDIO(R.string.volume, Icons.AutoMirrored.Rounded.VolumeUp),
    ADJUST(R.string.tool_adjust, Icons.Rounded.Tune),
    FILTERS(R.string.tool_filters, Icons.Rounded.PhotoFilter),
    CANVAS(R.string.canvas, Icons.Rounded.AspectRatio),
    TEXT(R.string.tool_text, Icons.Rounded.TextFields),
}

/** Adjustments a video can take (no per-pixel detail filters on the GPU path). */
private val videoAdjustKeys = AdjustKey.entries - setOf(AdjustKey.SHARPNESS, AdjustKey.DEFINITION, AdjustKey.NOISE_REDUCTION, AdjustKey.GRAIN)

private val speedPresets = listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f)

private val canvasPresets: List<Pair<String?, Float?>> = listOf(
    null to null, "9:16" to 9f / 16f, "1:1" to 1f, "4:5" to 4f / 5f, "3:4" to 3f / 4f, "16:9" to 16f / 9f, "4:3" to 4f / 3f, "21:9" to 21f / 9f,
)

private const val MIN_CLIP_MS = 300L

/**
 * The video editor: iOS Photos' trimmer plus CapCut's timeline tools — split, duplicate,
 * delete, per-clip speed and volume — and the photo editor's adjustments, filters (same LUT
 * look on video), canvas (aspect, fit/fill, rotate, mirror) and text. Undo/redo; export renders
 * a new video with Media3 Transformer and keeps the original.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoEditorScreen(
    source: VideoSource,
    exportProgress: Int?,
    onCancel: () -> Unit,
    onSave: (VideoEdit) -> Unit,
    onCancelExport: () -> Unit,
    initialTool: VideoTool = VideoTool.TRIM,
) {
    val context = LocalContext.current
    val initial = remember(source) { VideoEdit(clips = listOf(Clip(id = 1L, startMs = 0L, endMs = source.durationMs))) }
    var edit by remember { mutableStateOf(initial) }
    var committed by remember { mutableStateOf(initial) }
    val undo = remember { mutableStateListOf<VideoEdit>() }
    val redo = remember { mutableStateListOf<VideoEdit>() }
    var tool by remember { mutableStateOf(initialTool) }
    var selectedClip by remember { mutableIntStateOf(0) }
    var adjustKey by remember { mutableStateOf(AdjustKey.EXPOSURE) }
    var autoOn by remember { mutableStateOf(false) }
    var selectedText by remember { mutableStateOf<Long?>(null) }
    var editingText by remember { mutableStateOf<TextLayer?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    /** Source time shown while a trim handle is dragged (the player shows the whole source then). */
    var trimPreview by remember { mutableStateOf<Long?>(null) }
    val current by rememberUpdatedState(edit)
    val sel = selectedClip.coerceIn(0, edit.clips.lastIndex)
    val frames = remember(source) { source.frames.map { it.asImageBitmap() } }
    val exporting = exportProgress != null

    // MARK: history (a drag or slider run is one step)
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
    val changed = !edit.isIdentity(source.durationMs)
    BackHandler(enabled = !exporting) {
        when {
            editingText != null -> editingText = null
            changed -> confirmDiscard = true
            else -> onCancel()
        }
    }

    // MARK: player
    var useEffects by remember { mutableStateOf(true) }
    val player = remember(useEffects) {
        ExoPlayer.Builder(context).build().apply {
            // Effects must be set before the first prepare to build the GL pipeline.
            if (useEffects) setVideoEffects(emptyList())
        }
    }
    fun applyClipParams() {
        val c = current.clips.getOrNull(player.currentMediaItemIndex) ?: return
        player.setPlaybackSpeed(c.speed)
        player.volume = if (current.muted) 0f else c.volume.coerceIn(0f, 1f)
    }
    fun seekOut(ms: Long) {
        val e = current
        val (i, t) = e.locate(ms.coerceIn(0, e.durationMs))
        if (i < player.mediaItemCount) player.seekTo(i, t - e.clips[i].startMs)
        position = ms.coerceIn(0, e.durationMs)
    }
    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED || position >= current.durationMs - 50) seekOut(0)
            player.play()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onMediaItemTransition(mediaItem: ExoItem?, reason: Int) = applyClipParams()

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) position = current.durationMs
            }

            override fun onPlayerError(error: PlaybackException) {
                // No GL effects on this device (or this stream): fall back to a colour-matrix preview.
                if (useEffects) useEffects = false
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    DisposableEffect(player, textureView) {
        val tv = textureView
        if (tv != null) player.setVideoTextureView(tv)
        onDispose { if (tv != null) player.clearVideoTextureView(tv) }
    }

    val trimming = trimPreview != null
    // While a handle is dragged the player shows the whole source, so clip changes don't reload it.
    val playlistKey = if (trimming) null else edit.clips.map { Triple(it.id, it.startMs, it.endMs) }
    LaunchedEffect(player, playlistKey, trimming) {
        if (trimming) {
            player.pause()
            player.setMediaItem(ExoItem.fromUri(source.uri))
            player.setPlaybackSpeed(1f)
            player.prepare()
            trimPreview?.let { player.seekTo(it) }
        } else {
            val keep = position
            player.setMediaItems(current.clips.map { VideoPipeline.mediaItem(source.uri, it) })
            player.prepare()
            seekOut(keep.coerceAtMost(current.durationMs))
            applyClipParams()
        }
    }
    LaunchedEffect(trimPreview) { trimPreview?.let { player.seekTo(0, it) } }
    LaunchedEffect(player, edit.clips, edit.muted) { applyClipParams() }
    LaunchedEffect(player, edit.color, useEffects) {
        if (!useEffects) return@LaunchedEffect
        delay(40)
        val lut = withContext(Dispatchers.Default) { VideoPipeline.colorLut(current) }
        player.setVideoEffects(listOfNotNull(lut))
    }
    LaunchedEffect(playing) {
        while (playing) {
            val i = player.currentMediaItemIndex
            val c = current.clips.getOrNull(i)
            if (c != null && trimPreview == null) position = current.clipStart(i) + (player.currentPosition / c.speed).toLong()
            withFrameMillis { }
        }
    }

    // MARK: filter thumbnails and Auto from a middle frame
    val filterThumbs = remember { mutableStateOf<Map<PhotoFilter, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(tool) {
        if (tool != VideoTool.FILTERS || filterThumbs.value.isNotEmpty()) return@LaunchedEffect
        val poster = source.poster ?: return@LaunchedEffect
        filterThumbs.value = withContext(Dispatchers.Default) {
            val s = 160f / max(poster.width, poster.height)
            val small = Bitmap.createScaledBitmap(poster, max(1, (poster.width * s).roundToInt()), max(1, (poster.height * s).roundToInt()), true)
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
                // MARK: preview
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    val density = LocalDensity.current
                    val (ow, oh) = edit.outputSize(source.width, source.height)
                    val boxW = with(density) { maxWidth.toPx() }
                    val boxH = with(density) { maxHeight.toPx() }
                    val scale = min(boxW / ow, boxH / oh)
                    val frameW = ow * scale
                    val frameH = oh * scale
                    val turned = edit.quarterTurns % 2 == 1
                    val rw = if (turned) source.height else source.width
                    val rh = if (turned) source.width else source.height
                    val s = when {
                        edit.aspect == null -> frameW / rw
                        edit.fill -> max(frameW / rw, frameH / rh)
                        else -> min(frameW / rw, frameH / rh)
                    }
                    val vw = with(density) { (source.width * s).toDp() }
                    val vh = with(density) { (source.height * s).toDp() }
                    Box(Modifier.size(with(density) { frameW.toDp() }, with(density) { frameH.toDp() }).clipToBounds().background(Color.Black)) {
                        val matrix = if (useEffects) null else VideoPipeline.approxMatrix(edit)
                        AndroidView(
                            factory = { ctx -> TextureView(ctx).also { textureView = it } },
                            modifier = Modifier
                                .align(Alignment.Center)
                                .requiredSize(vw, vh)
                                .graphicsLayer {
                                    rotationZ = (if (edit.flipH) -90f else 90f) * (edit.quarterTurns % 4)
                                    scaleX = if (edit.flipH) -1f else 1f
                                },
                            update = { tv ->
                                tv.setLayerPaint(matrix?.let { Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(it)) } })
                            },
                        )
                        if (tool == VideoTool.TEXT) {
                            Box(
                                Modifier.fillMaxSize().drawWithContent {
                                    drawIntoCanvas { VideoPipeline.drawFrameOverlay(it.nativeCanvas, size.width, size.height, edit, texts = false) }
                                },
                            )
                            EditorCanvas(
                                edit = PhotoEdit(texts = edit.texts),
                                tool = PhotoTool.TEXT,
                                selectedText = selectedText,
                                editingTextId = editingText?.id,
                                brush = StrokeKind.PEN,
                                brushColor = 0,
                                brushWidth = 0f,
                                onEdit = { e -> edit = edit.copy(texts = e.texts) },
                                onSelectText = { selectedText = it },
                                onEditText = { editingText = it },
                                onCompare = {},
                            )
                        } else {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .drawWithContent {
                                        drawIntoCanvas { VideoPipeline.drawFrameOverlay(it.nativeCanvas, size.width, size.height, edit) }
                                    }
                                    .pointerInput(player) { detectTapGestures { togglePlay() } },
                            )
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        !playing && !trimming && tool != VideoTool.TEXT,
                        enter = fadeIn(), exit = fadeOut(),
                    ) {
                        GlassIconButton(Icons.Rounded.PlayArrow, stringResource(R.string.play), size = 64.dp, rotateWithDevice = false, onClick = ::togglePlay)
                    }
                }
                Spacer(Modifier.height(BOTTOM_CHROME + bottom))
            }

            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                // MARK: top bar
                Row(Modifier.fillMaxWidth().padding(top = top + 8.dp, start = 14.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(Icons.Rounded.Close, stringResource(R.string.cancel), rotateWithDevice = false, onClick = {
                        if (changed) confirmDiscard = true else onCancel()
                    })
                    Spacer(Modifier.weight(1f))
                    GlassToolbar {
                        ToolbarIcon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.undo), enabled = undo.isNotEmpty() || edit != committed, onClick = ::doUndo)
                        ToolbarIcon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.redo), enabled = redo.isNotEmpty(), onClick = ::doRedo)
                    }
                    Spacer(Modifier.weight(1f))
                    GlassButton(stringResource(R.string.save), onClick = { flush(); player.pause(); onSave(edit) }, prominent = true, accent = CameraYellow, enabled = changed && !exporting)
                }

                // MARK: timeline, tool panel and tabs
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(BOTTOM_CHROME + bottom).padding(bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ToolbarIcon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (playing) R.string.pause else R.string.play), onClick = ::togglePlay)
                        Text(
                            formatDuration(position) + " / " + formatDuration(edit.durationMs),
                            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.weight(1f))
                        val clipSpeed = edit.clips[sel].speed
                        if (edit.clips.size > 1 || clipSpeed != 1f) {
                            val segment = stringResource(R.string.segment)
                            val label = buildString {
                                if (edit.clips.size > 1) append("$segment ${sel + 1}/${edit.clips.size}")
                                if (clipSpeed != 1f) append((if (isEmpty()) "" else " · ") + speedLabel(clipSpeed))
                            }
                            Text(label, color = LabelSecondary, fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
                        }
                    }
                    ClipStrip(
                        source = source,
                        frames = frames,
                        edit = edit,
                        selected = sel,
                        position = position,
                        onSelect = { selectedClip = it; Haptics.tick() },
                        onScrubStart = { player.pause() },
                        onScrub = { seekOut(it) },
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        val clip = edit.clips[sel]
                        fun updateClip(c: Clip) {
                            edit = edit.copy(clips = edit.clips.toMutableList().also { it[sel] = c })
                        }
                        when (tool) {
                            VideoTool.TRIM -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                TrimBar(
                                    source = source,
                                    frames = frames,
                                    clip = clip,
                                    onPreview = { trimPreview = it },
                                    onChange = { start, end -> updateClip(clip.copy(startMs = start, endMs = end)) },
                                    onEnd = { trimPreview = null },
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    GlassButton(stringResource(R.string.split), icon = Icons.Rounded.ContentCut, onClick = {
                                        val e = edit.split(position)
                                        if (e != null) {
                                            edit = e
                                            selectedClip = e.locate(position).first
                                            Haptics.tick()
                                        }
                                    })
                                    GlassButton(stringResource(R.string.duplicate), icon = Icons.Rounded.FilterNone, onClick = {
                                        val copy = clip.copy(id = System.nanoTime())
                                        edit = edit.copy(clips = edit.clips.toMutableList().also { it.add(sel + 1, copy) })
                                        selectedClip = sel + 1
                                    })
                                    GlassButton(stringResource(R.string.delete), icon = Icons.Rounded.Delete, destructive = true, enabled = edit.clips.size > 1, onClick = {
                                        edit = edit.copy(clips = edit.clips.filterIndexed { i, _ -> i != sel })
                                        selectedClip = (sel - 1).coerceAtLeast(0)
                                        position = position.coerceAtMost(edit.durationMs)
                                    })
                                }
                            }
                            VideoTool.SPEED -> SpeedPanel(clip.speed) { updateClip(clip.copy(speed = it)) }
                            VideoTool.AUDIO -> AudioPanel(
                                hasAudio = source.hasAudio,
                                muted = edit.muted,
                                volume = clip.volume,
                                onMuted = { edit = edit.copy(muted = it) },
                                onVolume = { updateClip(clip.copy(volume = it)) },
                            )
                            VideoTool.ADJUST -> AdjustPanel(
                                adjust = edit.adjust,
                                selected = adjustKey,
                                autoOn = autoOn,
                                onSelect = { adjustKey = it },
                                onAuto = {
                                    autoOn = !autoOn
                                    val poster = source.poster
                                    edit = if (autoOn && poster != null) {
                                        val px = IntArray(poster.width * poster.height).also { poster.getPixels(it, 0, poster.width, 0, 0, poster.width, poster.height) }
                                        edit.copy(adjust = ColorPipeline.autoEnhance(px))
                                    } else {
                                        edit.copy(adjust = Adjustments())
                                    }
                                },
                                onChange = { edit = edit.copy(adjust = edit.adjust.with(adjustKey, it)) },
                                keys = videoAdjustKeys,
                            )
                            VideoTool.FILTERS -> FiltersPanel(
                                selected = edit.filter,
                                intensity = edit.filterIntensity,
                                thumbs = filterThumbs.value,
                                onSelect = { edit = edit.copy(filter = it, filterIntensity = 1f); Haptics.tick() },
                                onIntensity = { edit = edit.copy(filterIntensity = it) },
                            )
                            VideoTool.CANVAS -> CanvasPanel(edit) { edit = it }
                            VideoTool.TEXT -> TextPanel(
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
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(tool.title).uppercase(), color = LabelSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(6.dp))
                    GlassToolbar {
                        VideoTool.entries.forEach { t ->
                            ToolbarIcon(t.icon, stringResource(t.title), tint = if (t == tool) CameraYellow else Color.White) {
                                flush()
                                tool = t
                                if (t != VideoTool.TEXT) selectedText = null
                            }
                        }
                    }
                    Spacer(Modifier.height(bottom))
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
                AnimatedVisibility(exporting, enter = fadeIn(), exit = fadeOut()) {
                    Box(
                        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).pointerInput(Unit) { detectTapGestures { } },
                        contentAlignment = Alignment.Center,
                    ) {
                        GlassSurface(shape = RoundedCornerShape(26.dp)) {
                            Column(Modifier.padding(horizontal = 26.dp, vertical = 20.dp).width(220.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                val p = exportProgress ?: 0
                                Text(stringResource(R.string.exporting, p), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(14.dp))
                                Box(Modifier.fillMaxWidth().height(6.dp).clip(capsule()).background(Color.White.copy(alpha = 0.18f))) {
                                    Box(Modifier.fillMaxWidth(p / 100f).height(6.dp).clip(capsule()).background(CameraYellow))
                                }
                                Spacer(Modifier.height(16.dp))
                                GlassButton(stringResource(R.string.cancel), onClick = onCancelExport)
                            }
                        }
                    }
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

private val BOTTOM_CHROME = 372.dp

private fun speedLabel(s: Float): String =
    if (s == s.roundToInt().toFloat()) "${s.roundToInt()}×" else "%.2f".format(s).trimEnd('0').trimEnd('.') + "×"

// MARK: timeline

/** All clips laid end to end, sized by their output length, with the playhead. */
@Composable
private fun ClipStrip(
    source: VideoSource,
    frames: List<ImageBitmap>,
    edit: VideoEdit,
    selected: Int,
    position: Long,
    onSelect: (Int) -> Unit,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
) {
    val total = edit.durationMs.coerceAtLeast(1)
    val latest by rememberUpdatedState(edit)
    // Gesture blocks outlive recompositions: always call the newest callbacks.
    val select by rememberUpdatedState(onSelect)
    val scrubStart by rememberUpdatedState(onScrubStart)
    val scrub by rememberUpdatedState(onScrub)
    Canvas(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(50.dp)
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    val ms = (p.x / size.width * latest.durationMs).toLong()
                    select(latest.locate(ms).first)
                    scrubStart()
                    scrub(ms)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragStart = { scrubStart() }) { change, _ ->
                    change.consume()
                    scrub((change.position.x / size.width * latest.durationMs).toLong().coerceIn(0, latest.durationMs))
                }
            },
    ) {
        val gap = 2.dp.toPx()
        val radius = 6.dp.toPx()
        var acc = 0L
        edit.clips.forEachIndexed { i, c ->
            val x0 = acc.toFloat() / total * size.width
            val x1 = (acc + c.outMs).toFloat() / total * size.width
            acc += c.outMs
            val left = x0 + if (i > 0) gap / 2 else 0f
            val right = x1 - if (i < edit.clips.lastIndex) gap / 2 else 0f
            if (right - left < 1f) return@forEachIndexed
            clipRect(left, 0f, right, size.height) {
                drawFilmstrip(frames, source, left, right) { x -> c.startMs + ((x - left) / (right - left) * c.sourceMs).toLong() }
            }
            if (i == selected && edit.clips.size > 1) {
                val w = 2.dp.toPx()
                drawRoundRect(CameraYellow, Offset(left + w / 2, w / 2), Size(right - left - w, size.height - w), CornerRadius(radius), style = DrawStroke(w))
            }
        }
        val x = (position.toFloat() / total * size.width).coerceIn(0f, size.width)
        drawRoundRect(Color.White, Offset(x - 1.5.dp.toPx(), -4.dp.toPx()), Size(3.dp.toPx(), size.height + 8.dp.toPx()), CornerRadius(3f))
    }
}

/** Frames tiled across [left, right], each picked by the source time at its centre. */
private fun DrawScope.drawFilmstrip(frames: List<ImageBitmap>, source: VideoSource, left: Float, right: Float, timeAt: (Float) -> Long) {
    if (frames.isEmpty()) {
        drawRect(Color(0xFF2C2C2E), Offset(left, 0f), Size(right - left, size.height))
        return
    }
    val f0 = frames[0]
    val tileW = max(size.height * f0.width / f0.height.toFloat(), 18.dp.toPx())
    val n = ceil((right - left) / tileW).toInt().coerceAtLeast(1)
    for (k in 0 until n) {
        val tx = left + k * tileW
        val t = timeAt(tx + tileW / 2).coerceIn(0, source.durationMs)
        val idx = (t.toFloat() / source.durationMs * frames.size).toInt().coerceIn(0, frames.lastIndex)
        val img = frames[idx]
        // Centre-crop the frame into the tile.
        val srcAspect = img.width / img.height.toFloat()
        val dstAspect = tileW / size.height
        val (sw, sh) = if (srcAspect > dstAspect) (img.height * dstAspect).toInt() to img.height else img.width to (img.width / dstAspect).toInt()
        drawImage(
            img,
            srcOffset = IntOffset((img.width - sw) / 2, (img.height - sh) / 2),
            srcSize = IntSize(sw.coerceAtLeast(1), sh.coerceAtLeast(1)),
            dstOffset = IntOffset(tx.roundToInt(), 0),
            dstSize = IntSize(ceil(tileW).toInt() + 1, size.height.roundToInt()),
        )
    }
}

/** iOS Photos' trimmer for the selected clip: the whole source with yellow handles. */
@Composable
private fun TrimBar(
    source: VideoSource,
    frames: List<ImageBitmap>,
    clip: Clip,
    onPreview: (Long) -> Unit,
    onChange: (Long, Long) -> Unit,
    onEnd: () -> Unit,
) {
    val latest by rememberUpdatedState(clip)
    val preview by rememberUpdatedState(onPreview)
    val change by rememberUpdatedState(onChange)
    val end by rememberUpdatedState(onEnd)
    var dragging by remember { mutableIntStateOf(0) } // -1 start, 1 end
    val dur = source.durationMs.coerceAtLeast(1)
    Canvas(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(46.dp)
            .pointerInput(dur) {
                val handle = 14.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { p ->
                        val w = size.width - 2 * handle
                        val xs = handle + latest.startMs.toFloat() / dur * w
                        val xe = handle + latest.endMs.toFloat() / dur * w
                        dragging = if (abs(p.x - xs) <= abs(p.x - xe)) -1 else 1
                        preview(if (dragging < 0) latest.startMs else latest.endMs)
                    },
                    onDragEnd = { dragging = 0; end() },
                    onDragCancel = { dragging = 0; end() },
                ) { pointer, _ ->
                    pointer.consume()
                    val w = size.width - 2 * handle
                    val t = ((pointer.position.x - handle) / w * dur).toLong().coerceIn(0, dur)
                    val c = latest
                    if (dragging < 0) {
                        val s = t.coerceAtMost(c.endMs - MIN_CLIP_MS).coerceAtLeast(0)
                        change(s, c.endMs)
                        preview(s)
                    } else {
                        val e = t.coerceAtLeast(c.startMs + MIN_CLIP_MS).coerceAtMost(dur)
                        change(c.startMs, e)
                        preview(e)
                    }
                }
            },
    ) {
        val handle = 14.dp.toPx()
        val left = handle
        val right = size.width - handle
        val w = right - left
        clipRect(left, 0f, right, size.height) {
            drawFilmstrip(frames, source, left, right) { x -> ((x - left) / w * dur).toLong() }
        }
        val xs = left + clip.startMs.toFloat() / dur * w
        val xe = left + clip.endMs.toFloat() / dur * w
        drawRect(Color.Black.copy(alpha = 0.6f), Offset(left, 0f), Size(xs - left, size.height))
        drawRect(Color.Black.copy(alpha = 0.6f), Offset(xe, 0f), Size(right - xe, size.height))
        val border = 3.dp.toPx()
        val r = 6.dp.toPx()
        // Yellow frame with handle tabs, as in Photos.
        drawRect(CameraYellow, Offset(xs, 0f), Size(xe - xs, border))
        drawRect(CameraYellow, Offset(xs, size.height - border), Size(xe - xs, border))
        drawRoundRect(CameraYellow, Offset(xs - handle, 0f), Size(handle, size.height), CornerRadius(r))
        drawRoundRect(CameraYellow, Offset(xe, 0f), Size(handle, size.height), CornerRadius(r))
        val chevron = Color.Black.copy(alpha = 0.7f)
        val cy = size.height / 2
        val cw = 3.dp.toPx()
        val ch = 6.dp.toPx()
        listOf(xs - handle / 2 + cw / 2 to -1f, xe + handle / 2 - cw / 2 to 1f).forEach { (cx, dir) ->
            drawLine(chevron, Offset(cx - dir * cw, cy - ch), Offset(cx, cy), strokeWidth = 2.dp.toPx())
            drawLine(chevron, Offset(cx, cy), Offset(cx - dir * cw, cy + ch), strokeWidth = 2.dp.toPx())
        }
    }
}

// MARK: panels

@Composable
private fun SpeedPanel(speed: Float, onSpeed: (Float) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(speedLabel(speed), color = if (speed != 1f) CameraYellow else Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        // Logarithmic: 0.25× … 4× with 1× in the middle.
        Box(Modifier.padding(horizontal = 32.dp)) {
            GlassSlider(
                value = (ln(speed / 0.25f) / ln(16f)).coerceIn(0f, 1f),
                onValueChange = { v ->
                    val raw = 0.25f * 16f.pow(v)
                    val snapped = speedPresets.firstOrNull { abs(it - raw) / it < 0.04f } ?: ((raw * 20).roundToInt() / 20f)
                    onSpeed(snapped)
                },
                accent = CameraYellow,
            )
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(speedPresets) { s ->
                Chip(speedLabel(s), s == speed) { Haptics.tick(); onSpeed(s) }
            }
        }
    }
}

@Composable
private fun AudioPanel(hasAudio: Boolean, muted: Boolean, volume: Float, onMuted: (Boolean) -> Unit, onVolume: (Float) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.keep_audio), color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            GlassToggle(checked = hasAudio && !muted, onCheckedChange = { onMuted(!it) }, enabled = hasAudio)
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.volume), color = LabelSecondary, fontSize = 13.sp, modifier = Modifier.width(64.dp))
            Box(Modifier.weight(1f)) {
                GlassSlider(volume, { onVolume((it * 20).roundToInt() / 20f) }, range = 0f..2f, accent = CameraYellow)
            }
            Text("${(volume * 100).roundToInt()}%", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp).width(44.dp))
        }
    }
}

@Composable
private fun CanvasPanel(edit: VideoEdit, onChange: (VideoEdit) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(canvasPresets) { (label, ratio) ->
                Chip(label ?: stringResource(R.string.aspect_original), ratio == edit.aspect) {
                    Haptics.tick()
                    onChange(edit.copy(aspect = ratio))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(stringResource(R.string.canvas_fill), edit.fill, enabled = edit.aspect != null) { onChange(edit.copy(fill = true)) }
            Chip(stringResource(R.string.canvas_fit), !edit.fill, enabled = edit.aspect != null) { onChange(edit.copy(fill = false)) }
            Spacer(Modifier.width(6.dp))
            GlassIconButton(Icons.Rounded.RotateRight, stringResource(R.string.rotate), rotateWithDevice = false) {
                onChange(edit.copy(quarterTurns = (edit.quarterTurns + 1) % 4))
            }
            GlassIconButton(Icons.Rounded.Flip, stringResource(R.string.flip), rotateWithDevice = false, active = edit.flipH) {
                onChange(edit.copy(flipH = !edit.flipH))
            }
            GlassButton(stringResource(R.string.reset), onClick = {
                onChange(edit.copy(aspect = null, fill = true, quarterTurns = 0, flipH = false))
            }, enabled = edit.aspect != null || edit.quarterTurns != 0 || edit.flipH)
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected && enabled) Color.Black else Color.White.copy(alpha = if (enabled) 1f else 0.35f),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(capsule())
            .background(if (selected && enabled) CameraYellow else Color.White.copy(alpha = 0.12f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
