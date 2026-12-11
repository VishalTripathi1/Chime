package com.messaging.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException

/** Call on a worker thread: camera originals can be much larger than the upload. */
object CameraPhotos {
    fun prepare(original: File): File {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(original.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Invalid camera image")
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1920) sample *= 2
        val source = BitmapFactory.decodeFile(original.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("Couldn't read camera image")
        var oriented: Bitmap? = null
        var resized: Bitmap? = null
        val output = File(original.parentFile, "chime_${original.name}")
        try {
            val exif = ExifInterface(original)
            val matrix = Matrix().apply {
                if (exif.isFlipped) postScale(-1f, 1f)
                postRotate(exif.rotationDegrees.toFloat())
            }
            oriented = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            val scale = minOf(1f, 1920f / maxOf(oriented.width, oriented.height))
            resized = if (scale < 1f) Bitmap.createScaledBitmap(oriented,
                (oriented.width * scale).toInt().coerceAtLeast(1), (oriented.height * scale).toInt().coerceAtLeast(1), true) else oriented
            output.outputStream().use { if (!resized.compress(Bitmap.CompressFormat.JPEG, 90, it)) throw IOException("Couldn't encode photo") }
            return output
        } catch (e: Exception) {
            output.delete()
            throw e
        } finally {
            if (resized !== oriented) resized?.recycle()
            if (oriented !== source) oriented?.recycle()
            source.recycle()
        }
    }

    fun saveToGallery(context: Context, photo: File) {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, photo.name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Chime")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Couldn't create gallery entry")
            try {
                resolver.openOutputStream(uri)?.use { out -> photo.inputStream().use { it.copyTo(out) } }
                    ?: throw IOException("Couldn't write gallery photo")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Chime")
            if (!directory.exists() && !directory.mkdirs()) throw IOException("Couldn't create gallery folder")
            val destination = File(directory, photo.name)
            try { photo.copyTo(destination, overwrite = true) }
            catch (e: Exception) { destination.delete(); throw e }
            MediaScannerConnection.scanFile(context, arrayOf(destination.path), arrayOf("image/jpeg"), null)
        }
    }
}
