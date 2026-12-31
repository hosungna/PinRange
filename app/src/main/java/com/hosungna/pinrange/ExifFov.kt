package com.hosungna.pinrange

import android.content.Context
import android.net.Uri
import androidx.exifinterface.media.ExifInterface

/**
 * Auto FOV for uploaded photos from EXIF:
 *  - FocalLengthIn35mmFilm (preferred) → long-axis FOV via the 4:3 35mm-equivalent formula
 *  - FocalLength (physical mm) → long-axis FOV against the typical 7.0 mm phone sensor long side
 * Returns the photo's long-axis FOV in degrees, or null when the file carries no focal data.
 */
object ExifFov {
    fun longVfovDeg(context: Context, uri: Uri): Double? {
        return try {
            val exif = context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) } ?: return null
            val f35 = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0.0)
            if (f35 > 0.0) return Logic.vfovFromFocal35(f35)
            val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
            if (focal > 0.0) return Logic.vfovFromFocal(Logic.DEFAULT_SENSOR_LONG_MM, focal)
            null
        } catch (_: Exception) {
            null
        }
    }

    /** EXIF orientation → clockwise rotation degrees to apply (for API 24–27 picker decodes). */
    fun orientationDegrees(context: Context, uri: Uri): Int {
        return try {
            val exif = context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) } ?: return 0
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }

    /** 35mm-equivalent focal length (for prefilling the custom focal dialog), if present. */
    fun focal35(context: Context, uri: Uri): Double? {
        return try {
            val exif = context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) } ?: return null
            val f35 = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0.0)
            if (f35 > 0.0) f35 else null
        } catch (_: Exception) {
            null
        }
    }
}
