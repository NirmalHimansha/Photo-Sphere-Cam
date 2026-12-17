package com.example.spherecam.stitching

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedSphereMedia(
    val uri: Uri,
    val displayName: String,
    val dateAddedSec: Long,
    val width: Int,
    val height: Int,
)

/**
 * Saves stitched equirectangular JPEGs with GPano XMP metadata into MediaStore under
 * Pictures/SphereCam and queries saved photo spheres owned by the app without storage permissions.
 */
object MediaStoreSphereSaver {

    private const val RELATIVE_SUBDIR = "Pictures/SphereCam"

    fun saveJpegWithGpanoXmp(
        context: Context,
        rawStitchedJpeg: File,
        widthPx: Int,
        heightPx: Int,
        poseHeadingDeg: Double = 0.0,
    ): Uri {
        val resolver = context.contentResolver
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "SphereCam_$timestamp.jpg"

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/SphereCam",
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
            put(MediaStore.Images.Media.WIDTH, widthPx)
            put(MediaStore.Images.Media.HEIGHT, heightPx)
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert returned null")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(rawStitchedJpeg).use { input ->
                    XmpPhotoSphereWriter.streamJpegWithGpanoXmp(
                        input = input,
                        output = out,
                        widthPx = widthPx,
                        heightPx = heightPx,
                        poseHeadingDeg = poseHeadingDeg,
                    )
                }
            } ?: error("Failed to open MediaStore output stream")

            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, publishValues, null, null)
            return uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    fun listSavedSpheres(context: Context): List<SavedSphereMedia> {
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.RELATIVE_PATH,
        )
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("%$RELATIVE_SUBDIR%")
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        val items = mutableListOf<SavedSphereMedia>()
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val wCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val hCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val uri = Uri.withAppendedPath(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    id.toString(),
                )
                items += SavedSphereMedia(
                    uri = uri,
                    displayName = cursor.getString(nameCol) ?: "SphereCam.jpg",
                    dateAddedSec = cursor.getLong(dateCol),
                    width = cursor.getInt(wCol),
                    height = cursor.getInt(hCol),
                )
            }
        }
        return items
    }

    fun deleteSavedSphere(context: Context, uri: Uri): Boolean {
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) return false
        return runCatching {
            context.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }
}
