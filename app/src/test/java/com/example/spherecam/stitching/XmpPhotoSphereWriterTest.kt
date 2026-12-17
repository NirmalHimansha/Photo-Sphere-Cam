package com.example.spherecam.stitching

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class XmpPhotoSphereWriterTest {

    @Test
    fun buildGpanoXmpPacket_containsAllRequiredPhotoSphereTags() {
        val packet = XmpPhotoSphereWriter.buildGpanoXmpPacket(
            widthPx = 8192,
            heightPx = 4096,
            poseHeadingDeg = 135.5,
        )
        assertTrue(packet.contains("<GPano:UsePanoramaViewer>True</GPano:UsePanoramaViewer>"))
        assertTrue(packet.contains("<GPano:ProjectionType>equirectangular</GPano:ProjectionType>"))
        assertTrue(packet.contains("<GPano:FullPanoWidthPixels>8192</GPano:FullPanoWidthPixels>"))
        assertTrue(packet.contains("<GPano:FullPanoHeightPixels>4096</GPano:FullPanoHeightPixels>"))
        assertTrue(packet.contains("<GPano:CroppedAreaImageWidthPixels>8192</GPano:CroppedAreaImageWidthPixels>"))
        assertTrue(packet.contains("<GPano:CroppedAreaImageHeightPixels>4096</GPano:CroppedAreaImageHeightPixels>"))
        assertTrue(packet.contains("<GPano:CroppedAreaLeftPixels>0</GPano:CroppedAreaLeftPixels>"))
        assertTrue(packet.contains("<GPano:CroppedAreaTopPixels>0</GPano:CroppedAreaTopPixels>"))
        assertTrue(packet.contains("<GPano:PoseHeadingDegrees>135.50</GPano:PoseHeadingDegrees>"))
    }

    @Test
    fun injectGpanoXmp_insertsValidApp1SegmentRightAfterJpegSoi() {
        // Minimal synthetic JPEG bytes: SOI (FF D8) + DQT/EOI payload (FF D9)
        val fakeJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x02,
            0xFF.toByte(), 0xD9.toByte(),
        )

        val result = XmpPhotoSphereWriter.injectGpanoXmp(
            jpegBytes = fakeJpeg,
            widthPx = 8192,
            heightPx = 4096,
            poseHeadingDeg = 0.0,
        )

        // SOI preserved
        assertEquals(0xFF.toByte(), result[0])
        assertEquals(0xD8.toByte(), result[1])
        // APP1 marker immediately follows SOI
        assertEquals(0xFF.toByte(), result[2])
        assertEquals(0xE1.toByte(), result[3])

        val segmentLen = ((result[4].toInt() and 0xFF) shl 8) or (result[5].toInt() and 0xFF)
        // Check Adobe XMP namespace header
        val nsString = String(result, 6, 29, StandardCharsets.US_ASCII)
        assertEquals("http://ns.adobe.com/xap/1.0/\u0000", nsString)

        // Verify original payload resumes immediately after APP1 segment and ends with EOI
        val resumeOffset = 4 + segmentLen
        assertEquals(0xFF.toByte(), result[resumeOffset])
        assertEquals(0xE0.toByte(), result[resumeOffset + 1])
        assertEquals(0xFF.toByte(), result[result.size - 2])
        assertEquals(0xD9.toByte(), result.last())
    }
}
