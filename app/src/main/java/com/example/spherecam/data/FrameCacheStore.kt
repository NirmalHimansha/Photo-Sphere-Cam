package com.example.spherecam.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

data class CapturedFrameRecord(
    val frameId: String,
    val targetId: Int,
    val filePath: String,
    val width: Int,
    val height: Int,
    val worldFromCamMatrix: DoubleArray,
    val tanHalfHFov: Double,
    val tanHalfVFov: Double,
    val meanLuma: Double,
    val timestampMs: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CapturedFrameRecord) return false
        return frameId == other.frameId &&
            targetId == other.targetId &&
            filePath == other.filePath &&
            width == other.width &&
            height == other.height &&
            worldFromCamMatrix.contentEquals(other.worldFromCamMatrix) &&
            tanHalfHFov == other.tanHalfHFov &&
            tanHalfVFov == other.tanHalfVFov &&
            meanLuma == other.meanLuma &&
            timestampMs == other.timestampMs
    }

    override fun hashCode(): Int {
        var result = frameId.hashCode()
        result = 31 * result + targetId
        result = 31 * result + filePath.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + worldFromCamMatrix.contentHashCode()
        result = 31 * result + tanHalfHFov.hashCode()
        result = 31 * result + tanHalfVFov.hashCode()
        result = 31 * result + meanLuma.hashCode()
        result = 31 * result + timestampMs.hashCode()
        return result
    }
}

/**
 * Persists captured JPEG frames (upright-oriented and bounded in resolution to prevent OOM)
 * along with their 3x3 worldFromCam rotation matrices and FOV tangents in app cache.
 * Enforces strict canonical path confinement inside `cacheDir/sphere_sessions`.
 */
class FrameCacheStore(context: Context) {

    private val rootDir = File(context.cacheDir, "sphere_sessions").apply { mkdirs() }

    fun createSessionDir(sessionId: String): File {
        val dir = resolveConfinedChild(rootDir, sanitizeToken(sessionId))
        dir.mkdirs()
        return dir
    }

    /**
     * Decodes a raw JPEG byte buffer from CameraX ImageCapture, bakes [rotationDegrees] into
     * the pixels so the saved file is upright, caps the long edge at [maxLongEdgePx] (~2048px,
     * which still exceeds 1:1 pixel density for 8192x4096 spheres), and writes to cache.
     */
    fun saveUprightJpegFrame(
        sessionDir: File,
        frameId: String,
        jpegBytes: ByteArray,
        rotationDegrees: Int,
        maxLongEdgePx: Int = 2048,
    ): SavedFrameDimensions {
        require(isConfinedWithin(rootDir, sessionDir)) {
            "Session directory escapes cache root"
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, boundsOpts)

        val srcMax = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (srcMax / (sampleSize * 2) >= maxLongEdgePx) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, decodeOpts)
            ?: error("Failed to decode captured JPEG frame")

        var oriented: Bitmap = decoded
        try {
            val needRotate = (rotationDegrees % 360) != 0
            val curMax = max(decoded.width, decoded.height)
            val needScale = curMax > maxLongEdgePx

            if (needRotate || needScale) {
                val matrix = Matrix()
                if (needRotate) {
                    matrix.postRotate(rotationDegrees.toFloat())
                }
                if (needScale) {
                    val scale = maxLongEdgePx.toFloat() / curMax.toFloat()
                    matrix.postScale(scale, scale)
                }
                oriented = Bitmap.createBitmap(
                    decoded,
                    0,
                    0,
                    decoded.width,
                    decoded.height,
                    matrix,
                    true,
                )
            }

            val outFile = resolveConfinedChild(sessionDir, "${sanitizeToken(frameId)}.jpg")
            FileOutputStream(outFile).use { fos ->
                oriented.compress(Bitmap.CompressFormat.JPEG, 94, fos)
            }
            return SavedFrameDimensions(
                filePath = outFile.canonicalPath,
                width = oriented.width,
                height = oriented.height,
            )
        } finally {
            if (oriented !== decoded) {
                oriented.recycle()
            }
            decoded.recycle()
        }
    }

    fun writeSessionManifest(sessionDir: File, records: List<CapturedFrameRecord>) {
        require(isConfinedWithin(rootDir, sessionDir)) {
            "Session directory escapes cache root"
        }
        val arr = JSONArray()
        for (rec in records) {
            val obj = JSONObject().apply {
                put("frameId", rec.frameId)
                put("targetId", rec.targetId)
                put("filePath", rec.filePath)
                put("width", rec.width)
                put("height", rec.height)
                put("tanHalfHFov", rec.tanHalfHFov)
                put("tanHalfVFov", rec.tanHalfVFov)
                put("meanLuma", rec.meanLuma)
                put("timestampMs", rec.timestampMs)
                val matArr = JSONArray()
                rec.worldFromCamMatrix.forEach { matArr.put(it) }
                put("worldFromCamMatrix", matArr)
            }
            arr.put(obj)
        }
        val manifestFile = resolveConfinedChild(sessionDir, "manifest.json")
        manifestFile.writeText(arr.toString(2))
    }

    fun deleteFileQuietly(path: String) {
        runCatching {
            val target = File(path)
            if (isConfinedWithin(rootDir, target)) {
                target.delete()
            }
        }
    }

    fun clearSession(sessionDir: File) {
        runCatching {
            if (isConfinedWithin(rootDir, sessionDir)) {
                sessionDir.deleteRecursively()
            }
        }
    }

    fun clearOldSessions(keepSessionId: String? = null) {
        val safeKeep = keepSessionId?.let { sanitizeToken(it) }
        rootDir.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name != safeKeep && isConfinedWithin(rootDir, child)) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    companion object {
        private val SAFE_TOKEN_REGEX = Regex("^[A-Za-z0-9_.-]+$")

        internal fun sanitizeToken(token: String): String {
            require(token.isNotBlank() && !token.contains("..") && SAFE_TOKEN_REGEX.matches(token)) {
                "Invalid identifier token"
            }
            return token
        }

        internal fun isConfinedWithin(baseDir: File, candidate: File): Boolean {
            val basePath = baseDir.canonicalPath
            val candidatePath = candidate.canonicalPath
            return candidatePath.startsWith(basePath + File.separator)
        }

        internal fun resolveConfinedChild(baseDir: File, safeChildName: String): File {
            val child = File(baseDir, safeChildName)
            require(isConfinedWithin(baseDir, child)) {
                "Resolved path escapes base directory"
            }
            return child
        }
    }
}

data class SavedFrameDimensions(
    val filePath: String,
    val width: Int,
    val height: Int,
)
