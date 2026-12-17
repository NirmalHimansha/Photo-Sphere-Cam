package com.example.spherecam.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.spherecam.camera.CameraLensMetadata
import com.example.spherecam.camera.CameraSessionStatus
import com.example.spherecam.camera.SphereCameraController
import com.example.spherecam.math.ComputedFovReport
import com.example.spherecam.sensors.OrientationTracker
import com.example.spherecam.stitching.StitchProgress
import com.example.ui.theme.HudCardScrim
import com.example.ui.theme.HudScrim
import com.example.ui.theme.ObservatoryBorder
import com.example.ui.theme.ObservatoryNavy
import com.example.ui.theme.ObservatorySlate
import com.example.ui.theme.SphereAmber
import com.example.ui.theme.SphereCyan
import com.example.ui.theme.SphereError
import com.example.ui.theme.SphereTeal
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun SphereCamScreen(
    viewModel: SphereCamViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = remember(context) { context.findActivity() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val showRationale = activity?.let {
            ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
        } ?: true
        viewModel.onPermissionResult(
            granted = granted,
            permanentlyDenied = !granted && !showRationale,
        )
    }

    DisposableEffect(lifecycleOwner, context) {
        val checkPermission = {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA,
            ) == PackageManager.PERMISSION_GRANTED
            viewModel.syncPermissionState(granted)
        }
        checkPermission()

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                checkPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.hasCameraPermission, uiState.permissionRequestedOnce) {
        if (!uiState.hasCameraPermission && !uiState.permissionRequestedOnce) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObservatoryNavy),
    ) {
        when {
            !uiState.hasCameraPermission -> {
                CameraPermissionGate(
                    permanentlyDenied = uiState.permissionPermanentlyDenied,
                    onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    onOpenSettings = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        context.startActivity(intent)
                    },
                )
            }

            uiState.phase == CapturePhase.VIEWING && uiState.viewerUri != null -> {
                SphereViewerScreen(
                    imageUri = uiState.viewerUri!!,
                    title = uiState.viewerTitle,
                    onClose = viewModel::closeViewer,
                )
            }

            else -> {
                CameraCaptureViewfinder(
                    uiState = uiState,
                    viewModel = viewModel,
                )
            }
        }

        if (uiState.showSettingsSheet) {
            SphereSettingsSheet(
                selectedResolution = uiState.outputResolution,
                featureAlignmentEnabled = uiState.featureAlignmentEnabled,
                autoCaptureEnabled = uiState.autoCaptureEnabled,
                onSelectResolution = viewModel::setOutputResolution,
                onToggleFeatureAlignment = viewModel::setFeatureAlignmentEnabled,
                onToggleAutoCapture = viewModel::setAutoCaptureEnabled,
                onDismiss = viewModel::closeSettingsSheet,
            )
        }

        if (uiState.showGallerySheet) {
            SphereGallerySheet(
                items = uiState.savedSpheres,
                onSelectSphere = viewModel::openSphereInViewer,
                onDeleteSphere = viewModel::deleteSavedSphere,
                onDismiss = viewModel::closeGallerySheet,
            )
        }

        if (uiState.showTargetSheet && uiState.phase == CapturePhase.CAPTURING) {
            TargetCoverageRetakeSheet(
                targets = uiState.targets,
                onMarkForRetake = viewModel::markTargetForRetake,
                onDismiss = viewModel::closeTargetSheet,
            )
        }
    }
}

@Composable
private fun CameraCaptureViewfinder(
    uiState: SphereCamUiState,
    viewModel: SphereCamViewModel,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current

    val cameraController = remember(context) {
        SphereCameraController(context.applicationContext)
    }
    val orientationTracker = remember(context) {
        OrientationTracker(context.applicationContext)
    }

    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        }
    }

    // Subtle shutter flash feedback when a frame snaps
    var flashVisible by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.shutterFlashTick) {
        if (uiState.shutterFlashTick > 0) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            flashVisible = true
            delay(110)
            flashVisible = false
        }
    }

    // Keep screen awake during active capture and stitching
    DisposableEffect(view, uiState.phase) {
        view.keepScreenOn =
            uiState.phase == CapturePhase.CAPTURING || uiState.phase == CapturePhase.STITCHING
        onDispose {
            view.keepScreenOn = false
        }
    }

    BackHandler(
        enabled = uiState.phase == CapturePhase.CAPTURING || uiState.phase == CapturePhase.STITCHING,
    ) {
        viewModel.cancelCaptureSession(cameraController)
    }

    // Start/stop rotation & gyro sensors cleanly with lifecycle
    DisposableEffect(lifecycleOwner, orientationTracker) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> orientationTracker.start()
                Lifecycle.Event.ON_PAUSE -> orientationTracker.stop()
                else -> Unit
            }
        }
        orientationTracker.start()
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            orientationTracker.stop()
            cameraController.release()
        }
    }

    val sensorSnapshot by orientationTracker.snapshot.collectAsStateWithLifecycle()
    LaunchedEffect(sensorSnapshot, uiState.phase, uiState.autoCaptureEnabled) {
        viewModel.onOrientationUpdated(
            snapshot = sensorSnapshot,
            cameraController = cameraController,
            lookupMatrixAtTimestamp = orientationTracker::lookupMatrixNear,
        )
    }

    // Display rotation listener
    DisposableEffect(context, view) {
        val displayManager =
            context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val readRotationDeg = {
            val rot = view.display?.rotation ?: Surface.ROTATION_0
            SphereCameraController.surfaceRotationToDegrees(rot)
        }
        viewModel.onDisplayRotationChanged(readRotationDeg())

        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val currentDisplayId = view.display?.displayId
                if (currentDisplayId == null || currentDisplayId == displayId) {
                    viewModel.onDisplayRotationChanged(readRotationDeg())
                }
            }
        }
        displayManager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose {
            displayManager?.unregisterDisplayListener(listener)
        }
    }

    LaunchedEffect(uiState.cameraBindTrigger, lifecycleOwner) {
        val surfaceRotation = view.display?.rotation ?: Surface.ROTATION_0
        cameraController.bindCamera(
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            displayRotation = surfaceRotation,
            onLensSelected = viewModel::onLensMetadataLoaded,
            onStatusChanged = viewModel::onCameraStatusChanged,
            onLiveLumaUpdated = viewModel::onLiveLumaUpdated,
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    viewModel.onViewportSizeChanged(size.width, size.height)
                }
                .testTag("camera_preview_view"),
        )

        // AR Sphere Targets Overlay during active capture (and subtle center reticle in idle)
        val previewFov = uiState.fovReport?.previewFov
        if (previewFov != null) {
            SphereTargetsArOverlay(
                targets = if (uiState.phase == CapturePhase.CAPTURING) uiState.targets else emptyList(),
                worldFromCamMatrix = uiState.orientation.worldFromCamMatrix,
                previewHFovDeg = previewFov.horizontalDeg,
                previewVFovDeg = previewFov.verticalDeg,
                aimingStatus = uiState.aimingStatus,
                isSteady = uiState.orientation.isSteady,
                autoCaptureEnabled = uiState.autoCaptureEnabled,
            )
        }

        if (flashVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = 0.25f)),
            )
        }

        // Top gradient scrim
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(colors = listOf(HudScrim, Color.Transparent)),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar + Warnings + Optional FOV Debug Card
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TopHudBar(
                    uiState = uiState,
                    onToggleDebugHud = viewModel::toggleDebugHud,
                )

                if (uiState.phase == CapturePhase.CAPTURING) {
                    CaptureTelemetryStrip(
                        uiState = uiState,
                        onOpenTargetSheet = viewModel::openTargetSheet,
                    )
                }

                if (uiState.lightingChangedWarning && uiState.phase == CapturePhase.CAPTURING) {
                    WarningBanner(
                        text = stringResource(R.string.lighting_changed_warning),
                        accent = SphereAmber,
                    )
                }

                uiState.captureErrorBanner?.let { err ->
                    WarningBanner(
                        text = err,
                        accent = SphereError,
                        onDismiss = viewModel::dismissCaptureError,
                    )
                }

                AnimatedVisibility(
                    visible = uiState.showDebugHud,
                    enter = fadeIn() + slideInVertically { -it / 4 },
                    exit = fadeOut() + slideOutVertically { -it / 4 },
                ) {
                    FovDebugOverlayCard(
                        lensMetadata = uiState.lensMetadata,
                        fovReport = uiState.fovReport,
                        displayRotationDeg = uiState.displayRotationDeg,
                        viewportWidthPx = uiState.viewportWidthPx,
                        viewportHeightPx = uiState.viewportHeightPx,
                        cameraStatus = uiState.cameraStatus,
                    )
                }
            }

            // Bottom HUD: Camera Status / Retake / Tip / Capture Controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (val status = uiState.cameraStatus) {
                    is CameraSessionStatus.Initializing -> {
                        StatusBanner(
                            text = stringResource(R.string.camera_initializing),
                            accentColor = SphereCyan,
                            showSpinner = true,
                        )
                    }

                    is CameraSessionStatus.Interrupted -> {
                        InterruptionCard(
                            message = status.reason,
                            onRetry = viewModel::retryCamera,
                        )
                    }

                    is CameraSessionStatus.Error -> {
                        InterruptionCard(
                            message = status.message,
                            onRetry = viewModel::retryCamera,
                            isError = true,
                        )
                    }

                    is CameraSessionStatus.Active -> Unit
                }

                // Retake pill when aiming at an already-captured target
                if (uiState.phase == CapturePhase.CAPTURING &&
                    uiState.aimingStatus.nearestCaptured != null &&
                    uiState.aimingStatus.nearestCapturedAngleDeg <= 7.0 &&
                    !uiState.aimingStatus.isAlignedToUncaptured
                ) {
                    Surface(
                        color = HudCardScrim,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, SphereAmber),
                        modifier = Modifier
                            .clickable {
                                viewModel.retakeCurrentTarget(
                                    cameraController = cameraController,
                                    lookupMatrixAtTimestamp = orientationTracker::lookupMatrixNear,
                                )
                            }
                            .minimumInteractiveComponentSize()
                            .testTag("retake_target_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Replay,
                                contentDescription = stringResource(R.string.cd_retake_target),
                                tint = SphereAmber,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Retake this angle",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextPrimary,
                            )
                        }
                    }
                } else if (uiState.phase == CapturePhase.CAPTURING && uiState.aimingStatus.nearestUncaptured != null) {
                    val prompt = when {
                        uiState.aimingStatus.isAlignedToUncaptured && !uiState.orientation.isSteady ->
                            stringResource(R.string.hold_steady_prompt)
                        uiState.aimingStatus.isAlignedToUncaptured && uiState.orientation.isSteady ->
                            "Steady · Snapping…"
                        else -> stringResource(R.string.aim_target_prompt)
                    }
                    StatusBanner(
                        text = prompt,
                        accentColor = if (uiState.aimingStatus.isAlignedToUncaptured) SphereTeal else SphereCyan,
                        showSpinner = false,
                    )
                }

                AnimatedVisibility(
                    visible = uiState.showParallaxTip && uiState.phase == CapturePhase.IDLE,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                ) {
                    ParallaxTipBanner(onDismiss = viewModel::dismissParallaxTip)
                }

                // Bottom Capture Control Deck
                CaptureControlDeck(
                    uiState = uiState,
                    onOpenGallery = viewModel::openGallerySheet,
                    onOpenSettings = viewModel::openSettingsSheet,
                    onStartCapture = { viewModel.startCaptureSession(cameraController) },
                    onManualShutter = {
                        viewModel.triggerManualShutter(
                            cameraController = cameraController,
                            lookupMatrixAtTimestamp = orientationTracker::lookupMatrixNear,
                        )
                    },
                    onCancelCapture = { viewModel.cancelCaptureSession(cameraController) },
                    onFinishStitch = { viewModel.finishAndStitch(cameraController) },
                )
            }
        }

        // Modal Stitching Progress Overlay
        if (uiState.phase == CapturePhase.STITCHING) {
            StitchingOverlay(
                progress = uiState.stitchProgress,
                onCancel = { viewModel.cancelCaptureSession(cameraController) },
            )
        }
    }
}

@Composable
private fun TopHudBar(
    uiState: SphereCamUiState,
    onToggleDebugHud: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = HudCardScrim,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, ObservatoryBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Public,
                    contentDescription = null,
                    tint = SphereTeal,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
                uiState.lensMetadata?.let { meta ->
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .background(SphereTeal, CircleShape),
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "1.0x · %.0fmm eq",
                            meta.focalLength35mmEq,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = SphereTeal,
                    )
                }
            }
        }

        Surface(
            color = if (uiState.showDebugHud) SphereTeal.copy(alpha = 0.18f) else HudCardScrim,
            shape = CircleShape,
            border = BorderStroke(
                width = 1.dp,
                color = if (uiState.showDebugHud) SphereTeal else ObservatoryBorder,
            ),
        ) {
            IconButton(
                onClick = onToggleDebugHud,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("toggle_debug_hud_button"),
            ) {
                Icon(
                    imageVector = if (uiState.showDebugHud) Icons.Filled.Tune else Icons.Outlined.Tune,
                    contentDescription = stringResource(R.string.cd_toggle_debug_hud),
                    tint = if (uiState.showDebugHud) SphereTeal else TextPrimary,
                )
            }
        }
    }
}

@Composable
private fun CaptureTelemetryStrip(
    uiState: SphereCamUiState,
    onOpenTargetSheet: () -> Unit,
) {
    val capturedCount = uiState.targets.count { it.isCaptured }
    val totalTargets = uiState.targets.size.coerceAtLeast(1)
    val extraFrames = uiState.capturedFrames.count { it.targetId < 0 }
    val progress = capturedCount.toFloat() / totalTargets.toFloat()

    Surface(
        color = HudCardScrim,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ObservatoryBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenTargetSheet)
            .minimumInteractiveComponentSize()
            .testTag("capture_telemetry_strip"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        append("TARGETS $capturedCount / $totalTargets")
                        if (extraFrames > 0) append(" (+$extraFrames)")
                        append(" · Retake")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (uiState.exposureLocked) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = SphereTeal,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(R.string.exposure_locked_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = SphereTeal,
                            )
                        }
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "%.1f°/s",
                            uiState.orientation.angularSpeedDegPerSec,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (uiState.orientation.isSteady) SphereTeal else SphereAmber,
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                color = SphereTeal,
                trackColor = ObservatoryBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(999.dp)),
            )
        }
    }
}

@Composable
private fun CaptureControlDeck(
    uiState: SphereCamUiState,
    onOpenGallery: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartCapture: () -> Unit,
    onManualShutter: () -> Unit,
    onCancelCapture: () -> Unit,
    onFinishStitch: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (uiState.phase == CapturePhase.IDLE) {
            // Gallery button
            CircleHudButton(
                onClick = onOpenGallery,
                contentDescription = stringResource(R.string.cd_open_gallery),
                testTag = "gallery_button",
            ) {
                Icon(
                    imageVector = Icons.Outlined.PhotoLibrary,
                    contentDescription = stringResource(R.string.cd_open_gallery),
                    tint = TextPrimary,
                )
            }

            // Big Start Sphere Shutter Button
            val ready = uiState.cameraStatus is CameraSessionStatus.Active && uiState.fovReport != null
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .clip(CircleShape)
                    .border(3.dp, Color.White, CircleShape)
                    .padding(5.dp)
                    .clip(CircleShape)
                    .background(if (ready) SphereTeal else ObservatoryBorder)
                    .clickable(enabled = ready, onClick = onStartCapture)
                    .minimumInteractiveComponentSize()
                    .testTag("start_sphere_button"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.CameraAlt,
                    contentDescription = stringResource(R.string.cd_start_capture),
                    tint = ObservatoryNavy,
                    modifier = Modifier.size(30.dp),
                )
            }

            // Settings button
            CircleHudButton(
                onClick = onOpenSettings,
                contentDescription = stringResource(R.string.cd_open_settings_sheet),
                testTag = "settings_button",
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = stringResource(R.string.cd_open_settings_sheet),
                    tint = TextPrimary,
                )
            }
        } else if (uiState.phase == CapturePhase.CAPTURING) {
            // Cancel Capture Session
            CircleHudButton(
                onClick = onCancelCapture,
                contentDescription = stringResource(R.string.cd_cancel_capture),
                testTag = "cancel_capture_button",
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cd_cancel_capture),
                    tint = SphereError,
                )
            }

            // Manual Shutter Button (always allows snapping current angle or retaking)
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .border(3.dp, Color.White, CircleShape)
                    .padding(5.dp)
                    .clip(CircleShape)
                    .background(if (uiState.isCaptureInFlight) SphereAmber else Color.White)
                    .clickable(enabled = !uiState.isCaptureInFlight, onClick = onManualShutter)
                    .minimumInteractiveComponentSize()
                    .testTag("manual_shutter_button"),
                contentAlignment = Alignment.Center,
            ) {
                if (uiState.isCaptureInFlight) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(26.dp),
                        strokeWidth = 2.5.dp,
                        color = ObservatoryNavy,
                    )
                }
            }

            // Finish & Stitch Button
            val canFinish = uiState.capturedFrames.isNotEmpty() && !uiState.isCaptureInFlight
            val allDone = uiState.targets.isNotEmpty() && uiState.targets.all { it.isCaptured }
            Surface(
                color = when {
                    !canFinish -> HudCardScrim
                    allDone -> SphereTeal
                    else -> SphereCyan.copy(alpha = 0.25f)
                },
                shape = CircleShape,
                border = BorderStroke(
                    1.5.dp,
                    when {
                        !canFinish -> ObservatoryBorder
                        allDone -> SphereTeal
                        else -> SphereCyan
                    },
                ),
                modifier = Modifier.alpha(if (canFinish) 1f else 0.45f),
            ) {
                IconButton(
                    onClick = onFinishStitch,
                    enabled = canFinish,
                    modifier = Modifier
                        .size(56.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("finish_stitch_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = stringResource(R.string.cd_finish_stitch),
                        tint = if (allDone) ObservatoryNavy else TextPrimary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CircleHudButton(
    onClick: () -> Unit,
    contentDescription: String,
    testTag: String,
    content: @Composable () -> Unit,
) {
    Surface(
        color = HudCardScrim,
        shape = CircleShape,
        border = BorderStroke(1.dp, ObservatoryBorder),
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(52.dp)
                .minimumInteractiveComponentSize()
                .testTag(testTag),
        ) {
            content()
        }
    }
}

@Composable
private fun StitchingOverlay(
    progress: StitchProgress,
    onCancel: () -> Unit,
) {
    val fraction by animateFloatAsState(
        targetValue = when (progress) {
            is StitchProgress.Aligning -> 0.08f
            is StitchProgress.Projecting -> {
                val p = progress.completedTiles.toFloat() / progress.totalTiles.coerceAtLeast(1)
                0.10f + p * 0.80f
            }
            is StitchProgress.Saving -> 0.95f
        },
        label = "stitchProgress",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObservatoryNavy.copy(alpha = 0.88f))
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = ObservatorySlate,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, ObservatoryBorder),
            modifier = Modifier.widthIn(max = 380.dp).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                CircularProgressIndicator(color = SphereTeal)
                Text(
                    text = stringResource(R.string.stitching_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = when (progress) {
                        is StitchProgress.Aligning -> stringResource(R.string.stitching_aligning)
                        is StitchProgress.Projecting -> stringResource(
                            R.string.stitching_projecting,
                            progress.completedTiles,
                            progress.totalTiles,
                        )
                        is StitchProgress.Saving -> stringResource(R.string.stitching_saving)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center,
                )
                LinearProgressIndicator(
                    progress = { fraction },
                    color = SphereTeal,
                    trackColor = ObservatoryBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                )
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("cancel_stitch_button"),
                ) {
                    Text(
                        text = "Cancel",
                        color = TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun WarningBanner(
    text: String,
    accent: Color,
    onDismiss: (() -> Unit)? = null,
) {
    Surface(
        color = HudCardScrim,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.75f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
                modifier = Modifier.weight(1f),
            )
            if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.cd_dismiss_tip),
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FovDebugOverlayCard(
    lensMetadata: CameraLensMetadata?,
    fovReport: ComputedFovReport?,
    displayRotationDeg: Int,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    cameraStatus: CameraSessionStatus,
) {
    Surface(
        color = HudCardScrim,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, ObservatoryBorder),
        modifier = Modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .testTag("fov_debug_card"),
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.hud_title_fov),
                    style = MaterialTheme.typography.labelMedium,
                    color = SphereTeal,
                )
                Surface(
                    color = SphereCyan.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.hud_milestone_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = SphereCyan,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            HorizontalDivider(color = ObservatoryBorder.copy(alpha = 0.65f))

            if (lensMetadata == null || fovReport == null) {
                Text(
                    text = "Reading CameraCharacteristics…",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary,
                )
            } else {
                TelemetryRow(
                    label = "CAPTURE FOV (4:3)",
                    value = String.format(
                        Locale.US,
                        "H %.1f° × V %.1f° (D %.1f°)",
                        fovReport.captureFov.horizontalDeg,
                        fovReport.captureFov.verticalDeg,
                        fovReport.captureFov.diagonalDeg,
                    ),
                    highlight = true,
                )
                TelemetryRow(
                    label = "PREVIEW FOV",
                    value = String.format(
                        Locale.US,
                        "H %.1f° × V %.1f° (%dx%d)",
                        fovReport.previewFov.horizontalDeg,
                        fovReport.previewFov.verticalDeg,
                        viewportWidthPx,
                        viewportHeightPx,
                    ),
                )
                TelemetryRow(
                    label = "FOCAL LENGTH",
                    value = String.format(
                        Locale.US,
                        "%.2f mm (%.1f mm 35eq)",
                        fovReport.focalLengthMm,
                        fovReport.focalLength35mmEq,
                    ),
                )
                TelemetryRow(
                    label = "ACTIVE SENSOR",
                    value = String.format(
                        Locale.US,
                        "%.2f × %.2f mm (%dx%d)",
                        fovReport.activeSensorWidthMm,
                        fovReport.activeSensorHeightMm,
                        lensMetadata.opticalSpec.activeArrayWidth,
                        lensMetadata.opticalSpec.activeArrayHeight,
                    ),
                )
                TelemetryRow(
                    label = "ORIENTATION",
                    value = "Sensor ${lensMetadata.opticalSpec.sensorOrientationDeg}° · Disp $displayRotationDeg° · Rel ${fovReport.relativeRotationDeg}°",
                )
                TelemetryRow(
                    label = "LENS / CAM ID",
                    value = buildString {
                        append("ID ${lensMetadata.cameraId}")
                        if (lensMetadata.physicalCameraIds.isNotEmpty()) {
                            append(" [phys:${lensMetadata.physicalCameraIds.joinToString(",")}]")
                        }
                        append(" · 1/${lensMetadata.rearCamerasDetected} rear")
                    },
                )
                TelemetryRow(
                    label = "CAPABILITIES",
                    value = "${lensMetadata.hardwareLevelLabel} · AE-Lock:${yesNo(lensMetadata.supportsManualExposureLock)} · AWB-Lock:${yesNo(lensMetadata.supportsManualAwbLock)}",
                )
                TelemetryRow(
                    label = "30% OVERLAP EST",
                    value = "~${fovReport.estimatedSphereTargets} sphere targets · Status: ${statusLabel(cameraStatus)}",
                )
            }
        }
    }
}

@Composable
private fun TelemetryRow(
    label: String,
    value: String,
    highlight: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(
            text = value,
            style = if (highlight) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
            color = if (highlight) TextPrimary else TextPrimary.copy(alpha = 0.88f),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun ParallaxTipBanner(onDismiss: () -> Unit) {
    Surface(
        color = HudCardScrim,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, SphereTeal.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = SphereTeal,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.tip_parallax),
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cd_dismiss_tip),
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusBanner(
    text: String,
    accentColor: Color,
    showSpinner: Boolean,
) {
    Surface(
        color = HudCardScrim,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showSpinner) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = accentColor,
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
            )
        }
    }
}

@Composable
private fun InterruptionCard(
    message: String,
    onRetry: () -> Unit,
    isError: Boolean = false,
) {
    val accent = if (isError) SphereError else SphereAmber
    Surface(
        color = HudCardScrim,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = accent,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                )
            }
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = ObservatoryNavy,
                ),
                modifier = Modifier
                    .align(Alignment.End)
                    .minimumInteractiveComponentSize()
                    .testTag("retry_camera_button"),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.action_retry_camera))
            }
        }
    }
}

@Composable
private fun CameraPermissionGate(
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = ObservatorySlate,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, ObservatoryBorder),
            modifier = Modifier.widthIn(max = 420.dp),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .background(SphereTeal.copy(alpha = 0.14f), CircleShape)
                        .border(1.dp, SphereTeal.copy(alpha = 0.5f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = null,
                        tint = SphereTeal,
                        modifier = Modifier.size(30.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.permission_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    textAlign = TextAlign.Center,
                )

                Text(
                    text = if (permanentlyDenied) {
                        stringResource(R.string.permission_denied_permanently)
                    } else {
                        stringResource(R.string.permission_rationale)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center,
                )

                Button(
                    onClick = if (permanentlyDenied) onOpenSettings else onRequestPermission,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SphereTeal,
                        contentColor = ObservatoryNavy,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("grant_camera_permission_button"),
                ) {
                    Text(
                        text = if (permanentlyDenied) {
                            stringResource(R.string.action_open_settings)
                        } else {
                            stringResource(R.string.action_grant_camera)
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

private fun yesNo(flag: Boolean): String = if (flag) "Yes" else "No"

private fun statusLabel(status: CameraSessionStatus): String = when (status) {
    is CameraSessionStatus.Active -> "Active"
    is CameraSessionStatus.Initializing -> "Starting"
    is CameraSessionStatus.Interrupted -> "Interrupted"
    is CameraSessionStatus.Error -> "Error"
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
