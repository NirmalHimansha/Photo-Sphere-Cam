package com.example.spherecam.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.tan

class SphereProjectionMathTest {

    private val imgW = 1600
    private val imgH = 1200
    private val tanHalfH = tan(Math.toRadians(60.0 / 2.0))
    private val tanHalfV = tan(Math.toRadians(45.0 / 2.0))

    @Test
    fun forwardCenterPixel_withIdentityForwardRotation_mapsToEquirectangularCenter() {
        // Looking straight forward along +Y (azimuth = 0, elevation = 0)
        val rot = SphereProjectionMath.lookAtWorldFromCamMatrix(azimuthRad = 0.0, elevationRad = 0.0)
        val centerRay = SphereProjectionMath.cameraPixelToWorldRay(
            pixelX = (imgW - 1) / 2.0,
            pixelY = (imgH - 1) / 2.0,
            imgWidth = imgW,
            imgHeight = imgH,
            tanHalfHFov = tanHalfH,
            tanHalfVFov = tanHalfV,
            worldFromCam = rot,
        )
        val (nx, ny) = SphereProjectionMath.worldRayToEquirectangularNormalized(centerRay)
        assertEquals(0.5, nx, 1e-6)
        assertEquals(0.5, ny, 1e-6)
    }

    @Test
    fun knownRotationAndKnownPixel_mapsToExpectedEquirectangularCoordinates() {
        // Camera rotated 90 degrees right (azimuth = +90 deg, elevation = +30 deg)
        val rot = SphereProjectionMath.lookAtWorldFromCamMatrix(
            azimuthRad = PI / 2.0,
            elevationRad = Math.toRadians(30.0),
        )
        // Center pixel should map to nx = 0.5 + (90 / 360) = 0.75, ny = 0.5 - (30 / 180) = 1/3
        val centerRay = SphereProjectionMath.cameraPixelToWorldRay(
            pixelX = (imgW - 1) / 2.0,
            pixelY = (imgH - 1) / 2.0,
            imgWidth = imgW,
            imgHeight = imgH,
            tanHalfHFov = tanHalfH,
            tanHalfVFov = tanHalfV,
            worldFromCam = rot,
        )
        val (nx, ny) = SphereProjectionMath.worldRayToEquirectangularNormalized(centerRay)
        assertEquals(0.75, nx, 1e-6)
        assertEquals(1.0 / 3.0, ny, 1e-6)

        // Inverse mapping at exact equirectangular pixel (u, v) for (0.75, 1/3) must recover center pixel
        val worldRay = SphereProjectionMath.equirectangularNormalizedToWorldRay(nx, ny)
        val sample = SphereProjectionMath.worldRayToCameraSample(
            worldRay = worldRay,
            worldFromCam = rot,
            tanHalfHFov = tanHalfH,
            tanHalfVFov = tanHalfV,
            imgWidth = imgW,
            imgHeight = imgH,
        )
        assertNotNull(sample)
        assertEquals((imgW - 1) / 2.0, sample!!.pixelX, 1e-4)
        assertEquals((imgH - 1) / 2.0, sample.pixelY, 1e-4)
        assertEquals(1.0, sample.weight, 1e-6)
    }

    @Test
    fun arbitraryPixelRoundTrip_recoversExactSourceCoordinates() {
        val rot = SphereProjectionMath.lookAtWorldFromCamMatrix(
            azimuthRad = Math.toRadians(-42.0),
            elevationRad = Math.toRadians(-18.0),
        )
        val testPx = 412.5
        val testPy = 875.25

        val worldRay = SphereProjectionMath.cameraPixelToWorldRay(
            pixelX = testPx,
            pixelY = testPy,
            imgWidth = imgW,
            imgHeight = imgH,
            tanHalfHFov = tanHalfH,
            tanHalfVFov = tanHalfV,
            worldFromCam = rot,
        )
        val (nx, ny) = SphereProjectionMath.worldRayToEquirectangularNormalized(worldRay)
        val roundTripRay = SphereProjectionMath.equirectangularNormalizedToWorldRay(nx, ny)
        val sample = SphereProjectionMath.worldRayToCameraSample(
            worldRay = roundTripRay,
            worldFromCam = rot,
            tanHalfHFov = tanHalfH,
            tanHalfVFov = tanHalfV,
            imgWidth = imgW,
            imgHeight = imgH,
        )
        assertNotNull(sample)
        assertEquals(testPx, sample!!.pixelX, 1e-3)
        assertEquals(testPy, sample.pixelY, 1e-3)
        assertTrue(sample.weight in 0.0..1.0)
    }

    @Test
    fun rayBehindCamera_returnsNullSample() {
        val rot = SphereProjectionMath.lookAtWorldFromCamMatrix(azimuthRad = 0.0, elevationRad = 0.0)
        // Looking behind (-Y)
        val backRay = Vec3(0.0, -1.0, 0.0)
        val sample = SphereProjectionMath.worldRayToCameraSample(
            worldRay = backRay,
            worldFromCam = rot,
            tanHalfHFov = tanHalfH,
            tanHalfVFov = tanHalfV,
            imgWidth = imgW,
            imgHeight = imgH,
        )
        assertNull(sample)
    }

    @Test
    fun featherWeight_decreasesTowardBorders() {
        val rot = SphereProjectionMath.lookAtWorldFromCamMatrix(azimuthRad = 0.0, elevationRad = 0.0)
        val centerRay = SphereProjectionMath.cameraPixelToWorldRay(
            pixelX = (imgW - 1) / 2.0,
            pixelY = (imgH - 1) / 2.0,
            imgWidth = imgW,
            imgHeight = imgH,
            tanHalfHFov = tanHalfH,
            tanHalfVFov = tanHalfV,
            worldFromCam = rot,
        )
        val edgeRay = SphereProjectionMath.cameraPixelToWorldRay(
            pixelX = 50.0,
            pixelY = 50.0,
            imgWidth = imgW,
            imgHeight = imgH,
            tanHalfHFov = tanHalfH,
            tanHalfVFov = tanHalfV,
            worldFromCam = rot,
        )
        val centerSample = SphereProjectionMath.worldRayToCameraSample(
            centerRay, rot, tanHalfH, tanHalfV, imgW, imgH,
        )!!
        val edgeSample = SphereProjectionMath.worldRayToCameraSample(
            edgeRay, rot, tanHalfH, tanHalfV, imgW, imgH,
        )!!
        assertTrue(centerSample.weight > edgeSample.weight)
        assertTrue(edgeSample.weight > 0.0)
    }

    @Test
    fun deviceRotationMatrixConversion_mapsPortraitPhoneFacingForward() {
        // Android world_from_device when phone is upright facing +Y_w:
        // X_d -> (1,0,0), Y_d -> (0,0,1), Z_d -> (0,-1,0)
        val worldFromDevice = doubleArrayOf(
            1.0, 0.0, 0.0,
            0.0, 0.0, -1.0,
            0.0, 1.0, 0.0,
        )
        val worldFromCam = SphereProjectionMath.deviceRotationToCameraWorldMatrix(worldFromDevice)
        val opticalAxis = SphereProjectionMath.getOpticalAxisWorld(worldFromCam)
        assertEquals(0.0, opticalAxis.x, 1e-9)
        assertEquals(1.0, opticalAxis.y, 1e-9)
        assertEquals(0.0, opticalAxis.z, 1e-9)
    }

    @Test
    fun generateSphereTargets_containsRingsAndPolesWithAnchoredFrontTarget() {
        val targets = SphereProjectionMath.generateSphereTargets(
            captureHFovDeg = 55.0,
            captureVFovDeg = 70.0,
            anchorAzimuthDeg = 25.0,
            overlapFraction = 0.30,
        )
        assertTrue(targets.any { it.elevationDeg == 90.0 })
        assertTrue(targets.any { it.elevationDeg == -90.0 })
        assertTrue(targets.any { it.elevationDeg == 0.0 && kotlin.math.abs(it.azimuthDeg - 25.0) < 1e-6 })
        assertTrue(targets.size in 30..50)
    }
}
