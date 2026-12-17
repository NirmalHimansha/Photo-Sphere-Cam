package com.example.spherecam.stitching

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.spherecam.data.CapturedFrameRecord
import com.example.spherecam.math.SphereProjectionMath
import com.example.spherecam.math.Vec3
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class SphereOutputResolution(
    val width: Int,
    val height: Int,
    val label: String,
) {
    RES_4K(4096, 2048, "4096 × 2048 (Fast)"),
    RES_6K(6144, 3072, "6144 × 3072 (Balanced)"),
    RES_8K(8192, 4096, "8192 × 4096 (Default 8K)"),
    RES_10K(10240, 5120, "10240 × 5120 (Ultra)"),
}

sealed interface StitchProgress {
    data object Aligning : StitchProgress
    data class Projecting(val completedTiles: Int, val totalTiles: Int) : StitchProgress
    data object Saving : StitchProgress
}

/**
 * Tile-based equirectangular stitcher with bounded frame LRU cache, inverse ray projection,
 * bilinear pixel sampling, and sharp narrow-seam Voronoi blending.
 *
 * Instead of wide linear averaging across the entire 30% overlap (which causes double-exposure
 * ghosting/blur on handheld captures), each pixel takes 100% of the single best-centered frame
 * everywhere outside a narrow ~2.5 degree Voronoi transition strip, keeping details razor-sharp.
 */
object EquirectangularStitcher {

    private const val TILE_SIZE = 512
    private const val MAX_CACHED_FRAMES = 4
    internal const val VORONOI_SEAM_HALF_WIDTH = 0.055

    private data class DecodedFrameBuffer(
        val width: Int,
        val height: Int,
        val pixels: IntArray,
    )

    private class BoundedFrameCache(private val maxEntries: Int) {
        private val map = object : LinkedHashMap<String, DecodedFrameBuffer>(maxEntries, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DecodedFrameBuffer>?): Boolean {
                return size > maxEntries
            }
        }

        fun getOrLoad(filePath: String): DecodedFrameBuffer? {
            map[filePath]?.let { return it }
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(filePath, opts) ?: return null
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val entry = DecodedFrameBuffer(bmp.width, bmp.height, pixels)
            bmp.recycle()
            map[filePath] = entry
            return entry
        }

        fun clear() {
            map.clear()
        }
    }

    /**
     * Computes narrow-seam Voronoi blend weights given each covering frame's center-proximity
     * [scores] in `[0, 1]`. Frames outside [VORONOI_SEAM_HALF_WIDTH] of the winning frame
     * receive weight 0.0, preventing overlap ghosting/blur.
     */
    internal fun computeNarrowSeamWeights(
        scores: DoubleArray,
        count: Int,
        outWeights: DoubleArray,
        seamHalfWidth: Double = VORONOI_SEAM_HALF_WIDTH,
    ) {
        if (count <= 0) return
        if (count == 1) {
            outWeights[0] = 1.0
            return
        }
        var maxScore = scores[0]
        for (i in 1 until count) {
            if (scores[i] > maxScore) maxScore = scores[i]
        }
        for (i in 0 until count) {
            val diff = maxScore - scores[i]
            if (diff >= seamHalfWidth) {
                outWeights[i] = 0.0
            } else {
                val t = 1.0 - (diff / seamHalfWidth)
                outWeights[i] = t * t * (3.0 - 2.0 * t)
            }
        }
    }

    /**
     * Stitches [records] into a 2:1 equirectangular JPEG file at [outputFile].
     */
    fun stitchToJpegFile(
        records: List<CapturedFrameRecord>,
        outputWidth: Int,
        outputHeight: Int,
        outputFile: File,
        onProgress: (StitchProgress) -> Unit = {},
    ) {
        require(records.isNotEmpty()) { "Cannot stitch an empty capture set" }
        require(outputWidth == outputHeight * 2) { "Output must be 2:1 equirectangular" }

        val frameCache = BoundedFrameCache(MAX_CACHED_FRAMES)
        val outputBitmap = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)

        val frameAxes = records.map { SphereProjectionMath.getOpticalAxisWorld(it.worldFromCamMatrix) }
        val frameRadiiRad = records.map {
            SphereProjectionMath.frameHalfDiagonalRadiusRad(it.tanHalfHFov, it.tanHalfVFov)
        }

        val tilesX = (outputWidth + TILE_SIZE - 1) / TILE_SIZE
        val tilesY = (outputHeight + TILE_SIZE - 1) / TILE_SIZE
        val totalTiles = tilesX * tilesY
        var completedTiles = 0

        val cosLon = DoubleArray(outputWidth)
        val sinLon = DoubleArray(outputWidth)
        for (u in 0 until outputWidth) {
            val lon = (((u + 0.5) / outputWidth) - 0.5) * 2.0 * PI
            cosLon[u] = cos(lon)
            sinLon[u] = sin(lon)
        }
        val cosLat = DoubleArray(outputHeight)
        val sinLat = DoubleArray(outputHeight)
        for (v in 0 until outputHeight) {
            val lat = (0.5 - ((v + 0.5) / outputHeight)) * PI
            cosLat[v] = cos(lat)
            sinLat[v] = sin(lat)
        }

        val tilePixels = IntArray(TILE_SIZE * TILE_SIZE)

        try {
            for (ty in 0 until tilesY) {
                val y0 = ty * TILE_SIZE
                val tileH = minOf(TILE_SIZE, outputHeight - y0)

                for (tx in 0 until tilesX) {
                    if (Thread.currentThread().isInterrupted) {
                        throw InterruptedException("Stitch cancelled")
                    }
                    val x0 = tx * TILE_SIZE
                    val tileW = minOf(TILE_SIZE, outputWidth - x0)

                    val candidates = findCandidateFramesForTile(
                        x0 = x0,
                        y0 = y0,
                        tileW = tileW,
                        tileH = tileH,
                        outputWidth = outputWidth,
                        outputHeight = outputHeight,
                        records = records,
                        frameAxes = frameAxes,
                        frameRadiiRad = frameRadiiRad,
                    )

                    if (candidates.isEmpty()) {
                        val blankCount = tileW * tileH
                        for (k in 0 until blankCount) {
                            tilePixels[k] = 0xFF080D16.toInt()
                        }
                    } else {
                        val loaded = candidates.mapNotNull { idx ->
                            val buf = frameCache.getOrLoad(records[idx].filePath)
                            if (buf != null) records[idx] to buf else null
                        }
                        renderTile(
                            x0 = x0,
                            y0 = y0,
                            tileW = tileW,
                            tileH = tileH,
                            cosLon = cosLon,
                            sinLon = sinLon,
                            cosLat = cosLat,
                            sinLat = sinLat,
                            frames = loaded,
                            outPixels = tilePixels,
                        )
                    }

                    outputBitmap.setPixels(tilePixels, 0, tileW, x0, y0, tileW, tileH)
                    completedTiles++
                    onProgress(StitchProgress.Projecting(completedTiles, totalTiles))
                }
            }

            onProgress(StitchProgress.Saving)
            FileOutputStream(outputFile).use { fos ->
                outputBitmap.compress(Bitmap.CompressFormat.JPEG, 94, fos)
            }
        } finally {
            frameCache.clear()
            outputBitmap.recycle()
        }
    }

    private fun findCandidateFramesForTile(
        x0: Int,
        y0: Int,
        tileW: Int,
        tileH: Int,
        outputWidth: Int,
        outputHeight: Int,
        records: List<CapturedFrameRecord>,
        frameAxes: List<Vec3>,
        frameRadiiRad: List<Double>,
    ): List<Int> {
        val samplePts = listOf(
            x0 to y0,
            (x0 + tileW - 1) to y0,
            x0 to (y0 + tileH - 1),
            (x0 + tileW - 1) to (y0 + tileH - 1),
            (x0 + tileW / 2) to (y0 + tileH / 2),
        )
        val centerRay = SphereProjectionMath.equirectangularPixelToWorldRay(
            x0 + tileW / 2,
            y0 + tileH / 2,
            outputWidth,
            outputHeight,
        )
        var minDot = 1.0
        for ((sx, sy) in samplePts) {
            val ray = SphereProjectionMath.equirectangularPixelToWorldRay(
                sx,
                sy,
                outputWidth,
                outputHeight,
            )
            val d = centerRay.dot(ray)
            if (d < minDot) minDot = d
        }
        val tileAngularRadiusRad = kotlin.math.acos(minDot.coerceIn(-1.0, 1.0)) + 0.08

        val indices = mutableListOf<Int>()
        for (i in records.indices) {
            val axis = frameAxes[i]
            val maxAngle = frameRadiiRad[i] + tileAngularRadiusRad
            val dot = centerRay.dot(axis).coerceIn(-1.0, 1.0)
            if (kotlin.math.acos(dot) <= maxAngle) {
                indices += i
            }
        }
        return indices
    }

    private fun renderTile(
        x0: Int,
        y0: Int,
        tileW: Int,
        tileH: Int,
        cosLon: DoubleArray,
        sinLon: DoubleArray,
        cosLat: DoubleArray,
        sinLat: DoubleArray,
        frames: List<Pair<CapturedFrameRecord, DecodedFrameBuffer>>,
        outPixels: IntArray,
    ) {
        val frameCount = frames.size
        val mats = Array(frameCount) { frames[it].first.worldFromCamMatrix }
        val invTwoTanH = DoubleArray(frameCount) { 1.0 / (2.0 * frames[it].first.tanHalfHFov) }
        val invTwoTanV = DoubleArray(frameCount) { 1.0 / (2.0 * frames[it].first.tanHalfVFov) }
        val imgWs = IntArray(frameCount) { frames[it].second.width }
        val imgHs = IntArray(frameCount) { frames[it].second.height }
        val imgBufs = Array(frameCount) { frames[it].second.pixels }

        // Per-pixel scratch arrays to avoid heap allocations inside the hot pixel loop
        val hitFrameIdx = IntArray(frameCount)
        val hitSx = DoubleArray(frameCount)
        val hitSy = DoubleArray(frameCount)
        val hitScores = DoubleArray(frameCount)
        val hitWeights = DoubleArray(frameCount)

        var outIdx = 0
        for (dy in 0 until tileH) {
            val v = y0 + dy
            val cLat = cosLat[v]
            val wz = sinLat[v]

            for (dx in 0 until tileW) {
                val u = x0 + dx
                val wx = cLat * sinLon[u]
                val wy = cLat * cosLon[u]

                var hits = 0
                for (f in 0 until frameCount) {
                    val m = mats[f]
                    val cz = m[2] * wx + m[5] * wy + m[8] * wz
                    if (cz <= 1e-6) continue

                    val cx = m[0] * wx + m[3] * wy + m[6] * wz
                    val cy = m[1] * wx + m[4] * wy + m[7] * wz

                    val invZ = 1.0 / cz
                    val sx = 0.5 + (cx * invZ) * invTwoTanH[f]
                    if (sx < 0.0 || sx >= 1.0) continue

                    val sy = 0.5 + (cy * invZ) * invTwoTanV[f]
                    if (sy < 0.0 || sy >= 1.0) continue

                    val wxEdge = 1.0 - abs(2.0 * sx - 1.0)
                    val wyEdge = 1.0 - abs(2.0 * sy - 1.0)

                    hitFrameIdx[hits] = f
                    hitSx[hits] = sx
                    hitSy[hits] = sy
                    hitScores[hits] = wxEdge * wyEdge
                    hits++
                }

                if (hits == 0) {
                    outPixels[outIdx++] = 0xFF080D16.toInt()
                    continue
                }

                computeNarrowSeamWeights(hitScores, hits, hitWeights)

                var sumR = 0.0
                var sumG = 0.0
                var sumB = 0.0
                var sumW = 0.0

                for (hIdx in 0 until hits) {
                    val weight = hitWeights[hIdx]
                    if (weight <= 0.0) continue

                    val f = hitFrameIdx[hIdx]
                    val iw = imgWs[f]
                    val ih = imgHs[f]
                    val px = hitSx[hIdx] * (iw - 1)
                    val py = hitSy[hIdx] * (ih - 1)

                    val xFloor = px.toInt().coerceIn(0, iw - 2)
                    val yFloor = py.toInt().coerceIn(0, ih - 2)
                    val fx = px - xFloor
                    val fy = py - yFloor
                    val oneMinusFx = 1.0 - fx
                    val oneMinusFy = 1.0 - fy

                    val buf = imgBufs[f]
                    val row0 = yFloor * iw + xFloor
                    val row1 = row0 + iw

                    val c00 = buf[row0]
                    val c10 = buf[row0 + 1]
                    val c01 = buf[row1]
                    val c11 = buf[row1 + 1]

                    val w00 = oneMinusFx * oneMinusFy
                    val w10 = fx * oneMinusFy
                    val w01 = oneMinusFx * fy
                    val w11 = fx * fy

                    val r = ((c00 ushr 16) and 0xFF) * w00 +
                        ((c10 ushr 16) and 0xFF) * w10 +
                        ((c01 ushr 16) and 0xFF) * w01 +
                        ((c11 ushr 16) and 0xFF) * w11
                    val g = ((c00 ushr 8) and 0xFF) * w00 +
                        ((c10 ushr 8) and 0xFF) * w10 +
                        ((c01 ushr 8) and 0xFF) * w01 +
                        ((c11 ushr 8) and 0xFF) * w11
                    val b = (c00 and 0xFF) * w00 +
                        (c10 and 0xFF) * w10 +
                        (c01 and 0xFF) * w01 +
                        (c11 and 0xFF) * w11

                    sumR += r * weight
                    sumG += g * weight
                    sumB += b * weight
                    sumW += weight
                }

                outPixels[outIdx++] = if (sumW > 0.0) {
                    val invW = 1.0 / sumW
                    val ir = (sumR * invW).toInt().coerceIn(0, 255)
                    val ig = (sumG * invW).toInt().coerceIn(0, 255)
                    val ib = (sumB * invW).toInt().coerceIn(0, 255)
                    (0xFF shl 24) or (ir shl 16) or (ig shl 8) or ib
                } else {
                    0xFF080D16.toInt()
                }
            }
        }
    }
}
