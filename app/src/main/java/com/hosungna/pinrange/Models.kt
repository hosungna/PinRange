package com.hosungna.pinrange

import android.graphics.Bitmap

enum class Lang { EN, KO }

enum class Units { YD, M }

/**
 * One club in the user's bag. Carry distances are stored in yards (canonical) and converted
 * for display in metres when the user prefers metric.
 */
data class BagClub(val code: String, val carryYd: Double)

/**
 * A selectable lens relative to the phone's main 1× camera.
 * [zoom] scales the 1× field of view (0.5 = ultra-wide, 2/3/5 = telephoto); null = custom
 * 35mm-equivalent focal length entered by the user.
 */
data class LensChoice(val key: String, val label: String, val zoom: Double?)

val LENS_CHOICES = listOf(
    LensChoice("0.5x", "0.5×", 0.5),
    LensChoice("1x", "1×", 1.0),
    LensChoice("2x", "2×", 2.0),
    LensChoice("3x", "3×", 3.0),
    LensChoice("5x", "5×", 5.0),
    LensChoice("custom", "custom", null)
)

fun lensLabel(key: String): String =
    LENS_CHOICES.firstOrNull { it.key == key }?.label ?: key

/** Persisted user settings (JSON in SharedPreferences as settings_v1). */
data class AppSettings(
    val lang: Lang,
    val units: Units,
    val flagHeightM: Double,
    val bag: List<BagClub>,
    val calibration: Map<String, Double>,
    val lastLensKey: String
)

/** A captured or uploaded photo ready for marker placement. */
data class Shot(
    val bitmap: Bitmap,
    val photoPath: String,
    /** Vertical FOV (degrees) of the photo's height axis at 1×, from camera/EXIF or the 70° default. */
    val baseVfovDeg: Double,
    /** Lens key used at capture (calibration lookup), normally "1x". */
    val autoLensKey: String,
    /** Camera tilt at capture: + uphill, − downhill, 0 level (uploaded photos: 0). */
    val capturedPitchDeg: Double,
    val fromCamera: Boolean,
    /** True when baseVfovDeg came from camera optics or EXIF; false when it is the 70° default. */
    val autoFov: Boolean
)

/** Known-distance calibration request: the lens being calibrated and the true distance in metres. */
data class CalibRequest(val knownM: Double, val lensKey: String)

/** One saved estimate in the log (stored as JSON in SharedPreferences as log_v1). */
data class LogEntry(
    val id: String,
    val createdAt: Long,
    val dateKey: String,
    val straightM: Double,
    val lowM: Double,
    val highM: Double,
    val playsLikeM: Double,
    val slopeDeg: Double,
    val slopeEnabled: Boolean,
    val lensKey: String,
    val vfovDeg: Double,
    val club: String,
    val flagHeightM: Double,
    val markerPx: Double,
    val imageHeightPx: Int,
    val photoPath: String?
)

/** What MarkerScreen hands back when the user saves an estimate to the log. */
data class MarkerOutcome(
    val straightM: Double,
    val lowM: Double,
    val highM: Double,
    val playsLikeM: Double,
    val slopeDeg: Double,
    val slopeEnabled: Boolean,
    val lensKey: String,
    val vfovDeg: Double,
    val club: String,
    val flagHeightM: Double,
    val markerPx: Double,
    val imageHeightPx: Int
)

/** A localized one-line notice (string resId + up to two string args). */
data class Notice(val resId: Int, val arg: String? = null, val arg2: String? = null)
