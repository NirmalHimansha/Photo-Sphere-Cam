package com.example.spherecam.math

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure Kotlin representation of a camera lens's physical parameters and computed field of view.
 * Kept free of Android framework dependencies so all optical & projection math stays unit-testable.
 */
data class CameraOpticalSpec(
    val focalLengthMm: Double,
    val sensorWidthMm: Double,
    val sensorHeightMm: Double,
    val pixelArrayWidth: Int,
    val pixelArrayHeight: Int,
    val activeArrayWidth: Int,
    val activeArrayHeight: Int,
    val sensorOrientationDeg: Int,
)

data class FovDimensions(
    val horizontalDeg: Double,
    val verticalDeg: Double,
    val diagonalDeg: Double,
    val effectiveSpanWidthMm: Double,
    val effectiveSpanHeightMm: Double,
)

data class ComputedFovReport(
    val focalLengthMm: Double,
    val focalLength35mmEq: Double,
    val activeSensorWidthMm: Double,
    val activeSensorHeightMm: Double,
    val relativeRotationDeg: Int,
    val sensorSwappedOnScreen: Boolean,
    val captureFov: FovDimensions,
    val previewFov: FovDimensions,
    val estimatedSphereTargets: Int,
)

object CameraFovCalculator {

    private const val FULL_FRAME_35MM_DIAGONAL_MM = 43.266615305567875 // sqrt(36^2 + 24^2)

    /**
     * Computes full-frame 35mm-equivalent focal length from physical focal length and active sensor size.
     */
    fun compute35mmEquivalentFocalLength(
        focalLengthMm: Double,
        activeSensorWidthMm: Double,
        activeSensorHeightMm: Double,
    ): Double {
        if (focalLengthMm <= 0.0 || activeSensorWidthMm <= 0.0 || activeSensorHeightMm <= 0.0) {
            return 0.0
        }
        val sensorDiag = hypot(activeSensorWidthMm, activeSensorHeightMm)
        return focalLengthMm * (FULL_FRAME_35MM_DIAGONAL_MM / sensorDiag)
    }

    /**
     * Computes pinhole-model field of view in degrees for a physical span (in mm) and focal length (in mm).
     */
    fun fovDegreesForSpan(spanMm: Double, focalLengthMm: Double): Double {
        if (spanMm <= 0.0 || focalLengthMm <= 0.0) return 0.0
        return Math.toDegrees(2.0 * atan2(spanMm / 2.0, focalLengthMm))
    }

    /**
     * Computes both the uncropped sensor/capture FOV (oriented to the current display rotation)
     * and the center-cropped preview viewport FOV (matching PreviewView FILL_CENTER scaling).
     *
     * @param spec Physical optical characteristics read from CameraCharacteristics.
     * @param displayRotationDeg Current display rotation in degrees (0, 90, 180, 270).
     * @param viewportWidthPx Optional width of the preview surface in pixels (0 if unknown).
     * @param viewportHeightPx Optional height of the preview surface in pixels (0 if unknown).
     * @param captureAspectRatio Optional capture buffer aspect ratio (width/height in sensor coords,
     *                           defaults to active sensor aspect ratio, typically 4:3).
     */
    fun computeFovReport(
        spec: CameraOpticalSpec,
        displayRotationDeg: Int,
        viewportWidthPx: Int = 0,
        viewportHeightPx: Int = 0,
        captureAspectRatio: Double? = null,
    ): ComputedFovReport {
        require(spec.focalLengthMm > 0.0) { "focalLengthMm must be > 0" }
        require(spec.sensorWidthMm > 0.0 && spec.sensorHeightMm > 0.0) {
            "sensor dimensions must be > 0"
        }

        val widthScale =
            if (spec.pixelArrayWidth > 0 && spec.activeArrayWidth > 0) {
                spec.activeArrayWidth.toDouble() / spec.pixelArrayWidth.toDouble()
            } else {
                1.0
            }
        val heightScale =
            if (spec.pixelArrayHeight > 0 && spec.activeArrayHeight > 0) {
                spec.activeArrayHeight.toDouble() / spec.pixelArrayHeight.toDouble()
            } else {
                1.0
            }

        val activeWidthMm = spec.sensorWidthMm * widthScale
        val activeHeightMm = spec.sensorHeightMm * heightScale

        // Apply capture buffer center-crop in native sensor coordinates if specified
        val (captureSensorWidthMm, captureSensorHeightMm) =
            if (captureAspectRatio != null && captureAspectRatio > 0.0) {
                cropSensorSpanToAspect(activeWidthMm, activeHeightMm, captureAspectRatio)
            } else {
                activeWidthMm to activeHeightMm
            }

        // Normalize rotation for back-facing camera:
        // relativeRotation = (sensorOrientation - displayRotation + 360) % 360
        val normalizedSensor = ((spec.sensorOrientationDeg % 360) + 360) % 360
        val normalizedDisplay = ((displayRotationDeg % 360) + 360) % 360
        val relativeRotationDeg = (normalizedSensor - normalizedDisplay + 360) % 360
        val sensorSwappedOnScreen = (relativeRotationDeg == 90 || relativeRotationDeg == 270)

        val captureScreenSpanW =
            if (sensorSwappedOnScreen) captureSensorHeightMm else captureSensorWidthMm
        val captureScreenSpanH =
            if (sensorSwappedOnScreen) captureSensorWidthMm else captureSensorHeightMm

        val captureFov = buildFovDimensions(
            spanWidthMm = captureScreenSpanW,
            spanHeightMm = captureScreenSpanH,
            focalLengthMm = spec.focalLengthMm,
        )

        val previewFov =
            if (viewportWidthPx > 0 && viewportHeightPx > 0) {
                val viewAspect = viewportWidthPx.toDouble() / viewportHeightPx.toDouble()
                val (previewSpanW, previewSpanH) = cropSensorSpanToAspect(
                    spanWidthMm = captureScreenSpanW,
                    spanHeightMm = captureScreenSpanH,
                    targetAspect = viewAspect,
                )
                buildFovDimensions(
                    spanWidthMm = previewSpanW,
                    spanHeightMm = previewSpanH,
                    focalLengthMm = spec.focalLengthMm,
                )
            } else {
                captureFov
            }

        val eq35mm = compute35mmEquivalentFocalLength(
            focalLengthMm = spec.focalLengthMm,
            activeSensorWidthMm = activeWidthMm,
            activeSensorHeightMm = activeHeightMm,
        )

        val estimatedTargets = estimateSphereTargetCount(
            horizontalFovDeg = captureFov.horizontalDeg,
            verticalFovDeg = captureFov.verticalDeg,
            overlapFraction = 0.30,
        )

        return ComputedFovReport(
            focalLengthMm = spec.focalLengthMm,
            focalLength35mmEq = eq35mm,
            activeSensorWidthMm = activeWidthMm,
            activeSensorHeightMm = activeHeightMm,
            relativeRotationDeg = relativeRotationDeg,
            sensorSwappedOnScreen = sensorSwappedOnScreen,
            captureFov = captureFov,
            previewFov = previewFov,
            estimatedSphereTargets = estimatedTargets,
        )
    }

    /**
     * Center-crops a physical sensor span (W x H) to match [targetAspect] = W / H,
     * modeling Camera2/PreviewView FILL_CENTER scaling.
     */
    internal fun cropSensorSpanToAspect(
        spanWidthMm: Double,
        spanHeightMm: Double,
        targetAspect: Double,
    ): Pair<Double, Double> {
        val sourceAspect = spanWidthMm / spanHeightMm
        return if (targetAspect < sourceAspect) {
            // Target is narrower -> crop width, keep full height
            (spanHeightMm * targetAspect) to spanHeightMm
        } else {
            // Target is wider or equal -> keep full width, crop height
            spanWidthMm to (spanWidthMm / targetAspect)
        }
    }

    private fun buildFovDimensions(
        spanWidthMm: Double,
        spanHeightMm: Double,
        focalLengthMm: Double,
    ): FovDimensions {
        val hDeg = fovDegreesForSpan(spanWidthMm, focalLengthMm)
        val vDeg = fovDegreesForSpan(spanHeightMm, focalLengthMm)
        val diagMm = hypot(spanWidthMm, spanHeightMm)
        val dDeg = fovDegreesForSpan(diagMm, focalLengthMm)
        return FovDimensions(
            horizontalDeg = hDeg,
            verticalDeg = vDeg,
            diagonalDeg = dDeg,
            effectiveSpanWidthMm = spanWidthMm,
            effectiveSpanHeightMm = spanHeightMm,
        )
    }

    /**
     * Estimates total targets on rings (+60, +30, 0, -30, -60 plus zenith & nadir)
     * needed for roughly [overlapFraction] horizontal overlap given the capture FOV.
     */
    fun estimateSphereTargetCount(
        horizontalFovDeg: Double,
        verticalFovDeg: Double,
        overlapFraction: Double = 0.30,
    ): Int {
        if (horizontalFovDeg <= 1.0 || verticalFovDeg <= 1.0) return 0
        val effectiveStepAz = horizontalFovDeg * (1.0 - overlapFraction)
        val rings = listOf(60.0, 30.0, 0.0, -30.0, -60.0)
        var total = 2 // zenith (+90) and nadir (-90)
        for (elevDeg in rings) {
            val circumferenceScale = cos(Math.toRadians(elevDeg))
            val angularStepOnRing = effectiveStepAz / max(circumferenceScale, 0.15)
            val countOnRing = max(4, (360.0 / angularStepOnRing).roundToInt())
            total += countOnRing
        }
        return total
    }
}
