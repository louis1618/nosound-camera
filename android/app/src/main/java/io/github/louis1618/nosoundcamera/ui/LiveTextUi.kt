package io.github.louis1618.nosoundcamera.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louis1618.nosoundcamera.CameraViewModel
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.camera.CodeKind
import io.github.louis1618.nosoundcamera.camera.DetectedCode
import io.github.louis1618.nosoundcamera.camera.LiveTextFrame
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlinx.coroutines.delay

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("text", text))
}

private fun codeIcon(kind: CodeKind): ImageVector = when (kind) {
    CodeKind.URL -> Icons.Rounded.Language
    CodeKind.WIFI -> Icons.Rounded.Wifi
    CodeKind.PHONE -> Icons.Rounded.Call
    CodeKind.EMAIL -> Icons.Rounded.Email
    CodeKind.SMS -> Icons.Rounded.Sms
    CodeKind.GEO -> Icons.Rounded.Map
    CodeKind.CONTACT -> Icons.Rounded.PersonAdd
    CodeKind.PRODUCT -> Icons.Rounded.Search
    CodeKind.TEXT -> Icons.Rounded.ContentCopy
}

@Composable
private fun codeTitle(c: DetectedCode): String = when (c.kind) {
    CodeKind.URL -> stringResource(R.string.code_open_url, c.label)
    CodeKind.WIFI -> stringResource(R.string.code_join_wifi, c.label)
    CodeKind.PHONE -> stringResource(R.string.code_call, c.label)
    CodeKind.EMAIL -> stringResource(R.string.code_email, c.label)
    CodeKind.SMS -> stringResource(R.string.code_sms, c.label)
    CodeKind.GEO -> stringResource(R.string.code_map)
    CodeKind.CONTACT -> stringResource(R.string.code_contact, c.label)
    CodeKind.PRODUCT -> stringResource(R.string.code_search, c.label)
    CodeKind.TEXT -> stringResource(R.string.code_copy, c.label)
}

/** Opens what the code points to. Returns a message to show, if any. */
private fun openCode(context: Context, c: DetectedCode): String? {
    fun start(intent: Intent): Boolean = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
    return when (c.kind) {
        CodeKind.URL -> {
            val url = if ("://" in c.raw) c.raw else "https://${c.raw}"
            if (start(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) null else { copy(context, c.raw); context.getString(R.string.copied) }
        }
        CodeKind.WIFI -> {
            c.wifiPassword?.takeIf { it.isNotEmpty() }?.let { copy(context, it) }
            start(Intent(Settings.Panel.ACTION_WIFI))
            if (c.wifiPassword.isNullOrEmpty()) null else context.getString(R.string.wifi_password_copied)
        }
        CodeKind.PHONE -> { start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${c.raw}"))); null }
        CodeKind.EMAIL -> { start(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${c.raw}"))); null }
        CodeKind.SMS -> { start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${c.raw}"))); null }
        CodeKind.GEO -> { start(Intent(Intent.ACTION_VIEW, Uri.parse(c.raw))); null }
        CodeKind.CONTACT -> {
            val i = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
                .putExtra(ContactsContract.Intents.Insert.NAME, c.label)
            c.contactPhone?.let { i.putExtra(ContactsContract.Intents.Insert.PHONE, it) }
            c.contactEmail?.let { i.putExtra(ContactsContract.Intents.Insert.EMAIL, it) }
            start(i)
            null
        }
        CodeKind.PRODUCT -> {
            if (start(Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", c.raw))) null
            else if (start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(c.raw))))) null
            else { copy(context, c.raw); context.getString(R.string.copied) }
        }
        CodeKind.TEXT -> { copy(context, c.raw); context.getString(R.string.copied) }
    }
}

/**
 * Codes and text found in the viewfinder: yellow corner brackets around the first code with
 * its action chip under it, and the Live Text button in the corner when text is readable.
 */
@Composable
fun ViewfinderReadings(vm: CameraViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val code = vm.codes.firstOrNull()
    var last by remember { mutableStateOf<DetectedCode?>(null) }
    LaunchedEffect(code) { if (code != null) last = code }
    val shown = code ?: last
    val alpha by animateFloatAsState(if (code != null) 1f else 0f, tween(200), label = "codeAlpha")
    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        if (shown != null && alpha > 0.01f) {
            Canvas(Modifier.fillMaxSize()) {
                val b = shown.box
                val pad = 10.dp.toPx()
                val l = b.left * wPx - pad
                val t = b.top * hPx - pad
                val r = b.right * wPx + pad
                val btm = b.bottom * hPx + pad
                val arm = (minOf(r - l, btm - t) * 0.28f).coerceIn(12.dp.toPx(), 34.dp.toPx())
                val c = CameraYellow.copy(alpha = alpha)
                val sw = 3.dp.toPx()
                fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                    drawLine(c, Offset(x, y), Offset(x + dx * arm, y), sw, StrokeCap.Round)
                    drawLine(c, Offset(x, y), Offset(x, y + dy * arm), sw, StrokeCap.Round)
                }
                corner(l, t, 1f, 1f); corner(r, t, -1f, 1f); corner(r, btm, -1f, -1f); corner(l, btm, 1f, -1f)
            }
            // The chip sits just under the code, kept inside the viewfinder.
            val chipY = with(density) { (shown.box.bottom * hPx).toDp() } + 18.dp
            val y = if (chipY < maxHeight - 64.dp) chipY else maxHeight - 64.dp
            Box(Modifier.fillMaxWidth().offset(y = y), contentAlignment = Alignment.TopCenter) {
                androidx.compose.animation.AnimatedVisibility(code != null, enter = fadeIn() + scaleIn(spring(dampingRatio = 0.7f), initialScale = 0.8f), exit = fadeOut()) {
                    Row(
                        Modifier
                            .widthIn(max = 300.dp)
                            .glass(capsule(), tint = CameraYellow)
                            .pointerInput(shown) {
                                detectTapGestures {
                                    Haptics.tap()
                                    openCode(context, shown)?.let { msg -> vm.showToast(msg) }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                            .upright(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Icon(Icons.Rounded.QrCode2, null, tint = Color.Black, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(codeTitle(shown), color = Color.Black, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.size(6.dp))
                        androidx.compose.material3.Icon(codeIcon(shown.kind), null, tint = Color.Black, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = vm.liveText != null && code == null,
            enter = fadeIn() + scaleIn(initialScale = 0.7f),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
        ) {
            GlassIconButton(Icons.Rounded.TextFields, stringResource(R.string.live_text), size = 44.dp) { vm.openLiveText() }
        }
    }
}

/**
 * Live Text: the frozen frame with every recognised line highlighted. Tap a line to copy it, or
 * copy everything.
 */
@Composable
fun LiveTextScreen(vm: CameraViewModel) {
    val frame = vm.liveTextOpen
    var last by remember { mutableStateOf<LiveTextFrame?>(null) }
    if (frame != null) last = frame
    AnimatedVisibility(frame != null, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
        val f = last ?: return@AnimatedVisibility
        LiveTextContent(f, onClose = { vm.liveTextOpen = null })
    }
}

@Composable
private fun LiveTextContent(frame: LiveTextFrame, onClose: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1400)
            copied = null
        }
    }
    BackHandler { onClose() }
    val insets = WindowInsets.systemBars.asPaddingValues()
    val image = remember(frame) { frame.image.asImageBitmap() }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { awaitEachGesture { awaitFirstDown() } }) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(top = insets.calculateTopPadding() + 60.dp, bottom = insets.calculateBottomPadding() + 90.dp, start = 12.dp, end = 12.dp),
        ) {
            val density = LocalDensity.current
            val boxW = with(density) { maxWidth.toPx() }
            val boxH = with(density) { maxHeight.toPx() }
            val aspect = frame.image.width.toFloat() / frame.image.height
            val (dw, dh) = if (boxW / boxH > aspect) boxH * aspect to boxH else boxW to boxW / aspect
            val ox = (boxW - dw) / 2
            val oy = (boxH - dh) / 2
            Box(
                Modifier
                    .offset { IntOffset(ox.toInt(), oy.toInt()) }
                    .size(with(density) { dw.toDp() }, with(density) { dh.toDp() }),
            ) {
                Image(image, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                // Dim the photo so the text stands out, like Live Text on iPhone.
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(frame) {
                            detectTapGestures { p ->
                                val hit = frame.lines.firstOrNull { l ->
                                    p.x in (l.box.left * size.width - 8)..(l.box.right * size.width + 8) &&
                                        p.y in (l.box.top * size.height - 8)..(l.box.bottom * size.height + 8)
                                }
                                if (hit != null) {
                                    Haptics.tap()
                                    copy(context, hit.text)
                                    copied = hit.text
                                }
                            }
                        },
                ) {
                    for (l in frame.lines) {
                        val pad = 3.dp.toPx()
                        val tl = Offset(l.box.left * size.width - pad, l.box.top * size.height - pad)
                        val sz = Size(l.box.width() * size.width + 2 * pad, l.box.height() * size.height + 2 * pad)
                        val highlighted = copied == l.text
                        drawRoundRect(
                            if (highlighted) IosBlue.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.32f),
                            tl, sz, CornerRadius(5.dp.toPx()),
                        )
                        drawRoundRect(Color.White.copy(alpha = 0.7f), tl, sz, CornerRadius(5.dp.toPx()), style = Stroke(1.dp.toPx()))
                    }
                }
            }
        }
        GlassTopBar(stringResource(R.string.live_text), onBack = onClose)
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding() + 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                copied?.let { stringResource(R.string.copied) } ?: stringResource(R.string.live_text_hint),
                color = LabelSecondary,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))
            GlassButton(
                stringResource(R.string.copy_all),
                icon = Icons.Rounded.ContentCopy,
                onClick = {
                    copy(context, frame.allText)
                    copied = frame.allText
                },
            )
        }
    }
}
