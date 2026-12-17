package com.example.spherecam.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraFilter
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import com.example.spherecam.math.CameraFovCalculator
import com.example.spherecam.math.CameraOpticalSpec
import kotlin.math.abs

data class CameraLensMetadata(
    val cameraId: String,
    val physicalCameraIds: List<String>,
    val hardwareLevelLabel: String,
    val opticalSpec: CameraOpticalSpec,
    val focalLength35mmEq: Double,
    val rearCamerasDetected: Int,
    val isLogicalMultiCamera: Boolean,
    val supportsManualExposureLock: Boolean,
    val supportsManualAwbLock: Boolean,
)

data class SelectedRearCamera(
    val selector: CameraSelector,
    val metadata: CameraLensMetadata,
)

object CameraLensSelector {

    private const val IDEAL_MAIN_WIDE_35MM_EQ = 26.0

    /**
     * Inspects all available CameraX cameras via Camera2 interop and selects the main (wide)
     * rear lens, avoiding ultra-wide, telephoto, macro, or depth-only sensors.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun selectMainWideRearCamera(
        context: Context,
        cameraProvider: ProcessCameraProvider,
    ): SelectedRearCamera? {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val availableInfos = cameraProvider.availableCameraInfos

        val backCandidates = availableInfos.mapNotNull { info ->
            extractBackLensCandidate(info, cameraManager)
        }

        if (backCandidates.isEmpty()) return null

        val best = backCandidates.maxByOrNull { it.score } ?: return null
        val chosenId = best.metadata.cameraId

        val selector = CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK)
            .addCameraFilter(CameraFilter { cameraInfos ->
                val matched = cameraInfos.filter { info ->
                    Camera2CameraInfo.from(info).cameraId == chosenId
                }
                matched.ifEmpty { cameraInfos.take(1) }
            })
            .build()

        return SelectedRearCamera(
            selector = selector,
            metadata = best.metadata.copy(rearCamerasDetected = backCandidates.size),
        )
    }

    private data class ScoredCandidate(
        val metadata: CameraLensMetadata,
        val score: Double,
    )

    @OptIn(ExperimentalCamera2Interop::class)
    private fun extractBackLensCandidate(
        cameraInfo: CameraInfo,
        cameraManager: CameraManager?,
    ): ScoredCandidate? {
        val c2Info = Camera2CameraInfo.from(cameraInfo)
        val facing = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
        if (facing != CameraCharacteristics.LENS_FACING_BACK) return null

        val capabilities = c2Info.getCameraCharacteristic(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES,
        ) ?: intArrayOf()

        val backwardCompatible = capabilities.contains(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE,
        )
        if (!backwardCompatible) return null

        val focalLengths = c2Info.getCameraCharacteristic(
            CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS,
        )
        val sensorSize = c2Info.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE,
        )
        val pixelArray = c2Info.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE,
        )
        val activeArray = c2Info.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE,
        )
        val sensorOrientation = c2Info.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_ORIENTATION,
        ) ?: 90
        val hardwareLevel = c2Info.getCameraCharacteristic(
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL,
        ) ?: -1

        val focalMm = focalLengths?.firstOrNull()?.toDouble() ?: return null
        if (focalMm <= 0.0 || sensorSize == null || sensorSize.width <= 0f || sensorSize.height <= 0f) {
            return null
        }

        val pixelW = pixelArray?.width ?: 0
        val pixelH = pixelArray?.height ?: 0
        val activeW = activeArray?.width() ?: pixelW
        val activeH = activeArray?.height() ?: pixelH

        val spec = CameraOpticalSpec(
            focalLengthMm = focalMm,
            sensorWidthMm = sensorSize.width.toDouble(),
            sensorHeightMm = sensorSize.height.toDouble(),
            pixelArrayWidth = pixelW,
            pixelArrayHeight = pixelH,
            activeArrayWidth = activeW,
            activeArrayHeight = activeH,
            sensorOrientationDeg = sensorOrientation,
        )

        val widthScale = if (pixelW > 0 && activeW > 0) activeW.toDouble() / pixelW else 1.0
        val heightScale = if (pixelH > 0 && activeH > 0) activeH.toDouble() / pixelH else 1.0
        val eq35 = CameraFovCalculator.compute35mmEquivalentFocalLength(
            focalLengthMm = focalMm,
            activeSensorWidthMm = spec.sensorWidthMm * widthScale,
            activeSensorHeightMm = spec.sensorHeightMm * heightScale,
        )

        val isLogicalMulti = capabilities.contains(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA,
        )

        val physicalIds = try {
            cameraManager?.getCameraCharacteristics(c2Info.cameraId)?.physicalCameraIds?.toList()
                ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }

        val aeLockAvailable = c2Info.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE,
        ) == true
        val awbLockAvailable = c2Info.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE,
        ) == true

        // Score candidate to reliably select the main 1x wide lens on multi-camera phones:
        // 1. Strongly prefer 35mm-eq focal length in the 20..34mm wide range, closest to 26mm
        // 2. Strongly prefer primary camera ID "0" (standard Android/Samsung main rear lens)
        // 3. Prefer higher megapixel sensors over 2MP macro/depth lenses
        var score = 0.0
        if (c2Info.cameraId == "0") score += 1000.0
        if (eq35 in 20.0..34.0) {
            score += 500.0 - abs(eq35 - IDEAL_MAIN_WIDE_35MM_EQ) * 10.0
        } else {
            score -= abs(eq35 - IDEAL_MAIN_WIDE_35MM_EQ) * 15.0
        }
        val megapixels = (activeW.toLong() * activeH.toLong()) / 1_000_000.0
        score += megapixels.coerceAtMost(50.0) * 4.0

        val metadata = CameraLensMetadata(
            cameraId = c2Info.cameraId,
            physicalCameraIds = physicalIds,
            hardwareLevelLabel = hardwareLevelToString(hardwareLevel),
            opticalSpec = spec,
            focalLength35mmEq = eq35,
            rearCamerasDetected = 1,
            isLogicalMultiCamera = isLogicalMulti,
            supportsManualExposureLock = aeLockAvailable,
            supportsManualAwbLock = awbLockAvailable,
        )
        return ScoredCandidate(metadata = metadata, score = score)
    }

    private fun hardwareLevelToString(level: Int): String = when (level) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> "UNKNOWN($level)"
    }
}
