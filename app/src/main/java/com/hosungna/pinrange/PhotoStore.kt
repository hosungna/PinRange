package com.hosungna.pinrange

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import java.io.File

/** Flagstick photos and log thumbnails live only in the app's private filesDir/photos. */
object PhotoStore {
    fun dir(context: Context): File = File(context.filesDir, "photos").apply { if (!exists()) mkdirs() }

    fun scaleToMax(bmp: Bitmap, maxSide: Int): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val max = maxOf(w, h)
        if (max <= maxSide) return bmp
        val s = maxSide.toFloat() / max
        return Bitmap.createScaledBitmap(bmp, Math.max(1, (w * s).toInt()), Math.max(1, (h * s).toInt()), true)
    }

    /** Downscales and stores the photo as JPEG in filesDir/photos; returns the absolute path. */
    fun save(context: Context, bitmap: Bitmap, id: String, maxSide: Int = 1600): String? {
        return try {
            val scaled = scaleToMax(bitmap, maxSide)
            val f = File(dir(context), "$id.jpg")
            f.outputStream().use { out -> scaled.compress(Bitmap.CompressFormat.JPEG, 88, out) }
            f.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun delete(path: String?) {
        if (path.isNullOrEmpty()) return
        try {
            File(path).delete()
        } catch (_: Exception) {
        }
    }

    /** Decodes the stored photo at (at most) [reqPx] on its longer side; bounding box data. */
    fun loadBitmap(path: String?, reqPx: Int = 1600): Bitmap? {
        if (path.isNullOrEmpty()) return null
        return try {
            val f = File(path)
            if (!f.exists()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= reqPx && bounds.outHeight / (sample * 2) >= reqPx) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) {
            null
        }
    }

    fun loadThumb(path: String?, reqPx: Int): Bitmap? = loadBitmap(path, reqPx)

    fun rotate(bmp: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return bmp
        return try {
            val m = Matrix()
            m.postRotate(degrees.toFloat())
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        } catch (_: Exception) {
            bmp
        }
    }

    /** Decodes a picked photo from the system picker (already orientation-correct on API 28+). */
    fun decodeUri(context: Context, uri: Uri, maxSide: Int = 1600): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxSide && bounds.outHeight / (sample * 2) >= maxSide) sample *= 2
            val bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
            bmp?.let { scaleToMax(it, maxSide) }
        } catch (_: Exception) {
            null
        }
    }
}
