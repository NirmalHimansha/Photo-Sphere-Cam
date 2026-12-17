package com.example.spherecam.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.example.spherecam.math.SphereProjectionMath
import com.example.spherecam.math.Vec3
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

data class OrientationSnapshot(
    val worldFromCamMatrix: DoubleArray = SphereProjectionMath.lookAtWorldFromCamMatrix(0.0, 0.0),
    val opticalAxisWorld: Vec3 = Vec3(0.0, 1.0, 0.0),
    val azimuthDeg: Double = 0.0,
    val elevationDeg: Double = 0.0,
    val angularSpeedDegPerSec: Double = 0.0,
    val isSteady: Boolean = false,
    val hasValidReading: Boolean = false,
    val sensorAvailable: Boolean = true,
    val usingGameRotationVector: Boolean = true,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OrientationSnapshot) return false
        return worldFromCamMatrix.contentEquals(other.worldFromCamMatrix) &&
            opticalAxisWorld == other.opticalAxisWorld &&
            azimuthDeg == other.azimuthDeg &&
            elevationDeg == other.elevationDeg &&
            angularSpeedDegPerSec == other.angularSpeedDegPerSec &&
            isSteady == other.isSteady &&
            hasValidReading == other.hasValidReading &&
            sensorAvailable == other.sensorAvailable &&
            usingGameRotationVector == other.usingGameRotationVector
    }

    override fun hashCode(): Int {
        var result = worldFromCamMatrix.contentHashCode()
        result = 31 * result + opticalAxisWorld.hashCode()
        result = 31 * result + azimuthDeg.hashCode()
        result = 31 * result + elevationDeg.hashCode()
        result = 31 * result + angularSpeedDegPerSec.hashCode()
        result = 31 * result + isSteady.hashCode()
        result = 31 * result + hasValidReading.hashCode()
        result = 31 * result + sensorAvailable.hashCode()
        result = 31 * result + usingGameRotationVector.hashCode()
        return result
    }
}

/**
 * Tracks 3D device orientation using TYPE_GAME_ROTATION_VECTOR (magnetometer-free to avoid
 * indoor drift) and rotational steadiness using TYPE_GYROSCOPE (with matrix-delta fallback).
 */
class OrientationTracker(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gameRotationSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val fallbackRotationSensor: Sensor? =
        if (gameRotationSensor == null) sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) else null
    private val activeRotationSensor: Sensor? = gameRotationSensor ?: fallbackRotationSensor
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val rawMatrix = FloatArray(9)
    private var prevMatrix: DoubleArray? = null
    private var prevRotTimestampNs: Long = 0L

    private val matrixHistory = ArrayDeque<Pair<Long, DoubleArray>>(90)
    private val historyLock = Any()

    private var smoothedSpeedDegPerSec = 0.0
    private var steadyStartNs: Long = 0L
    private var lastGyroUpdateNs: Long = 0L

    private val _snapshot = MutableStateFlow(
        OrientationSnapshot(
            sensorAvailable = activeRotationSensor != null,
            usingGameRotationVector = gameRotationSensor != null,
        ),
    )
    val snapshot: StateFlow<OrientationSnapshot> = _snapshot.asStateFlow()

    fun start() {
        val rotSensor = activeRotationSensor
        if (rotSensor == null) {
            _snapshot.value = OrientationSnapshot(
                sensorAvailable = false,
                usingGameRotationVector = false,
            )
            return
        }
        prevMatrix = null
        prevRotTimestampNs = 0L
        steadyStartNs = 0L
        lastGyroUpdateNs = 0L
        smoothedSpeedDegPerSec = 0.0
        synchronized(historyLock) { matrixHistory.clear() }

        sensorManager.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_GAME)
        gyroSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    /**
     * Looks up (and linearly interpolates + re-orthonormalizes) the camera rotation matrix
     * closest to the camera's hardware [sensorTimestampNs] (both use elapsedRealtimeNanos).
     */
    fun lookupMatrixNear(sensorTimestampNs: Long): DoubleArray? {
        if (sensorTimestampNs <= 0L) return null
        val snapshotList: List<Pair<Long, DoubleArray>> = synchronized(historyLock) {
            if (matrixHistory.isEmpty()) return null
            matrixHistory.toList()
        }

        // Find bracketing entries
        var before: Pair<Long, DoubleArray>? = null
        var after: Pair<Long, DoubleArray>? = null
        for (entry in snapshotList) {
            if (entry.first <= sensorTimestampNs) {
                before = entry
            } else {
                after = entry
                break
            }
        }

        return when {
            before == null -> after?.second?.copyOf()
            after == null -> before.second.copyOf()
            else -> {
                val span = (after.first - before.first).toDouble()
                if (span <= 1.0) {
                    before.second.copyOf()
                } else {
                    val t = ((sensorTimestampNs - before.first).toDouble() / span).coerceIn(0.0, 1.0)
                    interpolateAndOrthonormalize(before.second, after.second, t)
                }
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val wx = event.values[0].toDouble()
                val wy = event.values[1].toDouble()
                val wz = event.values[2].toDouble()
                val speedDeg = Math.toDegrees(sqrt(wx * wx + wy * wy + wz * wz))
                updateSteadiness(speedDeg, event.timestamp)
                lastGyroUpdateNs = event.timestamp
            }

            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR,
            -> {
                SensorManager.getRotationMatrixFromVector(rawMatrix, event.values)
                val deviceMatrix = DoubleArray(9) { idx -> rawMatrix[idx].toDouble() }
                val camMatrix = SphereProjectionMath.deviceRotationToCameraWorldMatrix(deviceMatrix)
                val opticalAxis = SphereProjectionMath.getOpticalAxisWorld(camMatrix)
                val azimuthDeg = Math.toDegrees(atan2(opticalAxis.x, opticalAxis.y))
                val elevationDeg = Math.toDegrees(asin(opticalAxis.z.coerceIn(-1.0, 1.0)))

                synchronized(historyLock) {
                    if (matrixHistory.size >= 85) {
                        matrixHistory.removeFirst()
                    }
                    matrixHistory.addLast(event.timestamp to camMatrix)
                }

                // Fallback steadiness calculation if gyroscope is missing or silent
                if (gyroSensor == null || (event.timestamp - lastGyroUpdateNs) > 250_000_000L) {
                    val prev = prevMatrix
                    if (prev != null && prevRotTimestampNs > 0L) {
                        val dtSec = (event.timestamp - prevRotTimestampNs) / 1_000_000_000.0
                        if (dtSec > 0.002) {
                            val deltaDeg = SphereProjectionMath.rotationAngleBetweenDeg(prev, camMatrix)
                            updateSteadiness(deltaDeg / dtSec, event.timestamp)
                        }
                    }
                    prevMatrix = camMatrix
                    prevRotTimestampNs = event.timestamp
                }

                val isSteadyNow = steadyStartNs > 0L &&
                    (event.timestamp - steadyStartNs) >= STEADY_DWELL_NS &&
                    smoothedSpeedDegPerSec <= STEADY_THRESHOLD_DEG_PER_SEC

                _snapshot.value = OrientationSnapshot(
                    worldFromCamMatrix = camMatrix,
                    opticalAxisWorld = opticalAxis,
                    azimuthDeg = azimuthDeg,
                    elevationDeg = elevationDeg,
                    angularSpeedDegPerSec = smoothedSpeedDegPerSec,
                    isSteady = isSteadyNow,
                    hasValidReading = true,
                    sensorAvailable = true,
                    usingGameRotationVector = gameRotationSensor != null,
                )
            }
        }
    }

    private fun interpolateAndOrthonormalize(a: DoubleArray, b: DoubleArray, t: Double): DoubleArray {
        val m = DoubleArray(9) { i -> a[i] * (1.0 - t) + b[i] * t }
        // Gram-Schmidt orthonormalization on columns 0, 1, 2
        var r0 = Vec3(m[0], m[3], m[6]).normalized()
        val rawUp = Vec3(m[1], m[4], m[7])
        val proj = r0.dot(rawUp)
        val r1 = Vec3(
            rawUp.x - proj * r0.x,
            rawUp.y - proj * r0.y,
            rawUp.z - proj * r0.z,
        ).normalized()
        // r2 = r0 x r1
        val r2 = Vec3(
            r0.y * r1.z - r0.z * r1.y,
            r0.z * r1.x - r0.x * r1.z,
            r0.x * r1.y - r0.y * r1.x,
        ).normalized()
        return doubleArrayOf(
            r0.x, r1.x, r2.x,
            r0.y, r1.y, r2.y,
            r0.z, r1.z, r2.z,
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateSteadiness(instantSpeedDegPerSec: Double, timestampNs: Long) {
        smoothedSpeedDegPerSec = smoothedSpeedDegPerSec * 0.65 + instantSpeedDegPerSec * 0.35
        if (smoothedSpeedDegPerSec <= STEADY_THRESHOLD_DEG_PER_SEC) {
            if (steadyStartNs == 0L) {
                steadyStartNs = timestampNs
            }
        } else {
            steadyStartNs = 0L
        }
    }

    companion object {
        const val STEADY_THRESHOLD_DEG_PER_SEC = 4.5
        const val STEADY_DWELL_NS = 220_000_000L // 220ms steady dwell
    }
}
