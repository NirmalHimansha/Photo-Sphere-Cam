package com.example.spherecam.stitching

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Generates Google Photo Sphere (GPano) XMP packets and injects them as a standard JPEG
 * APP1 segment immediately after the JPEG SOI (0xFF 0xD8) marker.
 */
object XmpPhotoSphereWriter {

    private const val XMP_NAMESPACE_HEADER = "http://ns.adobe.com/xap/1.0/\u0000"

    fun buildGpanoXmpPacket(
        widthPx: Int,
        heightPx: Int,
        poseHeadingDeg: Double = 0.0,
    ): String {
        val headingStr = String.format(Locale.US, "%.2f", ((poseHeadingDeg % 360.0) + 360.0) % 360.0)
        return """
            <?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?>
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about=""
                  xmlns:GPano="http://ns.google.com/photos/1.0/panorama/">
                  <GPano:UsePanoramaViewer>True</GPano:UsePanoramaViewer>
                  <GPano:ProjectionType>equirectangular</GPano:ProjectionType>
                  <GPano:FullPanoWidthPixels>$widthPx</GPano:FullPanoWidthPixels>
                  <GPano:FullPanoHeightPixels>$heightPx</GPano:FullPanoHeightPixels>
                  <GPano:CroppedAreaImageWidthPixels>$widthPx</GPano:CroppedAreaImageWidthPixels>
                  <GPano:CroppedAreaImageHeightPixels>$heightPx</GPano:CroppedAreaImageHeightPixels>
                  <GPano:CroppedAreaLeftPixels>0</GPano:CroppedAreaLeftPixels>
                  <GPano:CroppedAreaTopPixels>0</GPano:CroppedAreaTopPixels>
                  <GPano:PoseHeadingDegrees>$headingStr</GPano:PoseHeadingDegrees>
                  <GPano:PosePitchDegrees>0.0</GPano:PosePitchDegrees>
                  <GPano:PoseRollDegrees>0.0</GPano:PoseRollDegrees>
                  <GPano:StitchingSoftware>SphereCam</GPano:StitchingSoftware>
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
            <?xpacket end="w"?>
        """.trimIndent()
    }

    /**
     * Streams a JPEG [input] to [output], inserting the GPano XMP APP1 segment right after SOI.
     */
    fun streamJpegWithGpanoXmp(
        input: InputStream,
        output: OutputStream,
        widthPx: Int,
        heightPx: Int,
        poseHeadingDeg: Double = 0.0,
    ) {
        val soi = ByteArray(2)
        val readSoi = input.read(soi)
        require(readSoi == 2 && soi[0] == 0xFF.toByte() && soi[1] == 0xD8.toByte()) {
            "Input stream is not a valid JPEG (missing SOI 0xFFD8)"
        }

        val app1Segment = buildXmpApp1Segment(
            widthPx = widthPx,
            heightPx = heightPx,
            poseHeadingDeg = poseHeadingDeg,
        )

        output.write(soi)
        output.write(app1Segment)

        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n <= 0) break
            output.write(buffer, 0, n)
        }
        output.flush()
    }

    fun injectGpanoXmp(
        jpegBytes: ByteArray,
        widthPx: Int,
        heightPx: Int,
        poseHeadingDeg: Double = 0.0,
    ): ByteArray {
        val out = ByteArrayOutputStream(jpegBytes.size + 2048)
        jpegBytes.inputStream().use { input ->
            streamJpegWithGpanoXmp(input, out, widthPx, heightPx, poseHeadingDeg)
        }
        return out.toByteArray()
    }

    internal fun buildXmpApp1Segment(
        widthPx: Int,
        heightPx: Int,
        poseHeadingDeg: Double,
    ): ByteArray {
        val nsBytes = XMP_NAMESPACE_HEADER.toByteArray(StandardCharsets.US_ASCII)
        val packetBytes = buildGpanoXmpPacket(widthPx, heightPx, poseHeadingDeg)
            .toByteArray(StandardCharsets.UTF_8)

        val payloadSize = nsBytes.size + packetBytes.size
        val segmentLength = 2 + payloadSize
        require(segmentLength <= 65535) { "XMP APP1 segment exceeds 64KB JPEG limit" }

        val segment = ByteArray(2 + segmentLength)
        segment[0] = 0xFF.toByte()
        segment[1] = 0xE1.toByte()
        segment[2] = ((segmentLength ushr 8) and 0xFF).toByte()
        segment[3] = (segmentLength and 0xFF).toByte()
        System.arraycopy(nsBytes, 0, segment, 4, nsBytes.size)
        System.arraycopy(packetBytes, 0, segment, 4 + nsBytes.size, packetBytes.size)
        return segment
    }
}
