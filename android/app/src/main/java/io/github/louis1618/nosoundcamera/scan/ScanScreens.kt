package io.github.louis1618.nosoundcamera.scan

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.ui.CameraYellow
import io.github.louis1618.nosoundcamera.ui.GlassAction
import io.github.louis1618.nosoundcamera.ui.GlassActionRole
import io.github.louis1618.nosoundcamera.ui.GlassAlert
import io.github.louis1618.nosoundcamera.ui.GlassButton
import kotlinx.coroutines.delay
import java.io.IOException
import io.github.louis1618.nosoundcamera.ui.rememberGlassActionState
import io.github.louis1618.nosoundcamera.ui.GlassActionSize
import io.github.louis1618.nosoundcamera.ui.GlassActionPhase
import io.github.louis1618.nosoundcamera.ui.GlassActionButton
import io.github.louis1618.nosoundcamera.ui.GlassChip
import io.github.louis1618.nosoundcamera.ui.GlassMenuItem
import io.github.louis1618.nosoundcamera.ui.GlassSection
import io.github.louis1618.nosoundcamera.ui.GlassSheet
import io.github.louis1618.nosoundcamera.ui.GlassToolbar
import io.github.louis1618.nosoundcamera.ui.GlassTopBar
import io.github.louis1618.nosoundcamera.ui.GlassValueRow
import io.github.louis1618.nosoundcamera.ui.IosBlue
import io.github.louis1618.nosoundcamera.ui.IosOrange
import io.github.louis1618.nosoundcamera.ui.IosRed
import io.github.louis1618.nosoundcamera.ui.LabelSecondary
import io.github.louis1618.nosoundcamera.ui.LocalGlassOverlay
import io.github.louis1618.nosoundcamera.ui.ToolbarIcon
import io.github.louis1618.nosoundcamera.ui.anchor
import io.github.louis1618.nosoundcamera.ui.rememberAnchor
import io.github.louis1618.nosoundcamera.ui.upright
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

@Composable
fun ScanFilter.label(): String = stringResource(
    when (this) {
        ScanFilter.COLOR -> R.string.scan_filter_color
        ScanFilter.GRAYSCALE -> R.string.scan_filter_gray
        ScanFilter.BLACK_WHITE -> R.string.scan_filter_bw
        ScanFilter.PHOTO -> R.string.scan_filter_photo
    },
)

/** Where an upright frame of width/height [frameAspect] lands in a [w]×[h] box (centre crop). */
private fun cropRect(w: Float, h: Float, frameAspect: Float): Rect {
    val (dw, dh) = if (w / h > frameAspect) w to w / frameAspect else h * frameAspect to h
    return Rect(Offset((w - dw) / 2, (h - dh) / 2), Size(dw, dh))
}

/** Where an image of width/height [aspect] lands in a [w]×[h] box (fit). */
private fun fitRect(w: Float, h: Float, aspect: Float): Rect {
    val (dw, dh) = if (w / h > aspect) h * aspect to h else w to w / aspect
    return Rect(Offset((w - dw) / 2, (h - dh) / 2), Size(dw, dh))
}

private fun Rect.at(p: P) = Offset(left + p.x * width, top + p.y * height)

private fun quadPath(r: Rect, q: Quad) = Path().apply {
    val a = r.at(q.tl); val b = r.at(q.tr); val c = r.at(q.br); val d = r.at(q.bl)
    moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
}

// MARK: live overlay

/**
 * The page found in the viewfinder: a translucent yellow plate with a bright outline that glides
 * to each new detection and firms up when the page holds still (just before auto-capture).
 * [frameAspect] is the analysis frame's upright width/height.
 */
@Composable
fun DocumentOverlay(session: ScanSession, frameAspect: Float, modifier: Modifier = Modifier) {
    val live = session.liveQuad
    var last by remember { mutableStateOf<Quad?>(null) }
    LaunchedEffect(live) { if (live != null) last = live }
    val q = live ?: last
    val visible by animateFloatAsState(if (live != null) 1f else 0f, tween(180), label = "docAlpha")
    val firm by animateFloatAsState(if (session.stable) 1f else 0f, tween(220), label = "docFirm")
    val s = spring<Float>(dampingRatio = 0.85f, stiffness = 380f)
    val x0 by animateFloatAsState(q?.tl?.x ?: 0f, s, label = "x0")
    val y0 by animateFloatAsState(q?.tl?.y ?: 0f, s, label = "y0")
    val x1 by animateFloatAsState(q?.tr?.x ?: 1f, s, label = "x1")
    val y1 by animateFloatAsState(q?.tr?.y ?: 0f, s, label = "y1")
    val x2 by animateFloatAsState(q?.br?.x ?: 1f, s, label = "x2")
    val y2 by animateFloatAsState(q?.br?.y ?: 1f, s, label = "y2")
    val x3 by animateFloatAsState(q?.bl?.x ?: 0f, s, label = "x3")
    val y3 by animateFloatAsState(q?.bl?.y ?: 1f, s, label = "y3")
    Box(modifier.fillMaxSize()) {
        if (q != null && visible > 0.01f) {
            Canvas(Modifier.fillMaxSize()) {
                val r = cropRect(size.width, size.height, frameAspect)
                val quad = Quad(P(x0, y0), P(x1, y1), P(x2, y2), P(x3, y3))
                val path = quadPath(r, quad)
                drawPath(path, CameraYellow.copy(alpha = (0.16f + 0.12f * firm) * visible))
                drawPath(path, CameraYellow.copy(alpha = (0.75f + 0.25f * firm) * visible), style = Stroke(width = (2f + 1.5f * firm) * density, join = StrokeJoin.Round))
                for (p in quad.points) drawCircle(CameraYellow.copy(alpha = visible), 4.5f * density, r.at(p))
            }
        }
        val hint = when {
            session.capturing -> stringResource(R.string.scan_processing)
            live == null -> stringResource(R.string.scan_hint_find)
            session.autoCapture -> stringResource(R.string.scan_hint_hold)
            else -> null
        }
        AnimatedVisibility(
            visible = hint != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
        ) {
            GlassChip(hint ?: "", icon = Icons.Rounded.DocumentScanner, modifier = Modifier.upright())
        }
    }
}

/** Filter and Auto/Manual capture, above the mode switcher. */
@Composable
fun ScanBar(session: ScanSession, modifier: Modifier = Modifier) {
    val overlay = LocalGlassOverlay.current
    val anchor = rememberAnchor()
    val labels = ScanFilter.entries.map { it.label() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassChip(
            labels[session.filter.ordinal],
            icon = Icons.Rounded.Tune,
            modifier = Modifier.anchor(anchor),
        ) {
            overlay?.showMenu(anchor.bounds, listOf(ScanFilter.entries.mapIndexed { i, f -> GlassMenuItem(labels[i], checked = f == session.filter) { session.filter = f } }), alignEnd = false)
        }
        GlassChip(
            stringResource(if (session.autoCapture) R.string.scan_auto else R.string.scan_manual),
            icon = if (session.autoCapture) Icons.Rounded.AutoAwesome else Icons.Rounded.TouchApp,
            tint = if (session.autoCapture) CameraYellow else Color.Unspecified,
            textColor = if (session.autoCapture) Color.Black else Color.White,
        ) {
            session.autoCapture = !session.autoCapture
            session.resetLive()
        }
    }
}

/** Stack of the pages scanned so far (in place of the library thumbnail); opens the review. */
@Composable
fun ScanStackButton(session: ScanSession, modifier: Modifier = Modifier) {
    val last = session.pages.lastOrNull()
    val thumb = last?.thumb
    Box(modifier.size(56.dp).clickable { Haptics.tap(); session.reviewing = true }, contentAlignment = Alignment.Center) {
        if (session.pages.size > 1) {
            Box(Modifier.size(44.dp).rotate(-8f).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.55f)))
        }
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(6.dp)).background(Color.White).border(1.dp, Color.White, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                CircularProgressIndicator(Modifier.size(20.dp), color = Color.Gray, strokeWidth = 2.dp)
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).size(22.dp).clip(CircleShape).background(CameraYellow),
            contentAlignment = Alignment.Center,
        ) {
            Text("${session.pages.size}", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// MARK: full-screen layers

/** Every scan screen above the camera: corner editor, review, save sheet. */
@Composable
fun ScanLayers(session: ScanSession) {
    val adjusting = session.adjusting
    AnimatedVisibility(session.reviewing, enter = fadeIn(tween(200)), exit = fadeOut(tween(180))) {
        ScanReviewScreen(session)
    }
    AnimatedVisibility(adjusting != null, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
        var shown by remember { mutableStateOf(adjusting) }
        if (adjusting != null) shown = adjusting
        shown?.let { ScanAdjustScreen(session, it) }
    }
    ScanSaveSheet(session)
}

/** Drag the corners (or sides) of the page on the original photo, with a magnifier. */
@Composable
private fun ScanAdjustScreen(session: ScanSession, page: ScanPage) {
    val image by produceState<ImageBitmap?>(null, page) {
        value = session.preview(page)?.asImageBitmap()
    }
    var quad by remember(page) { mutableStateOf(page.quad) }
    var active by remember { mutableIntStateOf(-1) }
    var touch by remember { mutableStateOf(Offset.Zero) }
    val isNew = session.adjustingNew
    fun close() {
        session.adjusting = null
        session.adjustingNew = false
    }
    fun keep() {
        if (quad != page.quad) session.updateQuad(page, quad)
        close()
    }
    BackHandler { if (isNew) keep() else close() }
    val insets = WindowInsets.systemBars.asPaddingValues()
    Column(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { awaitEachGesture { awaitFirstDown() } }) {
        GlassTopBar(stringResource(R.string.scan_crop))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp, vertical = 16.dp)) {
            val density = LocalDensity.current
            val wPx = with(density) { maxWidth.toPx() }
            val hPx = with(density) { maxHeight.toPx() }
            val r = fitRect(wPx, hPx, page.sourceW.toFloat() / page.sourceH)
            val img = image
            if (img != null) {
                Image(
                    img, null,
                    modifier = Modifier
                        .offset { IntOffset(r.left.toInt(), r.top.toInt()) }
                        .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() }),
                    contentScale = ContentScale.FillBounds,
                )
            } else {
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            }
            val grab = with(density) { 44.dp.toPx() }
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(r) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            // Corners 0..3, sides 4..7 (top, right, bottom, left).
                            val pts = quad.points
                            val handles = pts.map { r.at(it) } + (0 until 4).map { i -> (r.at(pts[i]) + r.at(pts[(i + 1) % 4])) / 2f }
                            val best = handles.indices.minByOrNull { (handles[it] - down.position).getDistance() } ?: return@awaitEachGesture
                            if ((handles[best] - down.position).getDistance() > grab) return@awaitEachGesture
                            down.consume()
                            active = best
                            touch = down.position
                            var prev = down.position
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                val d = c.position - prev
                                prev = c.position
                                touch = c.position
                                c.consume()
                                val nx = d.x / r.width
                                val ny = d.y / r.height
                                fun move(p: P) = P((p.x + nx).coerceIn(0f, 1f), (p.y + ny).coerceIn(0f, 1f))
                                val cur = quad.points.toMutableList()
                                if (best < 4) {
                                    cur[best] = move(cur[best])
                                } else {
                                    val i = best - 4
                                    cur[i] = move(cur[i])
                                    cur[(i + 1) % 4] = move(cur[(i + 1) % 4])
                                }
                                val next = Quad(cur[0], cur[1], cur[2], cur[3])
                                if (next.isConvex()) quad = next
                            }
                            active = -1
                        }
                    },
            ) {
                val path = quadPath(r, quad)
                // Dim everything outside the page.
                val outside = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(r)
                    addPath(path)
                }
                drawPath(outside, Color.Black.copy(alpha = 0.5f))
                drawPath(path, CameraYellow, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                val pts = quad.points
                pts.forEachIndexed { i, p ->
                    val o = r.at(p)
                    drawCircle(Color.White.copy(alpha = if (active == i) 0.35f else 0.18f), 15.dp.toPx(), o)
                    drawCircle(CameraYellow, 15.dp.toPx(), o, style = Stroke(2.5f.dp.toPx()))
                }
                for (i in 0 until 4) {
                    val a = r.at(pts[i])
                    val b = r.at(pts[(i + 1) % 4])
                    val m = (a + b) / 2f
                    drawCircle(CameraYellow, if (active == 4 + i) 7.dp.toPx() else 5.dp.toPx(), m)
                }
                // Magnifier: the photo around the dragged corner at 2.5x, away from the finger.
                val bmp = img
                if (bmp != null && active in 0..3) {
                    val radius = 56.dp.toPx()
                    val left = touch.x > size.width / 2
                    val centre = Offset(if (left) radius + 8.dp.toPx() else size.width - radius - 8.dp.toPx(), radius + 8.dp.toPx())
                    // Screen px per bitmap px inside the loupe.
                    val zoom = 2.5f * r.width / bmp.width
                    val srcHalf = radius / zoom
                    val sx = pts[active].x * bmp.width
                    val sy = pts[active].y * bmp.height
                    // Only the part of the bitmap that exists (near an edge the rest stays black).
                    val sl = (sx - srcHalf).toInt().coerceAtLeast(0)
                    val st = (sy - srcHalf).toInt().coerceAtLeast(0)
                    val sr = (sx + srcHalf).toInt().coerceAtMost(bmp.width)
                    val sb = (sy + srcHalf).toInt().coerceAtMost(bmp.height)
                    val circle = Path().apply { addOval(Rect(centre, radius)) }
                    drawCircle(Color.Black, radius, centre)
                    clipPath(circle) {
                        if (sr > sl && sb > st) {
                            drawImage(
                                bmp,
                                srcOffset = IntOffset(sl, st),
                                srcSize = IntSize(sr - sl, sb - st),
                                dstOffset = IntOffset((centre.x + (sl - sx) * zoom).toInt(), (centre.y + (st - sy) * zoom).toInt()),
                                dstSize = IntSize(((sr - sl) * zoom).toInt().coerceAtLeast(1), ((sb - st) * zoom).toInt().coerceAtLeast(1)),
                            )
                        }
                        drawLine(CameraYellow, centre - Offset(12.dp.toPx(), 0f), centre + Offset(12.dp.toPx(), 0f), 1.5f.dp.toPx())
                        drawLine(CameraYellow, centre - Offset(0f, 12.dp.toPx()), centre + Offset(0f, 12.dp.toPx()), 1.5f.dp.toPx())
                    }
                    drawCircle(Color.White, radius, centre, style = Stroke(2.dp.toPx()))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = insets.calculateBottomPadding() + 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isNew) {
                GlassButton(stringResource(R.string.scan_retake), onClick = { session.delete(page); close() })
            } else {
                GlassButton(stringResource(R.string.cancel), onClick = { close() })
            }
            Spacer(Modifier.weight(1f))
            val detected = page.detected
            val whole = quad.distance(Quad.FULL) < 0.005f
            GlassButton(
                stringResource(if (whole && detected != null) R.string.scan_detect else R.string.scan_whole),
                onClick = { quad = if (whole && detected != null) detected else Quad.FULL },
            )
            Spacer(Modifier.weight(1f))
            GlassButton(
                stringResource(if (isNew) R.string.scan_keep else R.string.done),
                onClick = { keep() },
                prominent = true,
                accent = CameraYellow,
            )
        }
    }
}

/** Decodes a processed page for display, at most [maxSide] px. */
private suspend fun decodePage(path: String, maxSide: Int): Bitmap? = withContext(Dispatchers.IO) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** The scanned pages: swipe through them, crop again, rotate, change the filter or delete. */
@Composable
private fun ScanReviewScreen(session: ScanSession) {
    val pages = session.pages
    val pager = rememberPagerState { pages.size }
    var confirmDelete by remember { mutableStateOf(false) }
    BackHandler(enabled = session.adjusting == null && !session.showSave) { session.reviewing = false }
    val insets = WindowInsets.systemBars.asPaddingValues()
    val current = pages.getOrNull(pager.currentPage.coerceAtMost(pages.size - 1))
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { awaitEachGesture { awaitFirstDown() } }) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().padding(top = insets.calculateTopPadding() + 64.dp, bottom = insets.calculateBottomPadding() + 150.dp),
            beyondViewportPageCount = 1,
            pageSpacing = 16.dp,
            key = { i -> pages.getOrNull(i)?.id ?: i },
        ) { i ->
            val page = pages.getOrNull(i) ?: return@HorizontalPager
            val file = page.result
            val bmp by produceState<ImageBitmap?>(null, file) {
                value = file?.let { decodePage(it.path, 2048)?.asImageBitmap() }
            }
            Box(Modifier.fillMaxSize().padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                val shown = bmp ?: page.thumb
                if (shown != null) {
                    Image(shown, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                }
                if (bmp == null) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(32.dp))
                }
            }
        }
        GlassTopBar(
            stringResource(R.string.scan_page_of, (pager.currentPage + 1).coerceAtMost(pages.size), pages.size),
            onBack = { session.reviewing = false },
            actions = {
                GlassButton(
                    stringResource(R.string.scan_save_count, pages.size),
                    onClick = { session.showSave = true },
                    prominent = true,
                    accent = CameraYellow,
                )
            },
        )
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding() + 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (current != null) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ScanFilter.entries.forEach { f ->
                        val on = current.filter == f
                        GlassChip(
                            f.label(),
                            tint = if (on) CameraYellow else Color.Unspecified,
                            textColor = if (on) Color.Black else Color.White,
                        ) { if (!on) session.setFilter(current, f) }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            GlassToolbar {
                ToolbarIcon(Icons.Rounded.Crop, stringResource(R.string.scan_crop), enabled = current?.ready == true) {
                    current?.let { session.adjustingNew = false; session.adjusting = it }
                }
                Spacer(Modifier.width(12.dp))
                ToolbarIcon(Icons.Rounded.RotateRight, stringResource(R.string.rotate), enabled = current?.ready == true) {
                    current?.let { session.rotate(it) }
                }
                Spacer(Modifier.width(12.dp))
                ToolbarIcon(Icons.Rounded.Delete, stringResource(R.string.delete), tint = IosRed, enabled = current != null) {
                    confirmDelete = true
                }
            }
        }
        GlassAlert(
            visible = confirmDelete,
            title = stringResource(R.string.delete),
            actions = listOf(
                GlassAction(stringResource(R.string.cancel), GlassActionRole.CANCEL) { confirmDelete = false },
                GlassAction(stringResource(R.string.delete), GlassActionRole.DESTRUCTIVE) {
                    confirmDelete = false
                    current?.let { session.delete(it) }
                },
            ),
            onDismiss = { confirmDelete = false },
        )
    }
}

/** Save as a searchable PDF, save the pages to Photos, share the PDF, or discard everything. */
@Composable
private fun ScanSaveSheet(session: ScanSession) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmDiscard by remember { mutableStateOf(false) }
    val count = session.pages.size
    val pdf = rememberGlassActionState()
    // Each time the sheet opens, the button starts idle (the last scan's success is not kept).
    LaunchedEffect(session.showSave) {
        if (session.showSave && pdf.phase == GlassActionPhase.Success) pdf.reset()
    }
    LaunchedEffect(session.pressPdf) {
        if (session.pressPdf > 0) pdf.press()
    }
    GlassSheet(
        visible = session.showSave && count > 0,
        onDismiss = { if (!session.busy && pdf.phase == GlassActionPhase.Idle) session.showSave = false },
        title = stringResource(R.string.scan_save_count, count),
    ) {
        // The main action: the PDF, through the glass action button (Saving, then Saved ✓).
        Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp), contentAlignment = Alignment.Center) {
            GlassActionButton(
                label = stringResource(R.string.scan_save_pdf),
                pendingLabel = stringResource(R.string.scan_pdf_pending),
                successLabel = stringResource(R.string.scan_pdf_done),
                errorLabel = stringResource(R.string.save_retry),
                onAction = { session.savePdf() ?: throw IOException("PDF not saved") },
                onSuccess = {
                    scope.launch {
                        if (session.pressPdf > 0) delay(4000)
                        session.clear()
                    }
                },
                state = pdf,
                tint = CameraYellow,
                size = GlassActionSize.Lg,
            )
        }
        if (session.busy && pdf.phase == GlassActionPhase.Idle) {
            Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.scan_saving), color = LabelSecondary, fontSize = 15.sp)
            }
        }
        GlassSection {
            row {
                GlassValueRow(stringResource(R.string.scan_save_photos), icon = Icons.Rounded.Image, iconColor = IosOrange, chevron = false, onClick = {
                    if (session.busy) return@GlassValueRow
                    scope.launch {
                        if (session.saveImages() > 0) session.clear()
                    }
                })
            }
            row {
                GlassValueRow(stringResource(R.string.scan_share_pdf), icon = Icons.Rounded.Share, iconColor = IosBlue, chevron = false, onClick = {
                    if (session.busy) return@GlassValueRow
                    scope.launch {
                        val uri = session.savePdf() ?: return@launch
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("application/pdf")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { context.startActivity(Intent.createChooser(send, null)) }
                        session.clear()
                    }
                })
            }
        }
        GlassSection {
            row {
                GlassValueRow(stringResource(R.string.scan_discard), icon = Icons.Rounded.DeleteSweep, iconColor = IosRed, titleColor = IosRed, chevron = false, onClick = {
                    if (!session.busy) confirmDiscard = true
                })
            }
        }
    }
    GlassAlert(
        visible = confirmDiscard,
        title = stringResource(R.string.scan_discard_title),
        message = stringResource(R.string.scan_discard_body),
        actions = listOf(
            GlassAction(stringResource(R.string.cancel), GlassActionRole.CANCEL) { confirmDiscard = false },
            GlassAction(stringResource(R.string.scan_discard), GlassActionRole.DESTRUCTIVE) {
                confirmDiscard = false
                session.clear()
            },
        ),
        onDismiss = { confirmDiscard = false },
    )
}
