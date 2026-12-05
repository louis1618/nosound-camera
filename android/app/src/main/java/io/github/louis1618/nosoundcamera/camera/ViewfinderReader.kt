package io.github.louis1618.nosoundcamera.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** What a code holds, which decides the action offered (like the iPhone camera's yellow chip). */
enum class CodeKind { URL, WIFI, PHONE, EMAIL, SMS, GEO, CONTACT, PRODUCT, TEXT }

/** A code found in the viewfinder. [box] is normalised to the preview (0..1). */
data class DetectedCode(
    val raw: String,
    val kind: CodeKind,
    /** Short label: host for links, network name, number, address… */
    val label: String,
    val box: RectF,
    val wifiPassword: String? = null,
    val contactPhone: String? = null,
    val contactEmail: String? = null,
)

/** One recognised line of text, its box normalised to [LiveTextFrame.image]. */
data class TextLine(val text: String, val box: RectF)

/** A preview frame with the text found in it (Live Text). */
class LiveTextFrame(val image: Bitmap, val lines: List<TextLine>) {
    val allText: String get() = lines.joinToString("\n") { it.text }
}

/**
 * Reads codes (QR, Data Matrix, Aztec, PDF417 and retail barcodes) and text (Korean + Latin) in
 * preview frames, on device with ML Kit. Every call is best effort: on failure (e.g. the model
 * is still downloading) it returns nothing.
 */
class ViewfinderReader {
    private val barcodes: BarcodeScanner by lazy {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_AZTEC, Barcode.FORMAT_PDF417,
                    Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_CODE_128,
                )
                .build(),
        )
    }
    private val recognizer: TextRecognizer by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }

    private suspend fun <T> await(task: Task<T>): T? = withTimeoutOrNull(4000) {
        suspendCancellableCoroutine<T?> { cont ->
            task.addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { e ->
                    Log.w(TAG, "ML Kit unavailable: ${e.message}")
                    cont.resume(null)
                }
        }
    }

    suspend fun codes(bmp: Bitmap): List<DetectedCode> {
        val found = runCatching { await(barcodes.process(InputImage.fromBitmap(bmp, 0))) }.getOrNull() ?: return emptyList()
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        return found.mapNotNull { b ->
            val raw = b.rawValue ?: return@mapNotNull null
            val r = b.boundingBox ?: return@mapNotNull null
            val box = RectF(r.left / w, r.top / h, r.right / w, r.bottom / h)
            when (b.valueType) {
                Barcode.TYPE_URL -> {
                    val url = b.url?.url ?: raw
                    val host = runCatching { android.net.Uri.parse(if ("://" in url) url else "https://$url").host }.getOrNull()
                    DetectedCode(url, CodeKind.URL, host?.removePrefix("www.") ?: url, box)
                }
                Barcode.TYPE_WIFI -> DetectedCode(raw, CodeKind.WIFI, b.wifi?.ssid ?: raw, box, wifiPassword = b.wifi?.password)
                Barcode.TYPE_PHONE -> DetectedCode(b.phone?.number ?: raw, CodeKind.PHONE, b.phone?.number ?: raw, box)
                Barcode.TYPE_EMAIL -> DetectedCode(b.email?.address ?: raw, CodeKind.EMAIL, b.email?.address ?: raw, box)
                Barcode.TYPE_SMS -> DetectedCode(b.sms?.phoneNumber ?: raw, CodeKind.SMS, b.sms?.phoneNumber ?: raw, box)
                Barcode.TYPE_GEO -> {
                    val g = b.geoPoint
                    if (g != null) DetectedCode("geo:${g.lat},${g.lng}", CodeKind.GEO, "${"%.4f".format(g.lat)}, ${"%.4f".format(g.lng)}", box) else DetectedCode(raw, CodeKind.TEXT, raw, box)
                }
                Barcode.TYPE_CONTACT_INFO -> {
                    val c = b.contactInfo
                    DetectedCode(
                        raw, CodeKind.CONTACT, c?.name?.formattedName ?: c?.organization ?: raw, box,
                        contactPhone = c?.phones?.firstOrNull()?.number,
                        contactEmail = c?.emails?.firstOrNull()?.address,
                    )
                }
                Barcode.TYPE_PRODUCT, Barcode.TYPE_ISBN -> DetectedCode(raw, CodeKind.PRODUCT, raw, box)
                else -> DetectedCode(raw, CodeKind.TEXT, raw.lines().first().take(40), box)
            }
        }
    }

    suspend fun lines(bmp: Bitmap): List<TextLine> {
        val text = runCatching { await(recognizer.process(InputImage.fromBitmap(bmp, 0))) }.getOrNull() ?: return emptyList()
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        return text.textBlocks.flatMap { it.lines }.mapNotNull { l ->
            val r = l.boundingBox ?: return@mapNotNull null
            val t = l.text.trim()
            if (t.isEmpty()) null else TextLine(t, RectF(r.left / w, r.top / h, r.right / w, r.bottom / h))
        }
    }

    /**
     * Asks Google Play services to fetch the code and text models now. A sideloaded app (not
     * installed from the Play Store) otherwise gets them only after the first use fails.
     */
    fun prefetch(context: Context) {
        runCatching {
            val request = ModuleInstallRequest.newBuilder().addApi(barcodes).addApi(recognizer).build()
            ModuleInstall.getClient(context).installModules(request)
                .addOnSuccessListener { Log.i(TAG, "ML Kit models ready (already installed: ${it.areModulesAlreadyInstalled()})") }
                .addOnFailureListener { e -> Log.w(TAG, "ML Kit model download not started: ${e.message}") }
        }.onFailure { Log.w(TAG, "ML Kit model download not started", it) }
    }

    fun close() {
        runCatching { barcodes.close() }
        runCatching { recognizer.close() }
    }

    companion object {
        private const val TAG = "ViewfinderReader"

        /** Enough text to offer Live Text (not a stray letter on a poster). */
        fun meaningful(lines: List<TextLine>): Boolean {
            val chars = lines.sumOf { l -> l.text.count { it.isLetterOrDigit() } }
            return chars >= 12 && (lines.size >= 2 || chars >= 20)
        }
    }
}
