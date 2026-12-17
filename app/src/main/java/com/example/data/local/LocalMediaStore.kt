package com.example.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.DrawableRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

class LocalMediaStore(private val context: Context) {
    private val mediaDir: File
        get() = File(context.filesDir, "media").apply {
            if (!exists()) mkdirs()
        }

    /** The directory every stored image lives in (used by backup/restore). */
    fun mediaDirectory(): File = mediaDir

    suspend fun saveBitmap(bitmap: Bitmap, prefix: String = "img"): String = withContext(Dispatchers.IO) {
        val fileName = "${prefix}_${UUID.randomUUID()}.jpg"
        val file = File(mediaDir, fileName)
        val scaled = scaleBitmapIfNeeded(bitmap, maxDimension = 1280)
        val encoded = FileOutputStream(file).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        // A failed/recycled-bitmap encode must not be reported as a saved
        // image: the path would later decode to nothing (or a truncated file).
        if (!encoded || file.length() == 0L) {
            file.delete()
            throw IOException("Could not encode image to $fileName")
        }
        file.absolutePath
    }

    suspend fun saveUri(uri: Uri, prefix: String = "pick"): String? = withContext(Dispatchers.IO) {
        runCatching {
            // Bounds pass first: a full-resolution user photo can OOM.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return@withContext null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
            val options = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, 2048)
            }
            val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            } ?: return@withContext null
            saveBitmap(bitmap, prefix)
        }.getOrNull()
    }

    suspend fun saveDrawableResource(@DrawableRes resId: Int, fileName: String): String =
        withContext(Dispatchers.IO) {
            val file = File(mediaDir, fileName)
            if (!file.exists()) {
                val bitmap = BitmapFactory.decodeResource(context.resources, resId)
                val scaled = scaleBitmapIfNeeded(bitmap, maxDimension = 1024)
                val encoded = FileOutputStream(file).use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
                if (!encoded) {
                    file.delete()
                    throw IOException("Could not encode drawable $resId to $fileName")
                }
            }
            file.absolutePath
        }

    suspend fun loadBitmap(path: String?, maxDimension: Int = 1024): Bitmap? =
        withContext(Dispatchers.IO) {
            if (path.isNullOrBlank()) return@withContext null
            val file = File(path)
            if (!file.exists()) return@withContext null
            runCatching {
                // Bounds pass first so a huge image is sampled while decoding
                // instead of being fully decoded and then scaled (OOM risk).
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                val options = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                }
                val decoded = BitmapFactory.decodeFile(file.absolutePath, options)
                    ?: return@runCatching null
                scaleBitmapIfNeeded(decoded, maxDimension)
            }.getOrNull()
        }

    /** Largest power-of-two sample size that keeps both dimensions at or
     *  above [maxDimension] (the final scale handles the remainder). */
    private fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
        var sample = 1
        while (width / sample > maxDimension * 2 || height / sample > maxDimension * 2) {
            sample *= 2
        }
        return sample
    }

    fun deleteFile(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val file = File(path)
            if (file.exists() && file.parentFile?.absolutePath == mediaDir.absolutePath) {
                file.delete()
            }
        }
    }

    private fun scaleBitmapIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= maxDimension && height <= maxDimension) return bitmap
        val ratio = minOf(
            maxDimension.toFloat() / width.toFloat(),
            maxDimension.toFloat() / height.toFloat()
        )
        val newW = (width * ratio).toInt().coerceAtLeast(1)
        val newH = (height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }
}
