package io.github.louis1618.nosoundcamera.camera

import java.io.ByteArrayOutputStream

/**
 * Motion Photo container (the Android counterpart of a Live Photo): a JPEG whose XMP says that
 * an MP4 is appended after the image. Google Photos and most galleries play it back.
 */
object MotionPhoto {
    private const val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000"

    fun xmp(videoLength: Long, presentationUs: Long): String = """
<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Silent Camera">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about=""
    xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
    xmlns:Container="http://ns.google.com/photos/1.0/container/"
    xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
   GCamera:MotionPhoto="1"
   GCamera:MotionPhotoVersion="1"
   GCamera:MotionPhotoPresentationTimestampUs="$presentationUs"
   GCamera:MicroVideo="1"
   GCamera:MicroVideoVersion="1"
   GCamera:MicroVideoOffset="$videoLength"
   GCamera:MicroVideoPresentationTimestampUs="$presentationUs">
   <Container:Directory>
    <rdf:Seq>
     <rdf:li rdf:parseType="Resource">
      <Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/>
     </rdf:li>
     <rdf:li rdf:parseType="Resource">
      <Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLength" Item:Padding="0"/>
     </rdf:li>
    </rdf:Seq>
   </Container:Directory>
  </rdf:Description>
 </rdf:RDF>
</x:xmpmeta>
""".trim()

    /** Inserts an XMP APP1 segment after the JPEG's SOI/APP0/EXIF segments. */
    fun insertXmp(jpeg: ByteArray, xmp: String): ByteArray {
        if (jpeg.size < 4 || (jpeg[0].toInt() and 0xFF) != 0xFF || (jpeg[1].toInt() and 0xFF) != 0xD8) return jpeg
        var pos = 2
        while (pos + 4 < jpeg.size && (jpeg[pos].toInt() and 0xFF) == 0xFF) {
            val marker = jpeg[pos + 1].toInt() and 0xFF
            if (marker != 0xE0 && marker != 0xE1) break
            val len = ((jpeg[pos + 2].toInt() and 0xFF) shl 8) or (jpeg[pos + 3].toInt() and 0xFF)
            pos += 2 + len
        }
        val payload = (XMP_HEADER + xmp).toByteArray(Charsets.UTF_8)
        val segLen = payload.size + 2
        if (segLen > 0xFFFF) return jpeg
        val out = ByteArrayOutputStream(jpeg.size + segLen + 2)
        out.write(jpeg, 0, pos)
        out.write(0xFF)
        out.write(0xE1)
        out.write((segLen shr 8) and 0xFF)
        out.write(segLen and 0xFF)
        out.write(payload)
        out.write(jpeg, pos, jpeg.size - pos)
        return out.toByteArray()
    }
}
