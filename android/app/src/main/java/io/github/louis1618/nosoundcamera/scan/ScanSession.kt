package io.github.louis1618.nosoundcamera.scan

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

/** One scanned page: the original capture (on disk), its corners, filter and rotation. */
class ScanPage(
    val id: Long,
    val source: File,
    val sourceW: Int,
    val sourceH: Int,
    quad: Quad,
    filter: ScanFilter,
    /** The lens focal length in pixels of the source image (0 = unknown), for the true page shape. */
    val focalPx: Float = 0f,
) {
    var quad by mutableStateOf(quad)
    /** The page found on the full photo (null: none, or not looked for yet). */
    var detected by mutableStateOf<Quad?>(null)
    /** The original is on disk and the corners are final: it can be cropped and processed. */
    var ready by mutableStateOf(false)
    var filter by mutableStateOf(filter)
    /** Clockwise quarter turns applied after flattening. */
    var turns by mutableIntStateOf(0)
    /** The processed page (JPEG on disk) and its pixel size; null while processing. */
    var result by mutableStateOf<File?>(null)
    var resultW = 0
    var resultH = 0
    var thumb by mutableStateOf<ImageBitmap?>(null)
    internal var prep: Job? = null
    internal var job: Job? = null
}

/**
 * The document scanner's state: live detection from camera frames (with smoothing and
 * auto-capture once the page holds still), the pages scanned so far, and export to a
 * searchable PDF or to Photos.
 */
class ScanSession(private val app: Application, private val scope: CoroutineScope) {
    val pages = mutableStateListOf<ScanPage>()
    var filter by mutableStateOf(ScanFilter.COLOR)
    var autoCapture by mutableStateOf(true)
    var liveQuad by mutableStateOf<Quad?>(null); private set
    var stable by mutableStateOf(false); private set
    /** The page whose corners are being adjusted (a new capture in Manual, or from review). */
    var adjusting by mutableStateOf<ScanPage?>(null)
    var adjustingNew by mutableStateOf(false)
    var reviewing by mutableStateOf(false)
    var busy by mutableStateOf(false); private set
    var capturing by mutableStateOf(false)
    /** The save options sheet is open. */
    var showSave by mutableStateOf(false)
    /** Test hook: each increment presses the sheet's Save as PDF button, which then keeps its success up a while. */
    var pressPdf by mutableIntStateOf(0)

    /** Set by the camera: takes a picture for auto-capture. */
    var onAutoCapture: (() -> Unit)? = null
    /** Shows a message to the user. */
    var onMessage: ((String) -> Unit)? = null

    // Pages from an earlier run are not restored: start clean.
    private val renderLock = Mutex()

    private val dir = File(app.cacheDir, "scan").apply {
        deleteRecursively()
        mkdirs()
    }

    // MARK: live detection (analysis thread)

    private val history = ArrayDeque<Quad>()
    private var smoothed: Quad? = null
    private var misses = 0
    private var lastAuto = 0L
    /** After an auto-capture the next one waits until the page moves away or changes. */
    private var armed = true
    private var capturedQuad: Quad? = null

    fun onFrame(gray: Gray) {
        val r = runCatching { DocumentDetector.detect(gray) }.getOrNull()
        if (r != null) {
            misses = 0
            val prev = smoothed
            val q = if (prev != null && prev.distance(r.quad) < 0.08f) prev.lerp(r.quad, 0.5f) else r.quad
            smoothed = q
            history.addLast(q)
            while (history.size > 6) history.removeFirst()
        } else if (++misses > 3) {
            smoothed = null
            history.clear()
            armed = true
        }
        val q = smoothed
        val captured = capturedQuad
        if (!armed && q != null && captured != null && q.distance(captured) > 0.12f) armed = true
        val isStable = history.size >= 5 && stableEnough(history.toList().takeLast(5), 0.014f)
        val now = SystemClock.elapsedRealtime()
        val fire = isStable && armed && autoCapture && adjusting == null && !reviewing && !capturing && now - lastAuto > 1800
        if (fire) {
            lastAuto = now
            armed = false
            capturedQuad = q
            history.clear()
        }
        scope.launch(Dispatchers.Main) {
            liveQuad = q
            stable = isStable
            if (fire) onAutoCapture?.invoke()
        }
    }

    fun resetLive() {
        smoothed = null
        history.clear()
        liveQuad = null
        stable = false
        armed = true
    }

    // MARK: pages

    /**
     * Adds a captured (upright) photo: finds the page precisely, then processes it.
     * [focalPerLongSide] is the focal length divided by the sensor's long side (0 = unknown).
     */
    fun addCapture(photo: Bitmap, manual: Boolean, focalPerLongSide: Float = 0f) {
        val live = liveQuad
        // The page joins the stack at once (with a thumbnail of the photo); detection, the
        // corner editor and the clean-up follow in the background.
        val id = System.nanoTime()
        val cap = minOf(1f, 4000f / max(photo.width, photo.height))
        val sw = (photo.width * cap).roundToInt()
        val sh = (photo.height * cap).roundToInt()
        val inset = Quad(P(0.04f, 0.04f), P(0.96f, 0.04f), P(0.96f, 0.96f), P(0.04f, 0.96f))
        val page = ScanPage(id, File(dir, "src_$id.jpg"), sw, sh, live ?: inset, filter, focalPerLongSide * max(sw, sh))
        pages += page
        page.prep = scope.launch {
            val quick = withContext(Dispatchers.Default) {
                val k = 320f / max(photo.width, photo.height)
                Bitmap.createScaledBitmap(photo, max(1, (photo.width * k).roundToInt()), max(1, (photo.height * k).roundToInt()), true)
            }
            if (page.thumb == null) page.thumb = quick.asImageBitmap()
            val detected = withContext(Dispatchers.Default) {
                // Keep only a detection-sized copy so queued captures do not hold full photos.
                val small: Bitmap
                try {
                    val src = if (cap < 1f) Bitmap.createScaledBitmap(photo, sw, sh, true) else photo
                    page.source.outputStream().use { src.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    val k = 1600f / max(sw, sh)
                    small = if (k < 1f) Bitmap.createScaledBitmap(src, max(1, (sw * k).roundToInt()), max(1, (sh * k).roundToInt()), true) else src.copy(Bitmap.Config.ARGB_8888, false)
                    if (src !== photo) src.recycle()
                } finally {
                    photo.recycle()
                }
                try { detectStill(small) } finally { small.recycle() }
            } ?: live
            page.detected = detected
            if (detected != null) page.quad = detected
            page.ready = true
            process(page)
            if (manual && page in pages) {
                adjustingNew = true
                adjusting = page
            }
        }
    }

    /** Detection on the full photo: coarse at 640 px, then edges refined at 1600 px. */
    private fun detectStill(bmp: Bitmap): Quad? {
        fun gray(maxSide: Int): Gray {
            val s = maxSide.toFloat() / max(bmp.width, bmp.height)
            val small = if (s < 1f) Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * s).roundToInt()), max(1, (bmp.height * s).roundToInt()), true) else bmp
            val px = IntArray(small.width * small.height)
            small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
            val g = Gray.fromArgb(px, small.width, small.height)
            if (small !== bmp) small.recycle()
            return g
        }
        val coarse = DocumentDetector.detect(gray(640)) ?: return null
        return runCatching { DocumentDetector.refine(gray(1600), coarse.quad) }.getOrDefault(coarse.quad)
    }

    /** Flattens and cleans [page] in the background; the newest request wins. */
    fun process(page: ScanPage) {
        // Before the original is saved there is nothing to process; preparation calls this
        // again with whatever filter, corners and rotation the page has by then.
        if (!page.ready) return
        page.job?.cancel()
        val quad = page.quad
        val filter = page.filter
        val turns = page.turns
        page.job = scope.launch {
            // One page at a time: a 12 MP page needs a few hundred MB while it is processed.
            val out = withContext(Dispatchers.Default) {
                renderLock.withLock {
                    runCatching { render(page, quad, filter, turns) }.onFailure { Log.w(TAG, "process failed", it) }.getOrNull()
                }
            } ?: return@launch
            val (file, size, thumb) = out
            page.resultW = size.first
            page.resultH = size.second
            page.thumb = thumb.asImageBitmap()
            val old = page.result
            page.result = file
            old?.delete()
        }
    }

    private suspend fun render(page: ScanPage, quad: Quad, filter: ScanFilter, turns: Int): Triple<File, Pair<Int, Int>, Bitmap> {
        val src = BitmapFactory.decodeFile(page.source.path) ?: throw IOException("missing source")
        val sw = src.width
        val sh = src.height
        val px = IntArray(sw * sh)
        src.getPixels(px, 0, sw, 0, 0, sw, sh)
        src.recycle()
        val (ow, oh) = DocumentGeometry.outputSize(quad, sw, sh, MAX_LONG, page.focalPx * max(sw, sh) / max(page.sourceW, page.sourceH))
        val warped = DocumentGeometry.warp(px, sw, sh, quad, ow, oh)
        val clean = DocumentEnhancer.apply(warped, ow, oh, filter)
        var bmp = Bitmap.createBitmap(clean, ow, oh, Bitmap.Config.ARGB_8888)
        if (turns % 4 != 0) {
            val m = Matrix().apply { postRotate(90f * (turns % 4)) }
            val r = Bitmap.createBitmap(bmp, 0, 0, ow, oh, m, true)
            bmp.recycle()
            bmp = r
        }
        val file = File(dir, "page_${page.id}_${System.nanoTime()}.jpg")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, if (filter == ScanFilter.BLACK_WHITE) 90 else 88, it) }
        val ts = 320f / max(bmp.width, bmp.height)
        val thumb = Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * ts).roundToInt()), max(1, (bmp.height * ts).roundToInt()), true)
        val size = bmp.width to bmp.height
        bmp.recycle()
        return Triple(file, size, thumb)
    }

    fun setFilter(page: ScanPage, f: ScanFilter) {
        page.filter = f
        process(page)
    }

    fun rotate(page: ScanPage) {
        page.turns = (page.turns + 1) % 4
        process(page)
    }

    fun updateQuad(page: ScanPage, q: Quad) {
        page.quad = q
        process(page)
    }

    fun delete(page: ScanPage) {
        page.prep?.cancel()
        page.job?.cancel()
        pages.remove(page)
        page.source.delete()
        page.result?.delete()
        if (adjusting == page) adjusting = null
        if (pages.isEmpty()) reviewing = false
    }

    fun clear() {
        pages.toList().forEach { delete(it) }
        reviewing = false
        adjusting = null
        showSave = false
    }

    /** A preview-sized copy of the original photo, for the corner editor. */
    suspend fun preview(page: ScanPage, maxSide: Int = 1600): Bitmap? = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(page.source.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        BitmapFactory.decodeFile(page.source.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /**
     * Test hook (screenshots on an emulator, whose camera sees no paper): a 12 MP "photo" of an
     * A4 page lying at an angle on a dark table, with a shadow across it and Korean/Latin text.
     */
    fun addDemoPage(manual: Boolean, variant: Int = 0) {
        scope.launch {
            val photo = withContext(Dispatchers.Default) {
                val w = 3000
                val h = 4000
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF6B4A32.toInt(), 0xFF2E2016.toInt(), Shader.TileMode.CLAMP) })
                val pw = 2100
                val ph = 2970
                val page = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
                val pc = Canvas(page)
                pc.drawColor(0xFFF3EFE6.toInt())
                val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111111.toInt(); textSize = 104f; typeface = Typeface.DEFAULT_BOLD }
                val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF222222.toInt(); textSize = 62f }
                val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A4FBF.toInt(); textSize = 62f }
                pc.drawText(if (variant == 0) "회의록 Meeting Notes" else "견적서 Invoice No. 2026-117", 170f, 330f, title)
                val lines = listOf(
                    "일시: 2026년 12월 5일 오후 3시",
                    "장소: 본사 3층 회의실",
                    "Attendees: Kim, Lee, Park, Choi",
                    "1. 무음 카메라 출시 일정 검토",
                    "2. Document scanner quality review",
                    "3. 다음 회의까지 테스트 결과 공유",
                    "Total: 1,250,000 KRW (VAT included)",
                    "The quick brown fox jumps over the lazy dog.",
                    "가나다라마바사 아자차카타파하 0123456789",
                )
                lines.forEachIndexed { i, t -> pc.drawText(t, 170f, 520f + i * 120f, if (i == 4) accent else body) }
                for (i in 0 until 6) pc.drawRect(170f, 1700f + i * 150f, if (i % 2 == 0) 1930f else 1500f, 1716f + i * 150f, Paint().apply { color = 0xFF9A9A9A.toInt() })
                // A soft shadow across part of the page, like a hand or phone above it.
                pc.drawRect(0f, 0f, pw.toFloat(), ph.toFloat(), Paint().apply {
                    shader = LinearGradient(0f, 0f, pw * 1.1f, ph * 0.4f, 0x00000000, 0x70000000, Shader.TileMode.CLAMP)
                })
                val dst = if (variant == 0) {
                    floatArrayOf(0.18f * w, 0.14f * h, 0.84f * w, 0.19f * h, 0.88f * w, 0.86f * h, 0.12f * w, 0.82f * h)
                } else {
                    floatArrayOf(0.10f * w, 0.20f * h, 0.80f * w, 0.12f * h, 0.92f * w, 0.78f * h, 0.20f * w, 0.88f * h)
                }
                val m = Matrix()
                m.setPolyToPoly(floatArrayOf(0f, 0f, pw.toFloat(), 0f, pw.toFloat(), ph.toFloat(), 0f, ph.toFloat()), 0, dst, 0, 4)
                c.drawBitmap(page, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                page.recycle()
                bmp
            }
            addCapture(photo, manual)
        }
    }

    // MARK: export

    private suspend fun awaitResults(): List<ScanPage> {
        for (p in pages.toList()) {
            p.prep?.join()
            p.job?.join()
            if (p.result == null && p.ready && p in pages) {
                process(p)
                p.job?.join()
            }
        }
        return pages.filter { it.result != null }
    }

    /** Text recognition (Korean + Latin, on-device). Best effort: none if unavailable. */
    private suspend fun recognise(file: File): List<OcrWord> = withContext(Dispatchers.Default) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2200) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@withContext emptyList()
        val client = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        try {
            val text = withTimeoutOrNull(20_000) {
                suspendCancellableCoroutine<Text?> { cont ->
                    client.process(InputImage.fromBitmap(bmp, 0))
                        .addOnSuccessListener { cont.resume(it) }
                        .addOnFailureListener { e ->
                            Log.w(TAG, "OCR unavailable", e)
                            cont.resume(null)
                        }
                }
            } ?: return@withContext emptyList()
            val w = bmp.width.toFloat()
            val h = bmp.height.toFloat()
            text.textBlocks.flatMap { b -> b.lines }.flatMap { l -> l.elements }.mapNotNull { e ->
                val r = e.boundingBox ?: return@mapNotNull null
                OcrWord(e.text, r.left / w, r.top / h, r.right / w, r.bottom / h)
            }
        } catch (e: Exception) {
            Log.w(TAG, "OCR failed", e)
            emptyList()
        } finally {
            client.close()
            bmp.recycle()
        }
    }

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())

    /** Writes every page into one PDF in Documents/Silent Camera. Returns its uri. */
    suspend fun savePdf(): Uri? {
        if (busy) return null
        busy = true
        try {
            val list = awaitResults()
            if (list.isEmpty()) return null
            val words = list.map { recognise(it.result!!) }
            val uri = withContext(Dispatchers.IO) {
                val name = "Scan ${stamp()}.pdf"
                val resolver = app.contentResolver
                fun insert(collection: Uri, path: String): Uri? = runCatching {
                    resolver.insert(collection, ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    })
                }.getOrNull()
                val uri = insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), Environment.DIRECTORY_DOCUMENTS + "/Silent Camera")
                    ?: insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_DOWNLOADS + "/Silent Camera")
                    ?: throw IOException("MediaStore insert failed")
                try {
                    (resolver.openOutputStream(uri) ?: throw IOException("no stream")).use { os ->
                        val pdf = PdfWriter(os.buffered())
                        list.forEachIndexed { i, p ->
                            val (pw, ph) = PdfWriter.pageSize(p.resultW.toFloat() / p.resultH)
                            pdf.addPage(p.result!!.readBytes(), p.resultW, p.resultH, grey = false, pageW = pw, pageH = ph, words = words[i])
                        }
                        pdf.finish(name.removeSuffix(".pdf"))
                    }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                uri
            }
            onMessage?.invoke(app.getString(io.github.louis1618.nosoundcamera.R.string.scan_saved_pdf))
            return uri
        } catch (e: Exception) {
            Log.e(TAG, "PDF failed", e)
            onMessage?.invoke(app.getString(io.github.louis1618.nosoundcamera.R.string.scan_failed))
            return null
        } finally {
            busy = false
        }
    }

    /** Saves each page as a JPEG in Pictures/Scans. */
    suspend fun saveImages(): Int {
        if (busy) return 0
        busy = true
        try {
            val list = awaitResults()
            val stamp = stamp()
            val saved = withContext(Dispatchers.IO) {
                val resolver = app.contentResolver
                list.mapIndexedNotNull { i, p ->
                    runCatching {
                        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, "Scan $stamp ${i + 1}.jpg")
                            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Scans")
                            put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }) ?: throw IOException("insert failed")
                        (resolver.openOutputStream(uri) ?: throw IOException("no stream")).use { it.write(p.result!!.readBytes()) }
                        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                        uri
                    }.onFailure { Log.w(TAG, "page save failed", it) }.getOrNull()
                }
            }
            onMessage?.invoke(app.getString(io.github.louis1618.nosoundcamera.R.string.scan_saved_photos, saved.size))
            return saved.size
        } finally {
            busy = false
        }
    }

    companion object {
        private const val TAG = "Scanner"
        /** About 300 dpi for A4/Letter. */
        const val MAX_LONG = 3300

        /** Grey frame for detection from an upright ARGB bitmap. */
        fun grayOf(bmp: Bitmap): Gray {
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            return Gray.fromArgb(px, bmp.width, bmp.height)
        }
    }
}
