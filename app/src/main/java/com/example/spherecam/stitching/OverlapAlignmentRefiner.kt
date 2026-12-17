package com.example.spherecam.stitching

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.spherecam.data.CapturedFrameRecord
import com.example.spherecam.math.SphereProjectionMath
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Pure-Kotlin feature-based overlap alignment refiner.
 * Detects high-contrast keypoints in overlapping frame pairs, matches patches with zero-mean
 * normalized cross-correlation (ZNCC) up to +/-24px (~6 deg), estimates 3-DOF (yaw, pitch, roll)
 * using median outlier rejection across 6 global relaxation passes, and balances frame gain.
 */
object OverlapAlignmentRefiner {

    private const val ANALYSIS_LONG_EDGE = 480
    private const val PATCH_HALF = 4 // 9x9 patch
    private const val SEARCH_RADIUS = 24
    private const val MIN_ZNCC = 0.70
    private const val MAX_STEP_RAD = 0.08 // ~4.5 deg cap per pass

    private data class GrayFrame(
        val w: Int,
        val h: Int,
        val luma: FloatArray,
        val tanHalfH: Double,
        val tanHalfV: Double,
        var worldFromCam: DoubleArray,
    )

    private data class PairMatch(
        val dYawRad: Double,
        val dPitchRad: Double,
        val predX: Double,
        val predY: Double,
        val matchX: Double,
        val matchY: Double,
    )

    fun refineOrientations(
        records: List<CapturedFrameRecord>,
        onProgress: (Float) -> Unit = {},
    ): List<CapturedFrameRecord> {
        if (records.size < 2) return records

        val frames = records.mapNotNull { rec -> loadDownscaledGray(rec) }
        if (frames.size != records.size) return records

        val avgDiagRad = SphereProjectionMath.frameHalfDiagonalRadiusRad(
            frames[0].tanHalfH,
            frames[0].tanHalfV,
        )
        val maxPairAngleDeg = Math.toDegrees(avgDiagRad * 1.5)

        val totalPasses = 6
        val totalOps = totalPasses * (frames.size - 1).coerceAtLeast(1)
        var completedOps = 0

        for (pass in 0 until totalPasses) {
            val damping = if (pass < 2) 0.55 else 0.40
            // Anchor frame 0; refine frames 1..N-1 against all overlapping neighbors
            for (i in 1 until frames.size) {
                val target = frames[i]
                val targetAxis = SphereProjectionMath.getOpticalAxisWorld(target.worldFromCam)
                val matches = mutableListOf<PairMatch>()

                for (j in frames.indices) {
                    if (i == j) continue
                    val ref = frames[j]
                    val refAxis = SphereProjectionMath.getOpticalAxisWorld(ref.worldFromCam)
                    if (SphereProjectionMath.angleBetweenDeg(targetAxis, refAxis) > maxPairAngleDeg) {
                        continue
                    }
                    collectPairCorrespondences(ref = ref, target = target, outMatches = matches)
                }

                if (matches.size >= 5) {
                    val medYaw = median(matches.map { it.dYawRad })
                    val medPitch = median(matches.map { it.dPitchRad })

                    // Filter inliers close to median translation to compute roll cleanly
                    val cx = target.w * 0.5
                    val cy = target.h * 0.5
                    val minRadiusSq = (0.14 * target.w) * (0.14 * target.w)
                    val medDx = median(matches.map { it.matchX - it.predX })
                    val medDy = median(matches.map { it.matchY - it.predY })

                    val rollEstimates = mutableListOf<Double>()
                    for (m in matches) {
                        val dx = m.matchX - m.predX
                        val dy = m.matchY - m.predY
                        if (abs(dx - medDx) <= 4.5 && abs(dy - medDy) <= 4.5) {
                            val rx = m.predX - cx
                            val ry = m.predY - cy
                            val rSq = rx * rx + ry * ry
                            if (rSq > minRadiusSq) {
                                val resX = dx - medDx
                                val resY = dy - medDy
                                rollEstimates += -(rx * resY - ry * resX) / rSq
                            }
                        }
                    }

                    val deltaYaw = (medYaw * damping).coerceIn(-MAX_STEP_RAD, MAX_STEP_RAD)
                    val deltaPitch = (medPitch * damping).coerceIn(-MAX_STEP_RAD, MAX_STEP_RAD)
                    val deltaRoll = if (rollEstimates.size >= 4) {
                        (median(rollEstimates) * damping * 0.6).coerceIn(-0.04, 0.04)
                    } else {
                        0.0
                    }

                    target.worldFromCam = SphereProjectionMath.applyLocalDeltaRotation(
                        worldFromCam = target.worldFromCam,
                        deltaYawRad = deltaYaw,
                        deltaPitchRad = deltaPitch,
                        deltaRollRad = deltaRoll,
                    )
                }

                completedOps++
                onProgress((completedOps.toFloat() / totalOps.toFloat()).coerceIn(0f, 1f))
            }
        }

        return records.mapIndexed { idx, rec ->
            rec.copy(worldFromCamMatrix = frames[idx].worldFromCam)
        }
    }

    private fun collectPairCorrespondences(
        ref: GrayFrame,
        target: GrayFrame,
        outMatches: MutableList<PairMatch>,
    ) {
        val margin = PATCH_HALF + SEARCH_RADIUS + 2
        val step = 22

        var ry = margin
        while (ry < ref.h - margin) {
            var rx = margin
            while (rx < ref.w - margin) {
                if (cornerGradientScore(ref, rx, ry) > 16f) {
                    val worldRay = SphereProjectionMath.cameraPixelToWorldRay(
                        pixelX = rx.toDouble(),
                        pixelY = ry.toDouble(),
                        imgWidth = ref.w,
                        imgHeight = ref.h,
                        tanHalfHFov = ref.tanHalfH,
                        tanHalfVFov = ref.tanHalfV,
                        worldFromCam = ref.worldFromCam,
                    )
                    val pred = SphereProjectionMath.worldRayToCameraSample(
                        worldRay = worldRay,
                        worldFromCam = target.worldFromCam,
                        tanHalfHFov = target.tanHalfH,
                        tanHalfVFov = target.tanHalfV,
                        imgWidth = target.w,
                        imgHeight = target.h,
                    )
                    if (pred != null) {
                        val px = pred.pixelX.toInt()
                        val py = pred.pixelY.toInt()
                        if (px in margin until (target.w - margin) &&
                            py in margin until (target.h - margin)
                        ) {
                            val match = findBestPatchMatch(ref, rx, ry, target, px, py)
                            if (match != null) {
                                val predAngleX = atan2(
                                    ((pred.normX - 0.5) * 2.0 * target.tanHalfH),
                                    1.0,
                                )
                                val matchNormX = match.first.toDouble() / (target.w - 1)
                                val matchAngleX = atan2(
                                    ((matchNormX - 0.5) * 2.0 * target.tanHalfH),
                                    1.0,
                                )

                                val predAngleY = atan2(
                                    ((pred.normY - 0.5) * 2.0 * target.tanHalfV),
                                    1.0,
                                )
                                val matchNormY = match.second.toDouble() / (target.h - 1)
                                val matchAngleY = atan2(
                                    ((matchNormY - 0.5) * 2.0 * target.tanHalfV),
                                    1.0,
                                )

                                outMatches += PairMatch(
                                    dYawRad = predAngleX - matchAngleX,
                                    dPitchRad = matchAngleY - predAngleY,
                                    predX = pred.pixelX,
                                    predY = pred.pixelY,
                                    matchX = match.first.toDouble(),
                                    matchY = match.second.toDouble(),
                                )
                            }
                        }
                    }
                }
                rx += step
            }
            ry += step
        }
    }

    private fun cornerGradientScore(frame: GrayFrame, x: Int, y: Int): Float {
        val idx = y * frame.w + x
        val gx = abs(frame.luma[idx + 1] - frame.luma[idx - 1])
        val gy = abs(frame.luma[idx + frame.w] - frame.luma[idx - frame.w])
        return minOf(gx, gy)
    }

    private fun findBestPatchMatch(
        ref: GrayFrame,
        rx: Int,
        ry: Int,
        target: GrayFrame,
        predX: Int,
        predY: Int,
    ): Pair<Int, Int>? {
        val patchCount = (2 * PATCH_HALF + 1) * (2 * PATCH_HALF + 1)
        var refSum = 0.0
        for (dy in -PATCH_HALF..PATCH_HALF) {
            val row = (ry + dy) * ref.w
            for (dx in -PATCH_HALF..PATCH_HALF) {
                refSum += ref.luma[row + rx + dx]
            }
        }
        val refMean = refSum / patchCount
        var refVar = 0.0
        for (dy in -PATCH_HALF..PATCH_HALF) {
            val row = (ry + dy) * ref.w
            for (dx in -PATCH_HALF..PATCH_HALF) {
                val d = ref.luma[row + rx + dx] - refMean
                refVar += d * d
            }
        }
        if (refVar < 40.0) return null
        val refStd = sqrt(refVar)

        var bestScore = MIN_ZNCC
        var bestX = predX
        var bestY = predY
        var found = false

        // Coarse 3px search over +/-24px window
        for (sy in (predY - SEARCH_RADIUS)..(predY + SEARCH_RADIUS) step 3) {
            for (sx in (predX - SEARCH_RADIUS)..(predX + SEARCH_RADIUS) step 3) {
                val score = zncc(ref, rx, ry, refMean, refStd, target, sx, sy, patchCount)
                if (score > bestScore) {
                    bestScore = score
                    bestX = sx
                    bestY = sy
                    found = true
                }
            }
        }
        if (!found) return null

        // Fine 1px search around coarse winner
        val cx = bestX
        val cy = bestY
        for (sy in (cy - 2)..(cy + 2)) {
            for (sx in (cx - 2)..(cx + 2)) {
                val score = zncc(ref, rx, ry, refMean, refStd, target, sx, sy, patchCount)
                if (score > bestScore) {
                    bestScore = score
                    bestX = sx
                    bestY = sy
                }
            }
        }
        return bestX to bestY
    }

    private fun zncc(
        ref: GrayFrame,
        rx: Int,
        ry: Int,
        refMean: Double,
        refStd: Double,
        target: GrayFrame,
        tx: Int,
        ty: Int,
        patchCount: Int,
    ): Double {
        var tSum = 0.0
        for (dy in -PATCH_HALF..PATCH_HALF) {
            val row = (ty + dy) * target.w
            for (dx in -PATCH_HALF..PATCH_HALF) {
                tSum += target.luma[row + tx + dx]
            }
        }
        val tMean = tSum / patchCount
        var cross = 0.0
        var tVar = 0.0
        for (dy in -PATCH_HALF..PATCH_HALF) {
            val rRow = (ry + dy) * ref.w
            val tRow = (ty + dy) * target.w
            for (dx in -PATCH_HALF..PATCH_HALF) {
                val rd = ref.luma[rRow + rx + dx] - refMean
                val td = target.luma[tRow + tx + dx] - tMean
                cross += rd * td
                tVar += td * td
            }
        }
        if (tVar < 40.0) return -1.0
        return cross / (refStd * sqrt(tVar))
    }

    private fun loadDownscaledGray(record: CapturedFrameRecord): GrayFrame? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(record.filePath, opts)
        val maxDim = maxOf(opts.outWidth, opts.outHeight)
        var sample = 1
        while (maxDim / (sample * 2) >= ANALYSIS_LONG_EDGE) {
            sample *= 2
        }
        val bmp = BitmapFactory.decodeFile(
            record.filePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null

        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        bmp.recycle()

        val luma = FloatArray(w * h)
        for (k in pixels.indices) {
            val c = pixels[k]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            luma[k] = 0.299f * r + 0.587f * g + 0.114f * b
        }
        return GrayFrame(
            w = w,
            h = h,
            luma = luma,
            tanHalfH = record.tanHalfHFov,
            tanHalfV = record.tanHalfVFov,
            worldFromCam = record.worldFromCamMatrix.copyOf(),
        )
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) * 0.5
        } else {
            sorted[mid]
        }
    }
}
