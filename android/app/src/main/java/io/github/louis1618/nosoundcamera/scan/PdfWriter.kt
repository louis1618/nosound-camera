package io.github.louis1618.nosoundcamera.scan

import java.io.OutputStream
import java.util.Locale

/** A recognised word, its box normalised to the page (0..1, top-left origin). */
data class OcrWord(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * A small PDF writer for scans: each page is one JPEG (DCTDecode, so files stay small) and,
 * when OCR found text, an invisible text layer (render mode 3) placed over the words so the PDF
 * is searchable and text can be selected and copied — in any script, via a Type 0 font with
 * Identity encoding and a ToUnicode map (no glyphs are drawn, so none need embedding).
 */
class PdfWriter(private val out: OutputStream) {
    private var offset = 0L
    private val offsets = HashMap<Int, Long>()
    private var nextId = 3 // 1 = catalog, 2 = pages
    private val pages = ArrayList<Int>()
    private var fontId = 0

    init {
        write("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
    }

    private fun write(b: ByteArray) {
        out.write(b)
        offset += b.size
    }

    private fun write(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))

    private fun begin(id: Int) {
        offsets[id] = offset
        write("$id 0 obj\n")
    }

    private fun end() = write("endobj\n")

    private fun stream(id: Int, dict: String, data: ByteArray) {
        begin(id)
        write("<< $dict /Length ${data.size} >>\nstream\n")
        write(data)
        write("\nendstream\n")
        end()
    }

    private fun f(v: Float) = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')

    private fun ensureFont(): Int {
        if (fontId != 0) return fontId
        val type0 = nextId++
        val cid = nextId++
        val desc = nextId++
        val toUnicode = nextId++
        begin(type0)
        write("<< /Type /Font /Subtype /Type0 /BaseFont /GlyphLessFont /Encoding /Identity-H /DescendantFonts [$cid 0 R] /ToUnicode $toUnicode 0 R >>\n")
        end()
        begin(cid)
        write("<< /Type /Font /Subtype /CIDFontType2 /BaseFont /GlyphLessFont /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /FontDescriptor $desc 0 R /DW 500 /CIDToGIDMap /Identity >>\n")
        end()
        begin(desc)
        write("<< /Type /FontDescriptor /FontName /GlyphLessFont /Flags 5 /FontBBox [0 -200 500 800] /ItalicAngle 0 /Ascent 800 /Descent -200 /CapHeight 700 /StemV 80 >>\n")
        end()
        // CID = UTF-16 code unit; one bfrange per high byte (a range may not cross one).
        val cmap = buildString {
            append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
            append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
            append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
            for (chunk in 0 until 256 step 100) {
                val n = minOf(100, 256 - chunk)
                append("$n beginbfrange\n")
                for (hi in chunk until chunk + n) {
                    val h = String.format(Locale.US, "%02X", hi)
                    append("<${h}00> <${h}FF> <${h}00>\n")
                }
                append("endbfrange\n")
            }
            append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        }
        stream(toUnicode, "", cmap.toByteArray(Charsets.ISO_8859_1))
        fontId = type0
        return type0
    }

    /**
     * Adds a page of [pageW]×[pageH] points showing [jpeg] ([pxW]×[pxH] pixels, RGB or grey)
     * edge to edge, with [words] as invisible text.
     */
    fun addPage(jpeg: ByteArray, pxW: Int, pxH: Int, grey: Boolean, pageW: Float, pageH: Float, words: List<OcrWord> = emptyList()) {
        val image = nextId++
        stream(image, "/Type /XObject /Subtype /Image /Width $pxW /Height $pxH /ColorSpace ${if (grey) "/DeviceGray" else "/DeviceRGB"} /BitsPerComponent 8 /Filter /DCTDecode", jpeg)
        val font = if (words.isNotEmpty()) ensureFont() else 0
        val content = buildString {
            append("q ${f(pageW)} 0 0 ${f(pageH)} 0 0 cm /Im0 Do Q\n")
            if (words.isNotEmpty()) {
                append("BT 3 Tr\n")
                for (wd in words) {
                    val text = wd.text.trim()
                    if (text.isEmpty()) continue
                    val boxW = (wd.right - wd.left) * pageW
                    val boxH = (wd.bottom - wd.top) * pageH
                    if (boxW <= 0f || boxH <= 0f) continue
                    val size = boxH * 0.9f
                    val units = text.length
                    // Each glyph is 0.5 em wide (DW 500): scale horizontally to fill the word box.
                    val scale = (boxW / (units * 0.5f * size) * 100f).coerceIn(10f, 1000f)
                    val x = wd.left * pageW
                    val y = (1f - wd.bottom) * pageH + boxH * 0.15f
                    val hex = buildString { for (ch in text) append(String.format(Locale.US, "%04X", ch.code)) }
                    append("/F1 ${f(size)} Tf ${f(scale)} Tz 1 0 0 1 ${f(x)} ${f(y)} Tm <$hex> Tj\n")
                }
                append("ET\n")
            }
        }.toByteArray(Charsets.ISO_8859_1)
        val contentId = nextId++
        stream(contentId, "", content)
        val page = nextId++
        begin(page)
        val fonts = if (font != 0) " /Font << /F1 $font 0 R >>" else ""
        write("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${f(pageW)} ${f(pageH)}] /Resources << /XObject << /Im0 $image 0 R >>$fonts >> /Contents $contentId 0 R >>\n")
        end()
        pages += page
    }

    /** Writes the page tree, catalog and cross-reference table. Does not close the stream. */
    fun finish(title: String? = null) {
        begin(2)
        write("<< /Type /Pages /Kids [${pages.joinToString(" ") { "$it 0 R" }}] /Count ${pages.size} >>\n")
        end()
        begin(1)
        write("<< /Type /Catalog /Pages 2 0 R >>\n")
        end()
        var info = 0
        if (title != null) {
            info = nextId++
            begin(info)
            val hex = buildString { append("FEFF"); for (ch in title) append(String.format(Locale.US, "%04X", ch.code)) }
            write("<< /Title <$hex> /Producer (Silent Camera) >>\n")
            end()
        }
        val xref = offset
        val count = nextId
        val sb = StringBuilder("xref\n0 $count\n0000000000 65535 f \n")
        for (id in 1 until count) {
            val o = offsets[id]
            if (o == null) sb.append("0000000000 65535 f \n") else sb.append(String.format(Locale.US, "%010d 00000 n \n", o))
        }
        sb.append("trailer\n<< /Size $count /Root 1 0 R${if (info != 0) " /Info $info 0 R" else ""} >>\nstartxref\n$xref\n%%EOF\n")
        write(sb.toString())
        out.flush()
    }

    companion object {
        /** Page size in points: A4 or Letter when the scan is close to one, else A4 width. */
        fun pageSize(aspect: Float): Pair<Float, Float> {
            val portrait = aspect <= 1f
            val r = if (portrait) aspect else 1f / aspect
            val (w, h) = when {
                kotlin.math.abs(r - 595f / 842f) < 0.04f -> 595f to 842f
                kotlin.math.abs(r - 612f / 792f) < 0.03f -> 612f to 792f
                else -> 595f to 595f / r
            }
            return if (portrait) w to h else h to w
        }
    }
}
