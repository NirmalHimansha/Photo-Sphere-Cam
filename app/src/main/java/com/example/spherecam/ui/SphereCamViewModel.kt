package com.example.spherecam.ui

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.spherecam.camera.CameraLensMetadata
import com.example.spherecam.camera.CameraSessionStatus
import com.example.spherecam.camera.CapturedImagePayload
import com.example.spherecam.camera.SphereCameraController
import com.example.spherecam.data.CapturedFrameRecord
import com.example.spherecam.data.FrameCacheStore
import com.example.spherecam.data.SettingsStore
import com.example.spherecam.math.CameraFovCalculator
import com.example.spherecam.math.ComputedFovReport
import com.example.spherecam.math.SphereProjectionMath
import com.example.spherecam.math.SphereTarget
import com.example.spherecam.sensors.OrientationSnapshot
import com.example.spherecam.stitching.EquirectangularStitcher
import com.example.spherecam.stitching.MediaStoreSphereSaver
import com.example.spherecam.stitching.OverlapAlignmentRefiner
import com.example.spherecam.stitching.SavedSphereMedia
import com.example.spherecam.stitching.SphereOutputResolution
import com.example.spherecam.stitching.StitchProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.tan

enum class CapturePhase {
    IDLE,
    CAPTURING,
    STITCHING,
    VIEWING,
}

data class SphereCamUiState(
    val hasCameraPermission: Boolean = false,
    val permissionRequestedOnce: Boolean = false,
    val permissionPermanentlyDenied: Boolean = false,
    val cameraStatus: CameraSessionStatus = CameraSessionStatus.Initializing,
    val lensMetadata: CameraLensMetadata? = null,
    val fovReport: ComputedFovReport? = null,
    val displayRotationDeg: Int = 0,
    val viewportWidthPx: Int = 0,
    val viewportHeightPx: Int = 0,
    val showDebugHud: Boolean = false,
    val showParallaxTip: Boolean = true,
    val cameraBindTrigger: Int = 0,

    // Capture & sensor state
    val phase: CapturePhase = CapturePhase.IDLE,
    val orientation: OrientationSnapshot = OrientationSnapshot(),
    val targets: List<SphereTarget> = emptyList(),
    val capturedFrames: List<CapturedFrameRecord> = emptyList(),
    val aimingStatus: AimingStatus = AimingStatus(),
    val isCaptureInFlight: Boolean = false,
    val shutterFlashTick: Int = 0,
    val exposureLocked: Boolean = false,
    val lightingChangedWarning: Boolean = false,
    val captureErrorBanner: String? = null,

    // Settings & Sheets
    val outputResolution: SphereOutputResolution = SphereOutputResolution.RES_8K,
    val featureAlignmentEnabled: Boolean = true,
    val autoCaptureEnabled: Boolean = true,
    val showSettingsSheet: Boolean = false,
    val showGallerySheet: Boolean = false,
    val showTargetSheet: Boolean = false,
    val savedSpheres: List<SavedSphereMedia> = emptyList(),

    // Stitching & Viewer
    val stitchProgress: StitchProgress = StitchProgress.Aligning,
    val viewerUri: Uri? = null,
    val viewerTitle: String = "SphereCam 360°",
)

class SphereCamViewModel(application: Application) : AndroidViewModel(application) {

    private val frameCache = FrameCacheStore(application)
    private val settingsStore = SettingsStore(application)
    private val _uiState = MutableStateFlow(
        settingsStore.load().let { saved ->
            SphereCamUiState(
                outputResolution = saved.outputResolution,
                featureAlignmentEnabled = saved.featureAlignmentEnabled,
                autoCaptureEnabled = saved.autoCaptureEnabled,
            )
        },
    )
    val uiState: StateFlow<SphereCamUiState> = _uiState.asStateFlow()

    private var activeSessionDir: File? = null
    private var anchorAzimuthDeg: Double = 0.0
    private var referenceLuma: Double? = null
    private var lastCaptureElapsedMs: Long = 0L
    private var stitchJob: Job? = null

    fun onPermissionResult(granted: Boolean, permanentlyDenied: Boolean) {
        _uiState.update { state ->
            state.copy(
                hasCameraPermission = granted,
                permissionRequestedOnce = true,
                permissionPermanentlyDenied = !granted && permanentlyDenied,
                cameraBindTrigger = if (granted && !state.hasCameraPermission) {
                    state.cameraBindTrigger + 1
                } else {
                    state.cameraBindTrigger
                },
            )
        }
    }

    fun syncPermissionState(granted: Boolean) {
        _uiState.update { state ->
            if (state.hasCameraPermission == granted) {
                state
            } else {
                state.copy(
                    hasCameraPermission = granted,
                    permissionPermanentlyDenied = if (granted) false else state.permissionPermanentlyDenied,
                    cameraBindTrigger = if (granted) state.cameraBindTrigger + 1 else state.cameraBindTrigger,
                )
            }
        }
    }

    fun onLensMetadataLoaded(metadata: CameraLensMetadata) {
        _uiState.update { state ->
            val report = computeReport(
                metadata = metadata,
                displayRotationDeg = state.displayRotationDeg,
                viewportWidthPx = state.viewportWidthPx,
                viewportHeightPx = state.viewportHeightPx,
            )
            state.copy(lensMetadata = metadata, fovReport = report)
        }
    }

    fun onCameraStatusChanged(status: CameraSessionStatus) {
        _uiState.update { it.copy(cameraStatus = status) }
    }

    fun onDisplayRotationChanged(rotationDeg: Int) {
        _uiState.update { state ->
            if (state.displayRotationDeg == rotationDeg) {
                state
            } else {
                val report = state.lensMetadata?.let { meta ->
                    computeReport(
                        metadata = meta,
                        displayRotationDeg = rotationDeg,
                        viewportWidthPx = state.viewportWidthPx,
                        viewportHeightPx = state.viewportHeightPx,
                    )
                }
                state.copy(
                    displayRotationDeg = rotationDeg,
                    fovReport = report,
                    cameraBindTrigger = state.cameraBindTrigger + 1,
                )
            }
        }
    }

    fun onViewportSizeChanged(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        _uiState.update { state ->
            if (state.viewportWidthPx == widthPx && state.viewportHeightPx == heightPx) {
                state
            } else {
                val report = state.lensMetadata?.let { meta ->
                    computeReport(
                        metadata = meta,
                        displayRotationDeg = state.displayRotationDeg,
                        viewportWidthPx = widthPx,
                        viewportHeightPx = heightPx,
                    )
                }
                state.copy(
                    viewportWidthPx = widthPx,
                    viewportHeightPx = heightPx,
                    fovReport = report,
                )
            }
        }
    }

    fun onOrientationUpdated(
        snapshot: OrientationSnapshot,
        cameraController: SphereCameraController,
        lookupMatrixAtTimestamp: (Long) -> DoubleArray? = { null },
    ) {
        val state = _uiState.value
        if (state.phase != CapturePhase.CAPTURING) {
            _uiState.update { it.copy(orientation = snapshot) }
            return
        }

        val aiming = computeAimingStatus(state.targets, snapshot)
        _uiState.update {
            it.copy(
                orientation = snapshot,
                aimingStatus = aiming,
            )
        }

        val now = SystemClock.elapsedRealtime()
        if (state.autoCaptureEnabled &&
            !state.isCaptureInFlight &&
            snapshot.hasValidReading &&
            aiming.isAlignedToUncaptured &&
            snapshot.isSteady &&
            (now - lastCaptureElapsedMs) >= AUTO_CAPTURE_COOLDOWN_MS
        ) {
            val targetId = aiming.nearestUncaptured?.id ?: return
            triggerFrameCapture(
                targetId = targetId,
                fallbackMatrix = snapshot.worldFromCamMatrix.copyOf(),
                cameraController = cameraController,
                lookupMatrixAtTimestamp = lookupMatrixAtTimestamp,
            )
        }
    }

    fun onLiveLumaUpdated(luma: Double) {
        val ref = referenceLuma ?: return
        val state = _uiState.value
        if (state.phase != CapturePhase.CAPTURING) return
        val changed = SphereCameraController.hasSignificantLightingChange(ref, luma)
        if (changed != state.lightingChangedWarning) {
            _uiState.update { it.copy(lightingChangedWarning = changed) }
        }
    }

    fun startCaptureSession(cameraController: SphereCameraController) {
        val state = _uiState.value
        val fov = state.fovReport ?: return
        if (!state.orientation.sensorAvailable) {
            _uiState.update {
                it.copy(captureErrorBanner = "Rotation sensor unavailable on this device.")
            }
            return
        }

        cameraController.unlockExposureWhiteBalanceAndFocus()
        frameCache.clearOldSessions()

        val sessionId = "session_${System.currentTimeMillis()}"
        activeSessionDir = frameCache.createSessionDir(sessionId)
        referenceLuma = null
        lastCaptureElapsedMs = 0L

        anchorAzimuthDeg = state.orientation.azimuthDeg
        val generatedTargets = SphereProjectionMath.generateSphereTargets(
            captureHFovDeg = fov.captureFov.horizontalDeg,
            captureVFovDeg = fov.captureFov.verticalDeg,
            anchorAzimuthDeg = anchorAzimuthDeg,
            overlapFraction = 0.30,
        )
        val aiming = computeAimingStatus(generatedTargets, state.orientation)

        _uiState.update {
            it.copy(
                phase = CapturePhase.CAPTURING,
                targets = generatedTargets,
                capturedFrames = emptyList(),
                aimingStatus = aiming,
                isCaptureInFlight = false,
                exposureLocked = false,
                lightingChangedWarning = false,
                captureErrorBanner = null,
                showDebugHud = false,
            )
        }
    }

    fun triggerManualShutter(
        cameraController: SphereCameraController,
        lookupMatrixAtTimestamp: (Long) -> DoubleArray? = { null },
    ) {
        val state = _uiState.value
        if (state.phase != CapturePhase.CAPTURING || state.isCaptureInFlight) return

        val aiming = state.aimingStatus
        val targetId = when {
            aiming.nearestUncaptured != null && aiming.nearestUncapturedAngleDeg <= 14.0 -> {
                aiming.nearestUncaptured.id
            }

            aiming.nearestCaptured != null && aiming.nearestCapturedAngleDeg <= 6.0 -> {
                aiming.nearestCaptured.id
            }

            else -> -1 // Extra free-angle fill frame
        }
        triggerFrameCapture(
            targetId = targetId,
            fallbackMatrix = state.orientation.worldFromCamMatrix.copyOf(),
            cameraController = cameraController,
            lookupMatrixAtTimestamp = lookupMatrixAtTimestamp,
        )
    }

    fun retakeCurrentTarget(
        cameraController: SphereCameraController,
        lookupMatrixAtTimestamp: (Long) -> DoubleArray? = { null },
    ) {
        val state = _uiState.value
        val capturedTarget = state.aimingStatus.nearestCaptured ?: return
        if (state.aimingStatus.nearestCapturedAngleDeg > 7.0) return

        // Remove old frame for this target and re-open target for capture
        val existingFrame = state.capturedFrames.find { it.targetId == capturedTarget.id }
        if (existingFrame != null) {
            frameCache.deleteFileQuietly(existingFrame.filePath)
        }
        val updatedFrames = state.capturedFrames.filterNot { it.targetId == capturedTarget.id }
        val updatedTargets = state.targets.map {
            if (it.id == capturedTarget.id) it.copy(isCaptured = false) else it
        }
        val updatedAiming = computeAimingStatus(updatedTargets, state.orientation)

        _uiState.update {
            it.copy(
                targets = updatedTargets,
                capturedFrames = updatedFrames,
                aimingStatus = updatedAiming,
            )
        }
        triggerFrameCapture(
            targetId = capturedTarget.id,
            fallbackMatrix = state.orientation.worldFromCamMatrix.copyOf(),
            cameraController = cameraController,
            lookupMatrixAtTimestamp = lookupMatrixAtTimestamp,
        )
    }

    private fun triggerFrameCapture(
        targetId: Int,
        fallbackMatrix: DoubleArray,
        cameraController: SphereCameraController,
        lookupMatrixAtTimestamp: (Long) -> DoubleArray?,
    ) {
        val sessionDir = activeSessionDir ?: return
        val fov = _uiState.value.fovReport ?: return

        lastCaptureElapsedMs = SystemClock.elapsedRealtime()
        _uiState.update { it.copy(isCaptureInFlight = true, captureErrorBanner = null) }

        val tanHalfH = tan(Math.toRadians(fov.captureFov.horizontalDeg / 2.0))
        val tanHalfV = tan(Math.toRadians(fov.captureFov.verticalDeg / 2.0))
        val meanLumaAtCapture = cameraController.currentMeanLuma()

        cameraController.captureFrame(
            onSuccess = { payload: CapturedImagePayload ->
                val exactCaptureMatrix =
                    lookupMatrixAtTimestamp(payload.sensorTimestampNs) ?: fallbackMatrix
                viewModelScope.launch {
                    try {
                        val frameId = "f_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
                        val savedDims = withContext(Dispatchers.IO) {
                            frameCache.saveUprightJpegFrame(
                                sessionDir = sessionDir,
                                frameId = frameId,
                                jpegBytes = payload.jpegBytes,
                                rotationDegrees = payload.rotationDegrees,
                                maxLongEdgePx = 2048,
                            )
                        }

                        // Apply yaw anchor offset so starting direction sits at equirectangular center
                        val anchoredMatrix = SphereProjectionMath.applyWorldYawOffset(
                            worldFromCam = exactCaptureMatrix,
                            yawOffsetRad = Math.toRadians(anchorAzimuthDeg),
                        )

                        val record = CapturedFrameRecord(
                            frameId = frameId,
                            targetId = targetId,
                            filePath = savedDims.filePath,
                            width = savedDims.width,
                            height = savedDims.height,
                            worldFromCamMatrix = anchoredMatrix,
                            tanHalfHFov = tanHalfH,
                            tanHalfVFov = tanHalfV,
                            meanLuma = meanLumaAtCapture,
                            timestampMs = System.currentTimeMillis(),
                        )

                        val wasFirstFrame = _uiState.value.capturedFrames.isEmpty()
                        if (wasFirstFrame) {
                            referenceLuma = meanLumaAtCapture
                            cameraController.lockExposureWhiteBalanceAndFocus()
                        }

                        _uiState.update { state ->
                            val replacedFrames = if (targetId >= 0) {
                                state.capturedFrames.filterNot { it.targetId == targetId } + record
                            } else {
                                state.capturedFrames + record
                            }
                            val updatedTargets = state.targets.map { t ->
                                if (t.id == targetId) t.copy(isCaptured = true) else t
                            }
                            val updatedAiming = computeAimingStatus(updatedTargets, state.orientation)
                            state.copy(
                                capturedFrames = replacedFrames,
                                targets = updatedTargets,
                                aimingStatus = updatedAiming,
                                isCaptureInFlight = false,
                                shutterFlashTick = state.shutterFlashTick + 1,
                                exposureLocked = state.exposureLocked || wasFirstFrame,
                            )
                        }

                        withContext(Dispatchers.IO) {
                            frameCache.writeSessionManifest(sessionDir, _uiState.value.capturedFrames)
                        }
                    } catch (e: Exception) {
                        _uiState.update {
                            it.copy(
                                isCaptureInFlight = false,
                                captureErrorBanner = e.localizedMessage ?: "Failed to save frame.",
                            )
                        }
                    }
                }
            },
            onError = { errMsg ->
                _uiState.update {
                    it.copy(
                        isCaptureInFlight = false,
                        captureErrorBanner = errMsg,
                    )
                }
            },
        )
    }

    fun finishAndStitch(cameraController: SphereCameraController) {
        val state = _uiState.value
        val frames = state.capturedFrames
        if (frames.isEmpty() || state.phase == CapturePhase.STITCHING) return

        cameraController.unlockExposureWhiteBalanceAndFocus()
        referenceLuma = null

        val sessionDir = activeSessionDir ?: frameCache.createSessionDir("stitch_${System.currentTimeMillis()}")
        val resolution = state.outputResolution
        val runAlignment = state.featureAlignmentEnabled

        _uiState.update {
            it.copy(
                phase = CapturePhase.STITCHING,
                stitchProgress = if (runAlignment) StitchProgress.Aligning else StitchProgress.Projecting(0, 1),
                captureErrorBanner = null,
            )
        }

        stitchJob?.cancel()
        stitchJob = viewModelScope.launch {
            val rawStitchedFile = File(sessionDir, "stitched_raw.jpg")
            try {
                val uri = withContext(Dispatchers.Default) {
                    val refinedFrames = if (runAlignment && frames.size >= 2) {
                        _uiState.update { it.copy(stitchProgress = StitchProgress.Aligning) }
                        OverlapAlignmentRefiner.refineOrientations(frames)
                    } else {
                        frames
                    }

                    runInterruptible {
                        EquirectangularStitcher.stitchToJpegFile(
                            records = refinedFrames,
                            outputWidth = resolution.width,
                            outputHeight = resolution.height,
                            outputFile = rawStitchedFile,
                        ) { progress ->
                            _uiState.update { it.copy(stitchProgress = progress) }
                        }
                    }

                    withContext(Dispatchers.IO) {
                        val savedUri = MediaStoreSphereSaver.saveJpegWithGpanoXmp(
                            context = getApplication(),
                            rawStitchedJpeg = rawStitchedFile,
                            widthPx = resolution.width,
                            heightPx = resolution.height,
                            poseHeadingDeg = 0.0,
                        )
                        frameCache.clearSession(sessionDir)
                        activeSessionDir = null
                        savedUri
                    }
                }

                _uiState.update {
                    it.copy(
                        phase = CapturePhase.VIEWING,
                        viewerUri = uri,
                        viewerTitle = "SphereCam (${resolution.width}×${resolution.height})",
                        targets = emptyList(),
                        capturedFrames = emptyList(),
                        exposureLocked = false,
                        lightingChangedWarning = false,
                        showTargetSheet = false,
                    )
                }
            } catch (_: CancellationException) {
                frameCache.deleteFileQuietly(rawStitchedFile.absolutePath)
                _uiState.update { it.copy(phase = CapturePhase.IDLE) }
            } catch (_: OutOfMemoryError) {
                frameCache.deleteFileQuietly(rawStitchedFile.absolutePath)
                _uiState.update {
                    it.copy(
                        phase = CapturePhase.IDLE,
                        captureErrorBanner =
                            "Not enough memory to stitch ${resolution.width}×${resolution.height}. Try 8K or 6K in Settings.",
                    )
                }
            } catch (e: Exception) {
                frameCache.deleteFileQuietly(rawStitchedFile.absolutePath)
                _uiState.update {
                    it.copy(
                        phase = CapturePhase.IDLE,
                        captureErrorBanner = "Stitching failed: ${e.localizedMessage ?: "unknown error"}",
                    )
                }
            }
        }
    }

    fun cancelCaptureSession(cameraController: SphereCameraController) {
        stitchJob?.cancel()
        cameraController.unlockExposureWhiteBalanceAndFocus()
        referenceLuma = null
        activeSessionDir?.let { frameCache.clearSession(it) }
        activeSessionDir = null
        _uiState.update {
            it.copy(
                phase = CapturePhase.IDLE,
                targets = emptyList(),
                capturedFrames = emptyList(),
                isCaptureInFlight = false,
                exposureLocked = false,
                lightingChangedWarning = false,
                captureErrorBanner = null,
                showTargetSheet = false,
            )
        }
    }

    fun openTargetSheet() {
        _uiState.update { it.copy(showTargetSheet = true) }
    }

    fun closeTargetSheet() {
        _uiState.update { it.copy(showTargetSheet = false) }
    }

    fun markTargetForRetake(targetId: Int) {
        val state = _uiState.value
        val existingFrame = state.capturedFrames.find { it.targetId == targetId }
        if (existingFrame != null) {
            frameCache.deleteFileQuietly(existingFrame.filePath)
        }
        val updatedFrames = state.capturedFrames.filterNot { it.targetId == targetId }
        val updatedTargets = state.targets.map { target ->
            if (target.id == targetId) target.copy(isCaptured = false) else target
        }
        val updatedAiming = computeAimingStatus(updatedTargets, state.orientation)
        _uiState.update {
            it.copy(
                targets = updatedTargets,
                capturedFrames = updatedFrames,
                aimingStatus = updatedAiming,
                showTargetSheet = false,
            )
        }
        activeSessionDir?.let { sessionDir ->
            viewModelScope.launch(Dispatchers.IO) {
                frameCache.writeSessionManifest(sessionDir, updatedFrames)
            }
        }
    }

    fun openGallerySheet() {
        _uiState.update { it.copy(showGallerySheet = true) }
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                MediaStoreSphereSaver.listSavedSpheres(getApplication())
            }
            _uiState.update { it.copy(savedSpheres = items) }
        }
    }

    fun closeGallerySheet() {
        _uiState.update { it.copy(showGallerySheet = false) }
    }

    fun deleteSavedSphere(item: SavedSphereMedia) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                MediaStoreSphereSaver.deleteSavedSphere(getApplication(), item.uri)
            }
            if (deleted) {
                val items = withContext(Dispatchers.IO) {
                    MediaStoreSphereSaver.listSavedSpheres(getApplication())
                }
                _uiState.update { it.copy(savedSpheres = items) }
            }
        }
    }

    fun openSphereInViewer(item: SavedSphereMedia) {
        _uiState.update {
            it.copy(
                showGallerySheet = false,
                phase = CapturePhase.VIEWING,
                viewerUri = item.uri,
                viewerTitle = item.displayName,
            )
        }
    }

    fun closeViewer() {
        _uiState.update {
            it.copy(
                phase = CapturePhase.IDLE,
                viewerUri = null,
                cameraBindTrigger = it.cameraBindTrigger + 1,
            )
        }
    }

    fun openSettingsSheet() {
        _uiState.update { it.copy(showSettingsSheet = true) }
    }

    fun closeSettingsSheet() {
        _uiState.update { it.copy(showSettingsSheet = false) }
    }

    fun setOutputResolution(res: SphereOutputResolution) {
        settingsStore.saveResolution(res)
        _uiState.update { it.copy(outputResolution = res) }
    }

    fun setFeatureAlignmentEnabled(enabled: Boolean) {
        settingsStore.saveFeatureAlignment(enabled)
        _uiState.update { it.copy(featureAlignmentEnabled = enabled) }
    }

    fun setAutoCaptureEnabled(enabled: Boolean) {
        settingsStore.saveAutoCapture(enabled)
        _uiState.update { it.copy(autoCaptureEnabled = enabled) }
    }

    override fun onCleared() {
        stitchJob?.cancel()
        super.onCleared()
    }

    fun toggleDebugHud() {
        _uiState.update { it.copy(showDebugHud = !it.showDebugHud) }
    }

    fun dismissParallaxTip() {
        _uiState.update { it.copy(showParallaxTip = false) }
    }

    fun dismissCaptureError() {
        _uiState.update { it.copy(captureErrorBanner = null) }
    }

    fun retryCamera() {
        _uiState.update {
            it.copy(
                cameraStatus = CameraSessionStatus.Initializing,
                cameraBindTrigger = it.cameraBindTrigger + 1,
            )
        }
    }

    private fun computeAimingStatus(
        targets: List<SphereTarget>,
        orientation: OrientationSnapshot,
    ): AimingStatus {
        if (targets.isEmpty()) return AimingStatus()
        val look = orientation.opticalAxisWorld

        var bestUncaptured: SphereTarget? = null
        var bestUncapturedAngle = 180.0
        var bestCaptured: SphereTarget? = null
        var bestCapturedAngle = 180.0

        for (t in targets) {
            val angle = SphereProjectionMath.angleBetweenDeg(look, t.worldDirection)
            if (t.isCaptured) {
                if (angle < bestCapturedAngle) {
                    bestCapturedAngle = angle
                    bestCaptured = t
                }
            } else {
                if (angle < bestUncapturedAngle) {
                    bestUncapturedAngle = angle
                    bestUncaptured = t
                }
            }
        }

        return AimingStatus(
            nearestUncaptured = bestUncaptured,
            nearestUncapturedAngleDeg = bestUncapturedAngle,
            nearestCaptured = bestCaptured,
            nearestCapturedAngleDeg = bestCapturedAngle,
            isAlignedToUncaptured = bestUncaptured != null && bestUncapturedAngle <= ALIGNMENT_TOLERANCE_DEG,
        )
    }

    private fun computeReport(
        metadata: CameraLensMetadata,
        displayRotationDeg: Int,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
    ): ComputedFovReport = CameraFovCalculator.computeFovReport(
        spec = metadata.opticalSpec,
        displayRotationDeg = displayRotationDeg,
        viewportWidthPx = viewportWidthPx,
        viewportHeightPx = viewportHeightPx,
    )

    companion object {
        private const val ALIGNMENT_TOLERANCE_DEG = 3.2
        private const val AUTO_CAPTURE_COOLDOWN_MS = 650L
    }
}
