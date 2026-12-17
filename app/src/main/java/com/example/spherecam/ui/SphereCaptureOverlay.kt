package com.example.spherecam.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.spherecam.math.SphereProjectionMath
import com.example.spherecam.math.SphereTarget
import com.example.ui.theme.SphereAmber
import com.example.ui.theme.SphereCyan
import com.example.ui.theme.SphereTeal
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

data class AimingStatus(
    val nearestUncaptured: SphereTarget? = null,
    val nearestUncapturedAngleDeg: Double = 180.0,
    val nearestCaptured: SphereTarget? = null,
    val nearestCapturedAngleDeg: Double = 180.0,
    val isAlignedToUncaptured: Boolean = false,
)

/**
 * AR-style sphere target overlay projected onto the live camera viewfinder.
 * Draws uncaptured target rings, captured check dots, active alignment ring,
 * steadiness indicator, and off-screen directional guidance arrow.
 */
@Composable
fun SphereTargetsArOverlay(
    targets: List<SphereTarget>,
    worldFromCamMatrix: DoubleArray,
    previewHFovDeg: Double,
    previewVFovDeg: Double,
    aimingStatus: AimingStatus,
    isSteady: Boolean,
    autoCaptureEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f || previewHFovDeg <= 1.0 || previewVFovDeg <= 1.0) return@Canvas

        val center = Offset(w / 2f, h / 2f)
        val alignmentRingRadiusPx = 28.dp.toPx()

        // 1. Project and draw all visible targets
        for (target in targets) {
            val proj = SphereProjectionMath.projectWorldDirectionToScreen(
                targetWorldDir = target.worldDirection,
                currentWorldFromCam = worldFromCamMatrix,
                previewHFovDeg = previewHFovDeg,
                previewVFovDeg = previewVFovDeg,
                viewWidthPx = w,
                viewHeightPx = h,
            )
            if (!proj.inFrontOfCamera) continue
            if (proj.xPx < -60f || proj.xPx > w + 60f || proj.yPx < -60f || proj.yPx > h + 60f) {
                continue
            }

            val pt = Offset(proj.xPx, proj.yPx)
            val isNearestUncaptured = aimingStatus.nearestUncaptured?.id == target.id

            if (target.isCaptured) {
                // Captured target: calm emerald-teal dot with subtle halo
                drawCircle(
                    color = SphereTeal.copy(alpha = 0.22f),
                    radius = 12.dp.toPx(),
                    center = pt,
                )
                drawCircle(
                    color = SphereTeal.copy(alpha = 0.85f),
                    radius = 5.5.dp.toPx(),
                    center = pt,
                )
            } else {
                val dotRadius = if (isNearestUncaptured) 14.dp.toPx() else 10.dp.toPx()
                val ringColor = when {
                    isNearestUncaptured && aimingStatus.isAlignedToUncaptured -> Color.White
                    isNearestUncaptured -> SphereCyan
                    else -> Color.White.copy(alpha = 0.65f)
                }

                // Subtle guide tether from center reticle to nearest visible uncaptured target
                if (isNearestUncaptured && proj.angleFromCenterDeg > 3.0) {
                    drawLine(
                        color = SphereCyan.copy(alpha = 0.35f),
                        start = center,
                        end = pt,
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }

                drawCircle(
                    color = ringColor.copy(alpha = 0.16f),
                    radius = dotRadius,
                    center = pt,
                )
                drawCircle(
                    color = ringColor,
                    radius = dotRadius,
                    center = pt,
                    style = Stroke(width = if (isNearestUncaptured) 2.2.dp.toPx() else 1.5.dp.toPx()),
                )
                drawCircle(
                    color = ringColor,
                    radius = if (isNearestUncaptured) 4.5.dp.toPx() else 3.dp.toPx(),
                    center = pt,
                )
            }
        }

        // 2. Center capture alignment ring
        val ringColor = when {
            aimingStatus.isAlignedToUncaptured && isSteady -> SphereTeal
            aimingStatus.isAlignedToUncaptured -> SphereAmber
            else -> Color.White.copy(alpha = 0.65f)
        }
        drawCircle(
            color = ringColor,
            radius = alignmentRingRadiusPx,
            center = center,
            style = Stroke(
                width = if (aimingStatus.isAlignedToUncaptured) 3.dp.toPx() else 1.75.dp.toPx(),
            ),
        )

        // Inner progress/steadiness arc when aligned to an uncaptured target
        if (aimingStatus.isAlignedToUncaptured && autoCaptureEnabled) {
            drawArc(
                color = if (isSteady) SphereTeal else SphereAmber,
                startAngle = -90f,
                sweepAngle = if (isSteady) 360f else 150f,
                useCenter = false,
                topLeft = Offset(
                    center.x - alignmentRingRadiusPx - 6.dp.toPx(),
                    center.y - alignmentRingRadiusPx - 6.dp.toPx(),
                ),
                size = androidx.compose.ui.geometry.Size(
                    (alignmentRingRadiusPx + 6.dp.toPx()) * 2f,
                    (alignmentRingRadiusPx + 6.dp.toPx()) * 2f,
                ),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
            )
        }

        // 3. Off-screen directional arrow toward nearest uncaptured target when far off-center
        val next = aimingStatus.nearestUncaptured
        if (next != null && aimingStatus.nearestUncapturedAngleDeg > 20.0) {
            val camRay = SphereProjectionMath.transposeMultiplyMat3Vec(
                worldFromCamMatrix,
                next.worldDirection,
            )
            // Direction in screen XY plane (+x right, +y down)
            val screenAngle = atan2(camRay.y, camRay.x)
            val orbitRadius = min(w, h) * 0.28f
            val arrowTip = Offset(
                x = center.x + (orbitRadius * cos(screenAngle)).toFloat(),
                y = center.y + (orbitRadius * sin(screenAngle)).toFloat(),
            )
            val arrowBack = 14.dp.toPx()
            val arrowWing = 9.dp.toPx()
            val cosA = cos(screenAngle).toFloat()
            val sinA = sin(screenAngle).toFloat()

            val p1 = arrowTip
            val p2 = Offset(
                arrowTip.x - arrowBack * cosA + arrowWing * sinA,
                arrowTip.y - arrowBack * sinA - arrowWing * cosA,
            )
            val p3 = Offset(
                arrowTip.x - arrowBack * cosA - arrowWing * sinA,
                arrowTip.y - arrowBack * sinA + arrowWing * cosA,
            )

            val path = Path().apply {
                moveTo(p1.x, p1.y)
                lineTo(p2.x, p2.y)
                lineTo(p3.x, p3.y)
                close()
            }
            drawPath(path = path, color = SphereCyan.copy(alpha = 0.85f))
        }
    }
}
