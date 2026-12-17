package com.example.spherecam.camera

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.ln

sealed interface CameraSessionStatus {
    data object Initializing : CameraSessionStatus
    data class Active(val cameraId: String) : CameraSessionStatus
    data class Interrupted(val reason: String) : CameraSessionStatus
    data class Error(val message: String) : CameraSessionStatus
}

data class CapturedImagePayload(
    val jpegBytes: ByteArray,
    val rotationDegrees: Int,
    val sensorTimestampNs: Long,
    val captureExposureNs: Long?,
    val captureIso: Int?,
)

/**
 * Manages CameraX lifecycle binding (Preview + ImageCapture + ImageAnalysis),
 * 1.0x main wide lens locking, Camera2 AE/AWB/AF lock after first frame,
 * and live scene luminance monitoring for lighting-change warnings.
 */
class SphereCameraController(private val appContext: Context) {

    private var cameraProvider: ProcessCameraProvider? = null
    private var activeCamera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var stateObserver: Observer<CameraState>? = null
    private var lensMetadata: CameraLensMetadata? = null

    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    @Volatile
    private var lastObservedFocusDistance: Float? = null

    @Volatile
    private var lastObservedExposureNs: Long? = null

    @Volatile
    private var lastObservedIso: Int? = null

    @Volatile
    private var latestMeanLuma: Double = 128.0

    @OptIn(ExperimentalCamera2Interop::class)
    fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        displayRotation: Int,
        onLensSelected: (CameraLensMetadata) -> Unit,
        onStatusChanged: (CameraSessionStatus) -> Unit,
        onLiveLumaUpdated: (Double) -> Unit,
    ) {
        onStatusChanged(CameraSessionStatus.Initializing)
        val providerFuture = ProcessCameraProvider.getInstance(appContext)
        val mainExecutor = ContextCompat.getMainExecutor(appContext)

        providerFuture.addListener(
            {
                try {
                    val provider = providerFuture.get()
                    cameraProvider = provider

                    val selected = CameraLensSelector.selectMainWideRearCamera(appContext, provider)
                    if (selected == null) {
                        onStatusChanged(
                            CameraSessionStatus.Error("No compatible rear wide camera found."),
                        )
                        return@addListener
                    }

                    lensMetadata = selected.metadata
                    onLensSelected(selected.metadata)

                    val previewResolutionSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(
                            AspectRatioStrategy(
                                AspectRatio.RATIO_4_3,
                                AspectRatioStrategy.FALLBACK_RULE_AUTO,
                            ),
                        )
                        .build()

                    val previewBuilder = Preview.Builder()
                        .setResolutionSelector(previewResolutionSelector)
                        .setTargetRotation(displayRotation)

                    // Observe Camera2 CaptureResult metadata for focus distance & exposure telemetry
                    Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(
                        object : CameraCaptureSession.CaptureCallback() {
                            override fun onCaptureCompleted(
                                session: CameraCaptureSession,
                                request: CaptureRequest,
                                result: TotalCaptureResult,
                            ) {
                                result.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let {
                                    lastObservedFocusDistance = it
                                }
                                result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let {
                                    lastObservedExposureNs = it
                                }
                                result.get(CaptureResult.SENSOR_SENSITIVITY)?.let {
                                    lastObservedIso = it
                                }
                            }
                        },
                    )

                    val preview = previewBuilder.build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }

                    val captureResolutionSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(
                            AspectRatioStrategy(
                                AspectRatio.RATIO_4_3,
                                AspectRatioStrategy.FALLBACK_RULE_AUTO,
                            ),
                        )
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(2048, 1536),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build()

                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .setResolutionSelector(captureResolutionSelector)
                        .setTargetRotation(displayRotation)
                        .setJpegQuality(95)
                        .build()
                    imageCapture = capture

                    val analysisResolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(320, 240),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                            ),
                        )
                        .build()

                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setResolutionSelector(analysisResolutionSelector)
                        .build()
                    analysis.setAnalyzer(cameraExecutor) { proxy ->
                        val luma = computeMeanLuma(proxy)
                        latestMeanLuma = luma
                        onLiveLumaUpdated(luma)
                        proxy.close()
                    }
                    imageAnalysis = analysis

                    detachStateObserver()
                    provider.unbindAll()

                    val camera = provider.bindToLifecycle(
                        lifecycleOwner,
                        selected.selector,
                        preview,
                        capture,
                        analysis,
                    )
                    activeCamera = camera
                    camera.cameraControl.setZoomRatio(1.0f)

                    val observer = Observer<CameraState> { state ->
                        val error = state.error
                        if (error != null) {
                            when (error.code) {
                                CameraState.ERROR_CAMERA_IN_USE,
                                CameraState.ERROR_MAX_CAMERAS_IN_USE,
                                CameraState.ERROR_OTHER_RECOVERABLE_ERROR,
                                -> onStatusChanged(
                                    CameraSessionStatus.Interrupted(
                                        cameraErrorCodeToMessage(error.code),
                                    ),
                                )

                                else -> onStatusChanged(
                                    CameraSessionStatus.Error(
                                        cameraErrorCodeToMessage(error.code),
                                    ),
                                )
                            }
                        } else {
                            when (state.type) {
                                CameraState.Type.OPEN -> onStatusChanged(
                                    CameraSessionStatus.Active(selected.metadata.cameraId),
                                )

                                CameraState.Type.PENDING_OPEN,
                                CameraState.Type.OPENING,
                                -> onStatusChanged(CameraSessionStatus.Initializing)

                                CameraState.Type.CLOSING,
                                CameraState.Type.CLOSED,
                                -> Unit
                            }
                        }
                    }
                    stateObserver = observer
                    camera.cameraInfo.cameraState.observe(lifecycleOwner, observer)
                } catch (e: Exception) {
                    onStatusChanged(
                        CameraSessionStatus.Error(e.localizedMessage ?: "Failed to start camera."),
                    )
                }
            },
            mainExecutor,
        )
    }

    fun captureFrame(
        onSuccess: (CapturedImagePayload) -> Unit,
        onError: (String) -> Unit,
    ) {
        val capture = imageCapture
        if (capture == null) {
            onError("Camera capture is not ready yet.")
            return
        }
        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        val rotation = image.imageInfo.rotationDegrees
                        val timestampNs = image.imageInfo.timestamp
                        onSuccess(
                            CapturedImagePayload(
                                jpegBytes = bytes,
                                rotationDegrees = rotation,
                                sensorTimestampNs = timestampNs,
                                captureExposureNs = lastObservedExposureNs,
                                captureIso = lastObservedIso,
                            ),
                        )
                    } catch (e: Exception) {
                        onError(e.localizedMessage ?: "Failed to read captured image.")
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    onError(exception.localizedMessage ?: "Image capture failed (${exception.imageCaptureError}).")
                }
            },
        )
    }

    /**
     * Locks AE, AWB, and AF after the first frame of a sphere capture session so brightness,
     * color balance, and focal plane stay uniform across all 360° frames.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun lockExposureWhiteBalanceAndFocus() {
        val camera = activeCamera ?: return
        val meta = lensMetadata
        val c2Control = Camera2CameraControl.from(camera.cameraControl)
        val optionsBuilder = CaptureRequestOptions.Builder()

        if (meta?.supportsManualExposureLock != false) {
            optionsBuilder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
        }
        if (meta?.supportsManualAwbLock != false) {
            optionsBuilder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
        }
        val focusDist = lastObservedFocusDistance
        if (focusDist != null && focusDist >= 0f) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_OFF,
            )
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.LENS_FOCUS_DISTANCE,
                focusDist,
            )
        }
        c2Control.setCaptureRequestOptions(optionsBuilder.build())
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun unlockExposureWhiteBalanceAndFocus() {
        val camera = activeCamera ?: return
        val c2Control = Camera2CameraControl.from(camera.cameraControl)
        c2Control.clearCaptureRequestOptions()
    }

    fun currentMeanLuma(): Double = latestMeanLuma

    fun unbind() {
        detachStateObserver()
        imageAnalysis?.clearAnalyzer()
        cameraProvider?.unbindAll()
        activeCamera = null
        imageCapture = null
        imageAnalysis = null
    }

    fun release() {
        unbind()
        cameraExecutor.shutdown()
    }

    private fun detachStateObserver() {
        val prevObserver = stateObserver
        val prevCamera = activeCamera
        if (prevObserver != null && prevCamera != null) {
            prevCamera.cameraInfo.cameraState.removeObserver(prevObserver)
        }
        stateObserver = null
    }

    private fun computeMeanLuma(image: ImageProxy): Double {
        val plane = image.planes.firstOrNull() ?: return 128.0
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return 128.0

        var sum = 0L
        var count = 0L
        // Sample every 4th pixel for ultra-fast < 0.2ms analysis
        var y = 0
        while (y < height) {
            val rowOffset = y * rowStride
            var x = 0
            while (x < width) {
                val idx = rowOffset + x * pixelStride
                if (idx < buffer.limit()) {
                    sum += (buffer.get(idx).toInt() and 0xFF)
                    count++
                }
                x += 4
            }
            y += 4
        }
        return if (count > 0) sum.toDouble() / count.toDouble() else 128.0
    }

    companion object {
        fun surfaceRotationToDegrees(rotation: Int): Int = when (rotation) {
            Surface.ROTATION_0 -> 0
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

        /**
         * Returns true if scene luminance shifted by more than ~1.2 EV stops relative to [referenceLuma],
         * indicating clipped highlights or deep shadows under locked AE.
         */
        fun hasSignificantLightingChange(referenceLuma: Double, currentLuma: Double): Boolean {
            if (referenceLuma <= 4.0 || currentLuma <= 4.0) {
                return kotlin.math.abs(currentLuma - referenceLuma) > 55.0
            }
            val evDelta = kotlin.math.abs(ln(currentLuma / referenceLuma) / ln(2.0))
            return evDelta >= 1.25 || currentLuma >= 242.0 || currentLuma <= 14.0
        }

        private fun cameraErrorCodeToMessage(code: Int): String = when (code) {
            CameraState.ERROR_CAMERA_IN_USE -> "Camera is currently in use by another app."
            CameraState.ERROR_MAX_CAMERAS_IN_USE -> "Maximum concurrent cameras already open."
            CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> "Camera interrupted; attempting recovery."
            CameraState.ERROR_STREAM_CONFIG -> "Unsupported camera stream configuration."
            CameraState.ERROR_CAMERA_DISABLED -> "Camera is disabled by device policy."
            CameraState.ERROR_CAMERA_FATAL_ERROR -> "Fatal hardware camera error."
            CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "Camera blocked by Do Not Disturb mode."
            else -> "Camera error code $code"
        }
    }
}
