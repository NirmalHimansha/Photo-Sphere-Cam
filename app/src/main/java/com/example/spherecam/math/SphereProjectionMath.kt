package com.example.spherecam.math

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class Vec3(val x: Double, val y: Double, val z: Double) {
    fun dot(other: Vec3): Double = x * other.x + y * other.y + z * other.z

    fun length(): Double = sqrt(x * x + y * y + z * z)

    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-12) Vec3(x / len, y / len, z / len) else Vec3(0.0, 1.0, 0.0)
    }
}

data class CameraSamplePoint(
    val pixelX: Double,
    val pixelY: Double,
    val normX: Double,
    val normY: Double,
    val weight: Double,
)

data class ProjectedScreenPoint(
    val xPx: Float,
    val yPx: Float,
    val angleFromCenterDeg: Double,
    val inFrontOfCamera: Boolean,
)

data class SphereTarget(
    val id: Int,
    val ringIndex: Int,
    val elevationDeg: Double,
    val azimuthDeg: Double,
    val worldDirection: Vec3,
    val isCaptured: Boolean = false,
)

/**
 * Pure Kotlin geometric and equirectangular projection engine for SphereCam.
 *
 * Coordinate conventions:
 * - World space: +Z is Up (zenith), +Y is Forward (equirectangular center, u = W/2), +X is Right.
 * - Camera space: +X is image right, +Y is image down, +Z is optical forward ray.
 * - Rotation matrix `worldFromCam` is row-major 3x3 (length 9): `worldVec = R * camVec`.
 */
object SphereProjectionMath {

    /**
     * Converts Android `SensorManager.getRotationMatrixFromVector` (world_from_device, where
     * device axes are +X right, +Y top, +Z out of screen) into `world_from_cam`
     * (camera axes: +X right, +Y down, +Z optical axis out the back of phone).
     */
    fun deviceRotationToCameraWorldMatrix(worldFromDevice: DoubleArray): DoubleArray {
        require(worldFromDevice.size == 9) { "Expected 3x3 row-major matrix" }
        return doubleArrayOf(
            worldFromDevice[0], -worldFromDevice[1], -worldFromDevice[2],
            worldFromDevice[3], -worldFromDevice[4], -worldFromDevice[5],
            worldFromDevice[6], -worldFromDevice[7], -worldFromDevice[8],
        )
    }

    /**
     * Rotates a 3x3 matrix around world Z by `-yawRad` so that the reference yaw becomes +Y (center).
     */
    fun applyWorldYawOffset(worldFromCam: DoubleArray, yawOffsetRad: Double): DoubleArray {
        val c = cos(-yawOffsetRad)
        val s = sin(-yawOffsetRad)
        // Rz(-yawOffset) = [c, -s, 0; s, c, 0; 0, 0, 1]
        val rz = doubleArrayOf(
            c, -s, 0.0,
            s, c, 0.0,
            0.0, 0.0, 1.0,
        )
        return multiplyMat3(rz, worldFromCam)
    }

    /**
     * Extracts the azimuth (in radians, 0 along +Y, +PI/2 along +X) of the camera's optical axis.
     */
    fun opticalAxisAzimuthRad(worldFromCam: DoubleArray): Double {
        val forward = getOpticalAxisWorld(worldFromCam)
        return atan2(forward.x, forward.y)
    }

    /**
     * Returns the unit world direction of the camera's center optical ray (0, 0, 1 in cam space).
     */
    fun getOpticalAxisWorld(worldFromCam: DoubleArray): Vec3 =
        Vec3(worldFromCam[2], worldFromCam[5], worldFromCam[8]).normalized()

    /**
     * Builds a camera-to-world matrix pointing toward [azimuthRad] (0 = +Y, +PI/2 = +X)
     * and [elevationRad] (0 = horizon, +PI/2 = zenith), with zero roll around optical axis.
     */
    fun lookAtWorldFromCamMatrix(azimuthRad: Double, elevationRad: Double): DoubleArray {
        val cosEl = cos(elevationRad)
        val fwd = Vec3(
            cosEl * sin(azimuthRad),
            cosEl * cos(azimuthRad),
            sin(elevationRad),
        ).normalized()

        // World up (0, 0, 1); handle poles cleanly
        val upRef = if (abs(fwd.z) > 0.999) {
            Vec3(-sin(azimuthRad), -cos(azimuthRad), 0.0)
        } else {
            Vec3(0.0, 0.0, 1.0)
        }

        // Camera right = fwd x upRef
        val right = Vec3(
            fwd.y * upRef.z - fwd.z * upRef.y,
            fwd.z * upRef.x - fwd.x * upRef.z,
            fwd.x * upRef.y - fwd.y * upRef.x,
        ).normalized()

        // Camera down = fwd x right (since in camera space +X=right, +Y=down, +Z=fwd -> right x down = fwd)
        val down = Vec3(
            fwd.y * right.z - fwd.z * right.y,
            fwd.z * right.x - fwd.x * right.z,
            fwd.x * right.y - fwd.y * right.x,
        ).normalized()

        return doubleArrayOf(
            right.x, down.x, fwd.x,
            right.y, down.y, fwd.y,
            right.z, down.z, fwd.z,
        )
    }

    /**
     * Applies small local camera-frame delta Euler rotations (dYaw, dPitch, dRoll in radians)
     * to refine an orientation matrix.
     */
    fun applyLocalDeltaRotation(
        worldFromCam: DoubleArray,
        deltaYawRad: Double,
        deltaPitchRad: Double,
        deltaRollRad: Double,
    ): DoubleArray {
        val cy = cos(deltaYawRad)
        val sy = sin(deltaYawRad)
        val cp = cos(deltaPitchRad)
        val sp = sin(deltaPitchRad)
        val cr = cos(deltaRollRad)
        val sr = sin(deltaRollRad)

        // Ry(yaw) around camera Y (down), Rx(pitch) around camera X (right), Rz(roll) around camera Z (fwd)
        val ry = doubleArrayOf(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy)
        val rx = doubleArrayOf(1.0, 0.0, 0.0, 0.0, cp, -sp, 0.0, sp, cp)
        val rz = doubleArrayOf(cr, -sr, 0.0, sr, cr, 0.0, 0.0, 0.0, 1.0)
        val delta = multiplyMat3(ry, multiplyMat3(rx, rz))
        return multiplyMat3(worldFromCam, delta)
    }

    fun multiplyMat3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(9)
        for (r in 0..2) {
            val r3 = r * 3
            for (c in 0..2) {
                out[r3 + c] =
                    a[r3] * b[c] +
                    a[r3 + 1] * b[3 + c] +
                    a[r3 + 2] * b[6 + c]
            }
        }
        return out
    }

    fun multiplyMat3Vec(m: DoubleArray, v: Vec3): Vec3 = Vec3(
        m[0] * v.x + m[1] * v.y + m[2] * v.z,
        m[3] * v.x + m[4] * v.y + m[5] * v.z,
        m[6] * v.x + m[7] * v.y + m[8] * v.z,
    )

    fun transposeMultiplyMat3Vec(m: DoubleArray, v: Vec3): Vec3 = Vec3(
        m[0] * v.x + m[3] * v.y + m[6] * v.z,
        m[1] * v.x + m[4] * v.y + m[7] * v.z,
        m[2] * v.x + m[5] * v.y + m[8] * v.z,
    )

    /**
     * Converts normalized equirectangular coordinates (nx, ny in [0, 1]) to a unit world ray.
     * nx = 0.5, ny = 0.5 corresponds to +Y (0 deg azimuth, 0 deg elevation).
     */
    fun equirectangularNormalizedToWorldRay(nx: Double, ny: Double): Vec3 {
        val lon = (nx - 0.5) * 2.0 * PI
        val lat = (0.5 - ny) * PI
        val cosLat = cos(lat)
        return Vec3(
            x = cosLat * sin(lon),
            y = cosLat * cos(lon),
            z = sin(lat),
        )
    }

    /**
     * Pixel-center equirectangular pixel (u, v) -> unit world ray.
     */
    fun equirectangularPixelToWorldRay(
        u: Int,
        v: Int,
        panoWidth: Int,
        panoHeight: Int,
    ): Vec3 = equirectangularNormalizedToWorldRay(
        nx = (u + 0.5) / panoWidth.toDouble(),
        ny = (v + 0.5) / panoHeight.toDouble(),
    )

    /**
     * Projects a world ray onto normalized equirectangular coordinates (nx, ny in [0, 1]).
     */
    fun worldRayToEquirectangularNormalized(worldRay: Vec3): Pair<Double, Double> {
        val r = worldRay.normalized()
        val lon = atan2(r.x, r.y)
        val lat = asin(r.z.coerceIn(-1.0, 1.0))
        val nx = (0.5 + lon / (2.0 * PI)).coerceIn(0.0, 1.0)
        val ny = (0.5 - lat / PI).coerceIn(0.0, 1.0)
        return nx to ny
    }

    /**
     * Maps a world ray into a captured camera frame's pixel coordinates and feather weight.
     * Returns null if the ray is behind the camera or outside the frame bounds.
     */
    fun worldRayToCameraSample(
        worldRay: Vec3,
        worldFromCam: DoubleArray,
        tanHalfHFov: Double,
        tanHalfVFov: Double,
        imgWidth: Int,
        imgHeight: Int,
    ): CameraSamplePoint? {
        val camRay = transposeMultiplyMat3Vec(worldFromCam, worldRay)
        if (camRay.z <= 1e-6) return null

        val pxNorm = camRay.x / camRay.z
        val pyNorm = camRay.y / camRay.z

        val sx = 0.5 + pxNorm / (2.0 * tanHalfHFov)
        val sy = 0.5 + pyNorm / (2.0 * tanHalfVFov)

        if (sx < 0.0 || sx > 1.0 || sy < 0.0 || sy > 1.0) return null

        val pixelX = (sx * (imgWidth - 1)).coerceIn(0.0, (imgWidth - 1).toDouble())
        val pixelY = (sy * (imgHeight - 1)).coerceIn(0.0, (imgHeight - 1).toDouble())

        // Smooth C1 squared-pyramid feather weight: 1.0 at center, smoothly 0.0 at edges
        val dx = (1.0 - abs(2.0 * sx - 1.0)).coerceAtLeast(0.0)
        val dy = (1.0 - abs(2.0 * sy - 1.0)).coerceAtLeast(0.0)
        val base = dx * dy
        val weight = base * base

        return CameraSamplePoint(
            pixelX = pixelX,
            pixelY = pixelY,
            normX = sx,
            normY = sy,
            weight = weight,
        )
    }

    /**
     * Projects a camera pixel `(pixelX, pixelY)` forward into normalized equirectangular `(nx, ny)`
     * using the inverse of [worldRayToCameraSample]. Primarily used for unit testing and alignment.
     */
    fun cameraPixelToWorldRay(
        pixelX: Double,
        pixelY: Double,
        imgWidth: Int,
        imgHeight: Int,
        tanHalfHFov: Double,
        tanHalfVFov: Double,
        worldFromCam: DoubleArray,
    ): Vec3 {
        val sx = pixelX / (imgWidth - 1).toDouble()
        val sy = pixelY / (imgHeight - 1).toDouble()
        val camRay = Vec3(
            x = (sx - 0.5) * 2.0 * tanHalfHFov,
            y = (sy - 0.5) * 2.0 * tanHalfVFov,
            z = 1.0,
        ).normalized()
        return multiplyMat3Vec(worldFromCam, camRay).normalized()
    }

    /**
     * Projects a sphere target direction onto the live camera PreviewView screen coordinates.
     */
    fun projectWorldDirectionToScreen(
        targetWorldDir: Vec3,
        currentWorldFromCam: DoubleArray,
        previewHFovDeg: Double,
        previewVFovDeg: Double,
        viewWidthPx: Float,
        viewHeightPx: Float,
    ): ProjectedScreenPoint {
        val camRay = transposeMultiplyMat3Vec(currentWorldFromCam, targetWorldDir).normalized()
        val angleDeg = Math.toDegrees(acos(camRay.z.coerceIn(-1.0, 1.0)))
        if (camRay.z <= 0.05) {
            return ProjectedScreenPoint(
                xPx = -10000f,
                yPx = -10000f,
                angleFromCenterDeg = angleDeg,
                inFrontOfCamera = false,
            )
        }
        val tanHalfH = tan(Math.toRadians(previewHFovDeg / 2.0))
        val tanHalfV = tan(Math.toRadians(previewVFovDeg / 2.0))
        val pxNorm = camRay.x / camRay.z
        val pyNorm = camRay.y / camRay.z
        val sx = 0.5 + pxNorm / (2.0 * tanHalfH)
        val sy = 0.5 + pyNorm / (2.0 * tanHalfV)
        return ProjectedScreenPoint(
            xPx = (sx * viewWidthPx).toFloat(),
            yPx = (sy * viewHeightPx).toFloat(),
            angleFromCenterDeg = angleDeg,
            inFrontOfCamera = true,
        )
    }

    /**
     * Angular separation in degrees between two unit vectors.
     */
    fun angleBetweenDeg(a: Vec3, b: Vec3): Double =
        Math.toDegrees(acos(a.normalized().dot(b.normalized()).coerceIn(-1.0, 1.0)))

    /**
     * Angular step (in degrees) between two 3x3 rotation matrices `r1` and `r2`.
     */
    fun rotationAngleBetweenDeg(r1: DoubleArray, r2: DoubleArray): Double {
        // trace(R1^T * R2) = 1 + 2 cos(theta)
        var trace = 0.0
        for (i in 0..2) {
            trace += r1[i] * r2[i] + r1[3 + i] * r2[3 + i] + r1[6 + i] * r2[6 + i]
        }
        val cosTheta = ((trace - 1.0) * 0.5).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cosTheta))
    }

    /**
     * Generates guided sphere targets across elevation rings (+60, +30, 0, -30, -60, plus
     * zenith +90 and nadir -90) with ~[overlapFraction] horizontal overlap based on the camera FOV.
     */
    fun generateSphereTargets(
        captureHFovDeg: Double,
        captureVFovDeg: Double,
        anchorAzimuthDeg: Double = 0.0,
        overlapFraction: Double = 0.30,
    ): List<SphereTarget> {
        val hStepDeg = (captureHFovDeg * (1.0 - overlapFraction)).coerceIn(15.0, 60.0)
        val ringElevations = if (captureVFovDeg >= 43.0) {
            listOf(0.0, 30.0, -30.0, 60.0, -60.0)
        } else {
            val vStep = (captureVFovDeg * (1.0 - overlapFraction)).coerceIn(15.0, 30.0)
            buildList {
                add(0.0)
                var e = vStep
                while (e < 78.0) {
                    add(e)
                    add(-e)
                    e += vStep
                }
            }
        }

        val targets = mutableListOf<SphereTarget>()
        var nextId = 0

        ringElevations.forEachIndexed { ringIdx, elevDeg ->
            val elevRad = Math.toRadians(elevDeg)
            val cosEl = max(cos(elevRad), 0.15)
            val ringAzStep = hStepDeg / cosEl
            val count = max(4, (360.0 / ringAzStep).roundToInt())
            val actualAzStep = 360.0 / count
            for (i in 0 until count) {
                val azDeg = wrapDegrees(anchorAzimuthDeg + i * actualAzStep)
                val azRad = Math.toRadians(azDeg)
                val dir = Vec3(
                    x = cosEl * sin(azRad),
                    y = cosEl * cos(azRad),
                    z = sin(elevRad),
                ).normalized()
                targets += SphereTarget(
                    id = nextId++,
                    ringIndex = ringIdx,
                    elevationDeg = elevDeg,
                    azimuthDeg = azDeg,
                    worldDirection = dir,
                )
            }
        }

        // Zenith (+90 deg) and Nadir (-90 deg)
        targets += SphereTarget(
            id = nextId++,
            ringIndex = ringElevations.size,
            elevationDeg = 90.0,
            azimuthDeg = anchorAzimuthDeg,
            worldDirection = Vec3(0.0, 0.0, 1.0),
        )
        targets += SphereTarget(
            id = nextId,
            ringIndex = ringElevations.size + 1,
            elevationDeg = -90.0,
            azimuthDeg = anchorAzimuthDeg,
            worldDirection = Vec3(0.0, 0.0, -1.0),
        )

        return targets
    }

    /**
     * Quick angular radius bound for a frame's half-diagonal FOV, used to cull frames per tile.
     */
    fun frameHalfDiagonalRadiusRad(tanHalfHFov: Double, tanHalfVFov: Double): Double {
        val diagTan = sqrt(tanHalfHFov * tanHalfHFov + tanHalfVFov * tanHalfVFov)
        return atan2(diagTan, 1.0)
    }

    private fun wrapDegrees(deg: Double): Double {
        var d = deg % 360.0
        if (d > 180.0) d -= 360.0
        if (d <= -180.0) d += 360.0
        return d
    }
}
