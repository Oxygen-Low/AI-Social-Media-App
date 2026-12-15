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
        FileOutputStream(file).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        file.absolutePath
    }

    suspend fun saveUri(uri: Uri, prefix: String = "pick"): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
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
                FileOutputStream(file).use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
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
                val decoded = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
                scaleBitmapIfNeeded(decoded, maxDimension)
            }.getOrNull()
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
