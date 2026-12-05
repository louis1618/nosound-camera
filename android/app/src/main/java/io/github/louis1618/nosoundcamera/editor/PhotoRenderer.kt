package io.github.louis1618.nosoundcamera.editor

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Geometry, local effects, overlays and export for the photo editor (Android graphics). */
object PhotoRenderer {

    /** Decodes [uri] upright (EXIF applied) as a mutable ARGB_8888 bitmap of at most [maxPixels]. */
    fun decode(context: Context, uri: Uri, maxPixels: Long): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            val px = info.size.width.toLong() * info.size.height
            if (px > maxPixels) {
                val s = sqrt(maxPixels.toDouble() / px)
                decoder.setTargetSize((info.size.width * s).roundToInt().coerceAtLeast(1), (info.size.height * s).roundToInt().coerceAtLeast(1))
            }
        }
        return if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, true).also { bmp.recycle() }
    }

    /** Size of the rotated canvas the crop rectangle refers to. */
    fun canvasSize(srcW: Int, srcH: Int, g: Geometry): Pair<Int, Int> =
        if (g.quarterTurns % 2 != 0) srcH to srcW else srcW to srcH

    /** Scale that keeps a straightened image covering its frame (no empty corners). */
    fun straightenScale(w: Int, h: Int, degrees: Float): Float {
        val t = Math.toRadians(abs(degrees).toDouble())
        val c = cos(t)
        val s = sin(t)
        return max((w * c + h * s) / w, (w * s + h * c) / h).toFloat()
    }

    /** Source → rotated canvas (quarter turns, flips in display orientation, straighten). */
    fun canvasMatrix(srcW: Int, srcH: Int, g: Geometry): Matrix {
        val (cw, ch) = canvasSize(srcW, srcH, g)
        return Matrix().apply {
            postTranslate(-srcW / 2f, -srcH / 2f)
            postRotate(g.quarterTurns * 90f)
            postScale(if (g.flipH) -1f else 1f, if (g.flipV) -1f else 1f)
            if (g.straighten != 0f) {
                val s = straightenScale(cw, ch, g.straighten)
                postRotate(g.straighten)
                postScale(s, s)
            }
            postTranslate(cw / 2f, ch / 2f)
        }
    }

    /** Applies rotation, flips, straightening and (if [crop]) the crop. */
    fun applyGeometry(src: Bitmap, g: Geometry, crop: Boolean = true): Bitmap {
        val identity = g.quarterTurns % 4 == 0 && !g.flipH && !g.flipV && g.straighten == 0f && (!crop || !g.isCropped)
        if (identity) return src.copy(Bitmap.Config.ARGB_8888, true)
        val (cw, ch) = canvasSize(src.width, src.height, g)
        val m = canvasMatrix(src.width, src.height, g)
        val outW: Int
        val outH: Int
        if (crop) {
            outW = (cw * g.cropWidth).roundToInt().coerceAtLeast(1)
            outH = (ch * g.cropHeight).roundToInt().coerceAtLeast(1)
            m.postTranslate(-g.cropLeft * cw, -g.cropTop * ch)
        } else {
            outW = cw
            outH = ch
        }
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /**
     * The whole pipeline: geometry → colour/detail → mosaic & blur brushes → (optionally) pen
     * strokes and text. The preview passes [overlays] = false and draws them live instead.
     */
    suspend fun render(src: Bitmap, edit: PhotoEdit, overlays: Boolean, crop: Boolean = true): Bitmap {
        val bmp = applyGeometry(src, edit.geometry, crop)
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        ColorPipeline.process(px, w, h, edit)
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        if (crop) applyLocal(bmp, edit.strokes)
        if (overlays && crop) drawOverlays(Canvas(bmp), w.toFloat(), h.toFloat(), edit)
        return bmp
    }

    /** Mosaic and blur brushes: the effect is computed for the frame and painted through the strokes. */
    fun applyLocal(bmp: Bitmap, strokes: List<Stroke>) {
        val w = bmp.width
        val h = bmp.height
        for (kind in listOf(StrokeKind.MOSAIC, StrokeKind.BLUR)) {
            val list = strokes.filter { it.kind == kind }
            if (list.isEmpty()) continue
            val effect = if (kind == StrokeKind.MOSAIC) {
                val block = max(4, w / 48)
                val small = Bitmap.createScaledBitmap(bmp, max(1, w / block), max(1, h / block), true)
                Bitmap.createScaledBitmap(small, w, h, false).also { small.recycle() }
            } else {
                val small = Bitmap.createScaledBitmap(bmp, max(1, w / 24), max(1, h / 24), true)
                val mid = Bitmap.createScaledBitmap(small, max(1, w / 6), max(1, h / 6), true)
                small.recycle()
                Bitmap.createScaledBitmap(mid, w, h, true).also { mid.recycle() }
            }
            val masked = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val mc = Canvas(masked)
            val maskPaint = strokePaint(w.toFloat()).apply { color = 0xFF000000.toInt() }
            for (s in list) {
                maskPaint.strokeWidth = s.width * w
                mc.drawPath(path(s, w.toFloat(), h.toFloat()), maskPaint)
                if (s.points.size == 1) mc.drawCircle(s.points[0].first * w, s.points[0].second * h, s.width * w / 2, Paint().apply { color = 0xFF000000.toInt() })
            }
            mc.drawBitmap(effect, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
            Canvas(bmp).drawBitmap(masked, 0f, 0f, null)
            effect.recycle()
            masked.recycle()
        }
    }

    private fun strokePaint(w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = w * 0.01f
    }

    fun path(s: Stroke, w: Float, h: Float): Path = Path().apply {
        val pts = s.points
        if (pts.isEmpty()) return@apply
        moveTo(pts[0].first * w, pts[0].second * h)
        if (pts.size == 1) {
            lineTo(pts[0].first * w + 0.1f, pts[0].second * h)
            return@apply
        }
        for (i in 1 until pts.size) {
            val (x0, y0) = pts[i - 1]
            val (x1, y1) = pts[i]
            quadTo(x0 * w, y0 * h, (x0 + x1) / 2 * w, (y0 + y1) / 2 * h)
        }
        lineTo(pts.last().first * w, pts.last().second * h)
    }

    /** Pen/marker/highlighter strokes and text boxes, drawn the same in the preview and export. */
    fun drawOverlays(canvas: Canvas, w: Float, h: Float, edit: PhotoEdit, hideTextId: Long? = null) {
        val paint = strokePaint(w)
        for (s in edit.strokes) {
            when (s.kind) {
                StrokeKind.MOSAIC, StrokeKind.BLUR -> continue
                StrokeKind.PEN -> { paint.color = s.color; paint.alpha = 255; paint.strokeCap = Paint.Cap.ROUND }
                StrokeKind.MARKER -> { paint.color = s.color; paint.alpha = 235; paint.strokeCap = Paint.Cap.ROUND }
                StrokeKind.HIGHLIGHTER -> { paint.color = s.color; paint.alpha = 95; paint.strokeCap = Paint.Cap.SQUARE }
            }
            paint.strokeWidth = s.width * w
            canvas.drawPath(path(s, w, h), paint)
        }
        for (t in edit.texts) {
            if (t.id == hideTextId || t.text.isBlank()) continue
            drawText(canvas, w, h, t)
        }
    }

    private fun textPaint(t: TextLayer, w: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = t.size * w
        color = t.color
        typeface = Typeface.create(Typeface.DEFAULT, if (t.bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun layout(text: String, paint: TextPaint, w: Float): StaticLayout {
        val widest = text.lines().maxOfOrNull { paint.measureText(it) } ?: 0f
        val width = ceil(widest.coerceAtMost(w * 0.92f)).toInt().coerceAtLeast(1)
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()
    }

    /** The text box (unrotated, in output pixels, padding included) for hit-testing and handles. */
    fun textBounds(t: TextLayer, w: Float, h: Float): RectF {
        val paint = textPaint(t, w)
        val l = layout(t.text.ifEmpty { " " }, paint, w)
        val pad = paint.textSize * 0.35f
        val cx = t.x * w
        val cy = t.y * h
        return RectF(cx - l.width / 2f - pad, cy - l.height / 2f - pad, cx + l.width / 2f + pad, cy + l.height / 2f + pad)
    }

    fun drawText(canvas: Canvas, w: Float, h: Float, t: TextLayer) {
        val paint = textPaint(t, w)
        val l = layout(t.text, paint, w)
        canvas.save()
        canvas.translate(t.x * w, t.y * h)
        canvas.rotate(t.rotation)
        canvas.translate(-l.width / 2f, -l.height / 2f)
        val luminance = (0.299f * ((t.color shr 16) and 0xFF) + 0.587f * ((t.color shr 8) and 0xFF) + 0.114f * (t.color and 0xFF)) / 255f
        val contrast = if (luminance > 0.6f) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        when (t.style) {
            TextStyle.BACKGROUND -> {
                val pad = paint.textSize * 0.3f
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.color }
                canvas.drawRoundRect(RectF(-pad, -pad * 0.6f, l.width + pad, l.height + pad * 0.6f), paint.textSize * 0.35f, paint.textSize * 0.35f, bg)
                paint.color = contrast
                l.draw(canvas)
            }
            TextStyle.OUTLINE -> {
                val fill = paint.color
                paint.style = Paint.Style.STROKE
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeWidth = paint.textSize * 0.14f
                paint.color = contrast
                l.draw(canvas)
                paint.style = Paint.Style.FILL
                paint.color = fill
                l.draw(canvas)
            }
            TextStyle.SHADOW -> {
                paint.setShadowLayer(paint.textSize * 0.12f, 0f, paint.textSize * 0.04f, 0x99000000.toInt())
                l.draw(canvas)
            }
            TextStyle.PLAIN -> l.draw(canvas)
        }
        canvas.restore()
    }

    // MARK: export

    /**
     * Renders [edit] at full resolution and saves it next to the original as a new photo (the
     * original stays untouched, like iOS "Revert" keeps it). Falls back to smaller sizes on OOM.
     */
    suspend fun export(context: Context, uri: Uri, name: String, relativePath: String, dateTaken: Long, edit: PhotoEdit): Uri {
        val bitmap = renderFull(context, uri, edit)
        val bytes = ByteArrayOutputStream().use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) throw IOException("JPEG encoding failed")
            out.toByteArray()
        }
        bitmap.recycle()
        val jpeg = copyExif(context, uri, bytes)
        val base = name.substringBeforeLast('.')
        val newName = if (base.startsWith("IMG_")) "IMG_E" + base.removePrefix("IMG_") else base + "_edited"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$newName.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath.ifEmpty { "DCIM/Camera/" })
            put(MediaStore.MediaColumns.DATE_TAKEN, dateTaken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val out = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("MediaStore insert failed")
        try {
            (resolver.openOutputStream(out) ?: throw IOException("Cannot open $out")).use { it.write(jpeg) }
            resolver.update(out, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(out, null, null) }
            throw e
        }
        return out
    }

    /** Full-resolution render, halving the size until it fits in memory. */
    suspend fun renderFull(context: Context, uri: Uri, edit: PhotoEdit): Bitmap {
        var limit = 48_000_000L
        while (true) {
            try {
                val src = decode(context, uri, limit)
                val out = render(src, edit, overlays = true)
                if (out !== src) src.recycle()
                return out
            } catch (e: OutOfMemoryError) {
                if (limit <= 6_000_000L) throw IOException("Not enough memory", e)
                limit /= 2
            }
        }
    }

    private val exifTags = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    )

    /** Keeps the original's capture details (camera, date, location) on the edited copy. */
    private fun copyExif(context: Context, uri: Uri, jpeg: ByteArray): ByteArray {
        val tmp = File.createTempFile("edit", ".jpg", context.cacheDir)
        return try {
            tmp.writeBytes(jpeg)
            val original = context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
            val exif = ExifInterface(tmp)
            if (original != null) {
                for (tag in exifTags) original.getAttribute(tag)?.let { exif.setAttribute(tag, it) }
            }
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Silent Camera")
            exif.saveAttributes()
            tmp.readBytes()
        } catch (_: Exception) {
            jpeg
        } finally {
            tmp.delete()
        }
    }
}
