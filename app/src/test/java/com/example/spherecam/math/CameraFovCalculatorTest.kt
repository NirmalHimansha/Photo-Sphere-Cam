package com.example.spherecam.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.hypot

class CameraFovCalculatorTest {

    // Typical Samsung Galaxy mid-range main wide sensor: ~1/1.76" (7.2mm x 5.4mm), 4000x3000, f=5.4mm
    private val typicalGalaxyMainSpec = CameraOpticalSpec(
        focalLengthMm = 5.4,
        sensorWidthMm = 7.2,
        sensorHeightMm = 5.4,
        pixelArrayWidth = 4000,
        pixelArrayHeight = 3000,
        activeArrayWidth = 4000,
        activeArrayHeight = 3000,
        sensorOrientationDeg = 90,
    )

    @Test
    fun fovDegreesForSpan_matchesExactPinholeGeometry() {
        // 36mm full-frame width with 36mm lens -> 2 * atan(18 / 36) = 53.13010235 degrees
        val expected = Math.toDegrees(2.0 * atan2(18.0, 36.0))
        val actual = CameraFovCalculator.fovDegreesForSpan(spanMm = 36.0, focalLengthMm = 36.0)
        assertEquals(expected, actual, 1e-6)
    }

    @Test
    fun compute35mmEquivalent_returnsExpected26mmRangeForGalaxyMain() {
        // Sensor diag = hypot(7.2, 5.4) = 9.0 mm
        // 35mm diag = hypot(36, 24) = 43.266615 mm
        // eq = 5.4 * (43.266615 / 9.0) = 25.95997 mm
        val eq = CameraFovCalculator.compute35mmEquivalentFocalLength(
            focalLengthMm = 5.4,
            activeSensorWidthMm = 7.2,
            activeSensorHeightMm = 5.4,
        )
        assertEquals(25.96, eq, 0.01)
    }

    @Test
    fun computeFovReport_portraitSwapsSensorWidthAndHeight() {
        val report = CameraFovCalculator.computeFovReport(
            spec = typicalGalaxyMainSpec,
            displayRotationDeg = 0,
        )

        assertTrue(report.sensorSwappedOnScreen)
        assertEquals(90, report.relativeRotationDeg)
        // In portrait, shorter 5.4mm side is horizontal; longer 7.2mm side is vertical
        val expectedH = Math.toDegrees(2.0 * atan2(5.4 / 2.0, 5.4)) // ~53.13 deg
        val expectedV = Math.toDegrees(2.0 * atan2(7.2 / 2.0, 5.4)) // ~67.38 deg
        val expectedD = Math.toDegrees(2.0 * atan2(hypot(5.4, 7.2) / 2.0, 5.4)) // ~79.61 deg

        assertEquals(expectedH, report.captureFov.horizontalDeg, 1e-5)
        assertEquals(expectedV, report.captureFov.verticalDeg, 1e-5)
        assertEquals(expectedD, report.captureFov.diagonalDeg, 1e-5)
        assertTrue(report.captureFov.verticalDeg > report.captureFov.horizontalDeg)
    }

    @Test
    fun computeFovReport_landscapeDoesNotSwapSensorAxes() {
        val report = CameraFovCalculator.computeFovReport(
            spec = typicalGalaxyMainSpec,
            displayRotationDeg = 90,
        )

        assertFalse(report.sensorSwappedOnScreen)
        assertEquals(0, report.relativeRotationDeg)
        val expectedH = Math.toDegrees(2.0 * atan2(7.2 / 2.0, 5.4))
        val expectedV = Math.toDegrees(2.0 * atan2(5.4 / 2.0, 5.4))

        assertEquals(expectedH, report.captureFov.horizontalDeg, 1e-5)
        assertEquals(expectedV, report.captureFov.verticalDeg, 1e-5)
        assertTrue(report.captureFov.horizontalDeg > report.captureFov.verticalDeg)
    }

    @Test
    fun computeFovReport_activeArrayCropScalesPhysicalSensorSize() {
        // Active array is 90% of pixel array in both dimensions
        val croppedSpec = typicalGalaxyMainSpec.copy(
            activeArrayWidth = 3600,
            activeArrayHeight = 2700,
        )
        val report = CameraFovCalculator.computeFovReport(
            spec = croppedSpec,
            displayRotationDeg = 90,
        )

        assertEquals(7.2 * 0.9, report.activeSensorWidthMm, 1e-6)
        assertEquals(5.4 * 0.9, report.activeSensorHeightMm, 1e-6)
        val expectedH = Math.toDegrees(2.0 * atan2((7.2 * 0.9) / 2.0, 5.4))
        assertEquals(expectedH, report.captureFov.horizontalDeg, 1e-5)
    }

    @Test
    fun computeFovReport_tallPortraitPreviewCropsHorizontalFovWhilePreservingVerticalFov() {
        // 1080 x 2400 (9:20) portrait viewport showing 3:4 portrait camera stream
        val report = CameraFovCalculator.computeFovReport(
            spec = typicalGalaxyMainSpec,
            displayRotationDeg = 0,
            viewportWidthPx = 1080,
            viewportHeightPx = 2400,
        )

        // Vertical FOV stays full 7.2mm height
        assertEquals(report.captureFov.verticalDeg, report.previewFov.verticalDeg, 1e-6)
        // Horizontal span is cropped from 5.4mm to 7.2 * (1080 / 2400) = 3.24mm
        val expectedPreviewH = Math.toDegrees(2.0 * atan2(3.24 / 2.0, 5.4))
        assertEquals(expectedPreviewH, report.previewFov.horizontalDeg, 1e-5)
        assertTrue(report.previewFov.horizontalDeg < report.captureFov.horizontalDeg)
    }

    @Test
    fun estimateSphereTargetCount_returnsSensibleCountFor30PercentOverlap() {
        val count = CameraFovCalculator.estimateSphereTargetCount(
            horizontalFovDeg = 53.13,
            verticalFovDeg = 67.38,
            overlapFraction = 0.30,
        )
        // With ~53 deg HFOV and 30% overlap (step ~37.2 deg), equator needs ~10 shots,
        // +/-30 rings ~8 each, +/-60 rings ~5 each, + 2 poles -> ~38 targets
        assertTrue("Expected between 30 and 50 targets, got $count", count in 30..50)
    }
}
