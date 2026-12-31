package com.hosungna.pinrange

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * Pure PinRange math — distance from a photo, honest uncertainty range, slope "Plays Like",
 * calibration, club suggestion, unit conversion, formatting and JSON persistence.
 *
 * Mirrored 1:1 in tools/logic_test.py (Python) and PinRange/Logic.swift (iOS). Keep all three
 * in sync.
 */
object Logic {

    // ── Constants ────────────────────────────────────────────────────────────
    const val YARDS_PER_METER = 1.0936133
    const val METERS_PER_YARD = 0.9144
    const val FEET_PER_METER = 3.2808399

    /** Default flagstick height: 7.0 ft = 2.1336 m (displays "7.0 ft" / "2.13 m"). */
    const val DEFAULT_FLAG_HEIGHT_M = 2.1336
    const val MIN_FLAG_M = 1.5
    const val MAX_FLAG_M = 3.7

    /** Typical phone main-camera vertical FOV (portrait, long axis) when no lens data exists. */
    const val DEFAULT_LONG_VFOV_DEG = 70.0
    /** Typical phone main camera sensor long side (mm) for physical focal-length fallback. */
    const val DEFAULT_SENSOR_LONG_MM = 7.0
    /** 4:3 sensor: half of the long side for a 43.27 mm (35mm-format) diagonal = 17.31 mm. */
    const val FOCAL35_HALF_LONG_MM = 17.31
    /** 4:3 sensor short side / long side. */
    const val ASPECT_SHORT_OVER_LONG = 0.75
    const val MIN_CUSTOM_FOCAL35 = 8.0
    const val MAX_CUSTOM_FOCAL35 = 300.0

    /** Each marker end can be off by about ±1 px → the span can change by ±2 px. */
    const val TAP_ERROR_PX = 1.0
    /** Relative lens/FOV uncertainty: ±3% uncalibrated, ±1.5% once the lens is calibrated. */
    const val FOV_ERROR_BASE = 0.03
    const val FOV_ERROR_CALIBRATED = 0.015
    /** Past 120 yd the range widens by an extra 4% per further 120 yd. */
    const val LONG_RANGE_YD = 120.0
    const val LONG_RANGE_EXTRA = 0.04

    /** Plays Like: horizontal distance + 1.0 × elevation gain uphill / 0.7 × loss downhill. */
    const val UPHILL_FACTOR = 1.0
    const val DOWNHILL_FACTOR = 0.7
    /** Slope is clamped to ±20°; the in-app slider spans ±15°. */
    const val MAX_SLOPE_DEG = 20.0
    const val SLIDER_SLOPE_DEG = 15.0

    const val MIN_MARKER_PX = 2.0
    const val MIN_CAL = 0.5
    const val MAX_CAL = 2.0
    const val MIN_CAL_DISTANCE_M = 9.0      // ~10 yd
    const val MAX_CAL_DISTANCE_M = 370.0    // ~400 yd
    const val MAX_BAG_DISTANCE = 400.0

    /** Default bag (carry distances in yards, Driver → LW). */
    val DEFAULT_BAG: List<BagClub> = listOf(
        BagClub("DR", 230.0), BagClub("3W", 210.0), BagClub("5W", 195.0), BagClub("4i", 175.0),
        BagClub("5i", 165.0), BagClub("6i", 155.0), BagClub("7i", 145.0), BagClub("8i", 135.0),
        BagClub("9i", 125.0), BagClub("PW", 115.0), BagClub("GW", 100.0), BagClub("SW", 80.0),
        BagClub("LW", 60.0)
    )

    // ── FOV / focal length ───────────────────────────────────────────────────

    /** Vertical FOV (deg) for a sensor dimension [sensorAxisMm] along the photo's vertical axis. */
    fun vfovFromFocal(sensorAxisMm: Double, focalMm: Double): Double {
        if (sensorAxisMm <= 0.0 || focalMm <= 0.0) return DEFAULT_LONG_VFOV_DEG
        return Math.toDegrees(2.0 * atan(sensorAxisMm / (2.0 * focalMm)))
    }

    /** Long-axis FOV (deg) from a 35mm-equivalent focal length (4:3 phone sensor, portrait axis). */
    fun vfovFromFocal35(focal35Mm: Double): Double {
        if (focal35Mm <= 0.0) return DEFAULT_LONG_VFOV_DEG
        return Math.toDegrees(2.0 * atan(FOCAL35_HALF_LONG_MM / focal35Mm))
    }

    /** Short-axis (landscape vertical) FOV from the long-axis FOV on a 4:3 sensor. */
    fun vfovShortFromLong(longVfovDeg: Double): Double {
        return Math.toDegrees(2.0 * atan(tan(Math.toRadians(longVfovDeg) / 2.0) * ASPECT_SHORT_OVER_LONG))
    }

    /** The photo's vertical-axis FOV: portrait images use the long axis, landscape images the short. */
    fun verticalVfovForImage(longVfovDeg: Double, imageW: Int, imageH: Int): Double {
        return if (imageH >= imageW) longVfovDeg else vfovShortFromLong(longVfovDeg)
    }

    /** Vertical FOV for a custom 35mm-equivalent focal length, oriented to the photo's shape. */
    fun verticalVfovFromFocal35(focal35Mm: Double, imageW: Int, imageH: Int): Double {
        return verticalVfovForImage(vfovFromFocal35(focal35Mm), imageW, imageH)
    }

    /** Lens chip zoom factor (0.5× ultra-wide … 5× tele) applied to the 1× vertical FOV. */
    fun vfovForZoom(baseVfovDeg: Double, zoom: Double): Double {
        if (zoom <= 0.0) return baseVfovDeg
        return Math.toDegrees(2.0 * atan(tan(Math.toRadians(baseVfovDeg) / 2.0) / zoom))
    }

    /** Pinhole focal length in pixels for an image of [imageHeightPx] and vertical FOV [vfovDeg]. */
    fun focalPx(imageHeightPx: Int, vfovDeg: Double): Double {
        return (imageHeightPx / 2.0) / tan(Math.toRadians(vfovDeg) / 2.0)
    }

    // ── Distance ─────────────────────────────────────────────────────────────

    /**
     * Pinhole distance: d = H · f_px / p, with f_px = (imageH / 2) / tan(vFOV / 2).
     * Returns metres, or null when the inputs cannot produce a measurement.
     */
    fun rawDistanceM(markerPx: Double, imageHeightPx: Int, vfovDeg: Double, flagHeightM: Double): Double? {
        if (markerPx < MIN_MARKER_PX || imageHeightPx <= 0 || vfovDeg <= 0.0 || flagHeightM <= 0.0) return null
        return flagHeightM * focalPx(imageHeightPx, vfovDeg) / markerPx
    }

    fun clampCal(factor: Double): Double = min(max(factor, MIN_CAL), MAX_CAL)

    /** Calibrated straight-line distance in metres: raw distance × per-lens scale factor. */
    fun straightDistanceM(
        markerPx: Double, imageHeightPx: Int, vfovDeg: Double, flagHeightM: Double, calFactor: Double
    ): Double? {
        val raw = rawDistanceM(markerPx, imageHeightPx, vfovDeg, flagHeightM) ?: return null
        return raw * clampCal(calFactor)
    }

    /**
     * Honest uncertainty range (low, high) in metres around the calibrated straight distance:
     *  - ±[TAP_ERROR_PX] on each marker end widens/narrows the pixel span by ±2 px
     *  - FOV uncertainty ±3% uncalibrated, ±1.5% when calibrated
     *  - past 120 yd: +4% per further 120 yd on both ends
     */
    fun uncertaintyRangeM(
        markerPx: Double, imageHeightPx: Int, vfovDeg: Double, flagHeightM: Double,
        calFactor: Double, calibrated: Boolean
    ): Pair<Double, Double>? {
        val mid = straightDistanceM(markerPx, imageHeightPx, vfovDeg, flagHeightM, calFactor) ?: return null
        val cal = clampCal(calFactor)
        val fovErr = if (calibrated) FOV_ERROR_CALIBRATED else FOV_ERROR_BASE
        val pClose = markerPx + 2.0 * TAP_ERROR_PX
        val pFar = max(MIN_MARKER_PX, markerPx - 2.0 * TAP_ERROR_PX)
        // A wider true FOV (or a longer span) puts the flag closer; a narrower FOV (or shorter span) farther.
        val dClose = flagHeightM * focalPx(imageHeightPx, vfovDeg * (1.0 + fovErr)) / pClose * cal
        val dFar = flagHeightM * focalPx(imageHeightPx, vfovDeg * (1.0 - fovErr)) / pFar * cal
        val dYards = mToYd(mid)
        val extra = max(0.0, dYards - LONG_RANGE_YD) / LONG_RANGE_YD * LONG_RANGE_EXTRA
        val low = min(dClose * (1.0 - extra), mid)
        val high = max(dFar * (1.0 + extra), mid)
        return Pair(low, high)
    }

    // ── Slope / Plays Like ───────────────────────────────────────────────────

    fun clampSlope(deg: Double): Double = min(max(deg, -MAX_SLOPE_DEG), MAX_SLOPE_DEG)

    /**
     * Camera elevation above horizontal from an accelerometer reading (m/s², includes gravity;
     * portrait, back camera facing away): pitch = atan2(−az, ay). + = camera aiming uphill.
     */
    fun pitchFromAccel(ax: Double, ay: Double, az: Double): Double {
        if (abs(ay) < 1e-6 && abs(az) < 1e-6) return 0.0
        return clampSlope(Math.toDegrees(atan2(-az, ay)))
    }

    /** Same pitch from a gravity vector (iOS CoreMotion): pitch = atan2(gz, −gy). */
    fun pitchFromGravity(gx: Double, gy: Double, gz: Double): Double {
        if (abs(gy) < 1e-6 && abs(gz) < 1e-6) return 0.0
        return clampSlope(Math.toDegrees(atan2(gz, -gy)))
    }

    /** Horizontal distance d_h = d·cos θ and signed elevation change Δh = d·sin θ (metres). */
    fun slopeComponents(distanceM: Double, slopeDeg: Double): Pair<Double, Double> {
        val th = Math.toRadians(clampSlope(slopeDeg))
        return Pair(distanceM * cos(th), distanceM * sin(th))
    }

    /**
     * Simple golf Plays Like estimate: d_h + Δh·1.0 uphill / d_h + Δh·0.7 downhill.
     * An estimate only — labelled as such in the UI.
     */
    fun playsLikeM(distanceM: Double, slopeDeg: Double): Double {
        val (h, dh) = slopeComponents(distanceM, slopeDeg)
        val factor = if (dh >= 0.0) UPHILL_FACTOR else DOWNHILL_FACTOR
        return h + dh * factor
    }

    // ── Calibration ──────────────────────────────────────────────────────────

    /** Scale factor for a lens from a known-distance calibration: known / raw. */
    fun calibrationFactor(rawM: Double?, knownM: Double): Double? {
        if (rawM == null || rawM <= 0.0 || knownM <= 0.0) return null
        return clampCal(knownM / rawM)
    }

    // ── Units & formatting ───────────────────────────────────────────────────

    fun mToYd(m: Double): Double = m * YARDS_PER_METER
    fun ydToM(y: Double): Double = y / YARDS_PER_METER
    fun mToFt(m: Double): Double = m * FEET_PER_METER
    fun ftToM(ft: Double): Double = ft / FEET_PER_METER

    fun roundInt(x: Double): Int = Math.round(x).toInt()

    fun roundTo(x: Double, decimals: Int): Double {
        var f = 1.0
        repeat(decimals) { f *= 10.0 }
        return Math.round(x * f) / f
    }

    fun unitLabel(units: Units): String = if (units == Units.YD) "yds" else "m"
    fun flagUnitLabel(units: Units): String = if (units == Units.YD) "ft" else "m"

    /** Distance value rounded to whole yds or m, no unit suffix. */
    fun formatDistNum(m: Double, units: Units): String {
        return roundInt(if (units == Units.YD) mToYd(m) else m).toString()
    }

    /** "125 yds" / "114 m". */
    fun formatDist(m: Double, units: Units): String = formatDistNum(m, units) + " " + unitLabel(units)

    /** "118–132" (or a single value when both ends round equal) — unit shown separately in the HUD. */
    fun formatRangeVal(lowM: Double, highM: Double, units: Units): String {
        val lo = roundInt(if (units == Units.YD) mToYd(lowM) else lowM)
        val hi = roundInt(if (units == Units.YD) mToYd(highM) else highM)
        return if (lo >= hi) hi.toString() else "$lo–$hi"
    }

    fun formatRange(lowM: Double, highM: Double, units: Units): String =
        formatRangeVal(lowM, highM, units) + " " + unitLabel(units)

    /** Flagstick height text: "7.0 ft" (imperial) / "2.13 m" (metric). */
    fun flagHeightText(flagM: Double, units: Units): String {
        return if (units == Units.YD) {
            String.format(Locale.US, "%.1f", mToFt(flagM)) + " ft"
        } else {
            String.format(Locale.US, "%.3g", flagM) + " m"
        }
    }

    /** Value typed in the flag-height dialog (in the current unit) → metres, clamped. */
    fun flagHeightFromInput(value: Double, units: Units): Double {
        val m = if (units == Units.YD) ftToM(value) else value
        return min(max(m, MIN_FLAG_M), MAX_FLAG_M)
    }

    /** Value shown in the flag-height dialog input (in the current unit). */
    fun flagHeightInputValue(flagM: Double, units: Units): Double {
        return roundTo(if (units == Units.YD) mToFt(flagM) else flagM, 2)
    }

    /** Simple slope number for labels: "4.0" (absolute value, one decimal). */
    fun fmtSlope(deg: Double): String = String.format(Locale.US, "%.1f", abs(deg))

    /** FOV with one decimal: "70.0". */
    fun fmtFov(vfovDeg: Double): String = String.format(Locale.US, "%.1f", vfovDeg)

    /** Calibration factor with three decimals: "1.034". */
    fun fmtFactor(factor: Double): String = String.format(Locale.US, "%.3f", factor)

    /** Club carry distance in the current unit, whole number. */
    fun bagDisplayValue(carryYd: Double, units: Units): Int {
        return roundInt(if (units == Units.YD) carryYd else carryYd * METERS_PER_YARD)
    }

    /** Right-hand side of the bag dialog → canonical yards. */
    fun bagValueFromInput(value: Double, units: Units): Double {
        val yd = if (units == Units.YD) value else value / METERS_PER_YARD
        return roundTo(min(max(yd, 0.0), MAX_BAG_DISTANCE), 1)
    }

    // ── Club suggestion ──────────────────────────────────────────────────────

    /**
     * Up to two clubs nearest the target distance (metres). The second club is added when it is
     * within 5 yd of the closest club's gap and within 20 yd of the target, e.g. "PW / 9i".
     */
    fun suggestClubs(targetM: Double, bag: List<BagClub>): List<String> {
        if (bag.isEmpty() || targetM <= 0.0) return emptyList()
        val usable = bag.filter { it.carryYd > 0.0 }
        if (usable.isEmpty()) return emptyList()
        val t = mToYd(targetM)
        // Nearest first; on a tie prefer the longer club (deterministic across platforms).
        val ordered = usable.sortedWith(compareBy({ abs(it.carryYd - t) }, { -it.carryYd }))
        val best = ordered[0]
        val out = mutableListOf(best.code)
        if (ordered.size > 1) {
            val second = ordered[1]
            val d1 = abs(best.carryYd - t)
            val d2 = abs(second.carryYd - t)
            if (d2 <= d1 + 5.0 && d2 <= 20.0) out.add(second.code)
        }
        return out
    }

    // ── Dates ────────────────────────────────────────────────────────────────

    fun todayKey(nowMs: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance()
        c.timeInMillis = nowMs
        return String.format(
            Locale.US, "%04d-%02d-%02d",
            c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun formatStamp(ms: Long, lang: Lang): String {
        val pattern = if (lang == Lang.KO) "M월 d일 a h:mm" else "MMM d, h:mm a"
        val locale = if (lang == Lang.KO) Locale.KOREA else Locale.US
        return SimpleDateFormat(pattern, locale).format(Date(ms))
    }

    // ── Persistence (org.json) ───────────────────────────────────────────────

    fun defaultSettings(lang: Lang): AppSettings = AppSettings(
        lang = lang,
        units = Units.YD,
        flagHeightM = DEFAULT_FLAG_HEIGHT_M,
        bag = DEFAULT_BAG,
        calibration = emptyMap(),
        lastLensKey = "1x"
    )

    fun settingsToJson(s: AppSettings): String {
        val o = JSONObject()
        o.put("lang", s.lang.name)
        o.put("units", s.units.name)
        o.put("flagHeightM", s.flagHeightM)
        o.put("lastLensKey", s.lastLensKey)
        val bag = JSONArray()
        for (c in s.bag) {
            bag.put(JSONObject().put("code", c.code).put("carryYd", c.carryYd))
        }
        o.put("bag", bag)
        val cal = JSONObject()
        for ((k, v) in s.calibration) cal.put(k, v)
        o.put("calibration", cal)
        return o.toString()
    }

    fun settingsFromJson(json: String?): AppSettings? {
        if (json.isNullOrBlank()) return null
        return try {
            val o = JSONObject(json)
            val lang = if (o.optString("lang", "EN") == "KO") Lang.KO else Lang.EN
            val units = if (o.optString("units", "YD") == "M") Units.M else Units.YD
            val flag = min(max(o.optDouble("flagHeightM", DEFAULT_FLAG_HEIGHT_M), MIN_FLAG_M), MAX_FLAG_M)
            val bag = mutableListOf<BagClub>()
            val bagArr = o.optJSONArray("bag")
            if (bagArr != null) {
                for (i in 0 until bagArr.length()) {
                    val c = bagArr.optJSONObject(i) ?: continue
                    val code = c.optString("code")
                    val carry = c.optDouble("carryYd", 0.0)
                    if (code.isNotEmpty()) bag.add(BagClub(code, if (carry.isNaN()) 0.0 else carry))
                }
            }
            val cal = mutableMapOf<String, Double>()
            val calObj = o.optJSONObject("calibration")
            if (calObj != null) {
                val keys = calObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = calObj.optDouble(k, Double.NaN)
                    if (!v.isNaN()) cal[k] = clampCal(v)
                }
            }
            AppSettings(
                lang = lang,
                units = units,
                flagHeightM = flag,
                bag = if (bag.isEmpty()) DEFAULT_BAG else bag,
                calibration = cal,
                lastLensKey = o.optString("lastLensKey", "1x")
            )
        } catch (_: Exception) {
            null
        }
    }

    fun entriesToJson(list: List<LogEntry>): String {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("id", e.id).put("createdAt", e.createdAt).put("dateKey", e.dateKey)
                    .put("straightM", e.straightM).put("lowM", e.lowM).put("highM", e.highM)
                    .put("playsLikeM", e.playsLikeM).put("slopeDeg", e.slopeDeg)
                    .put("slopeEnabled", e.slopeEnabled).put("lensKey", e.lensKey)
                    .put("vfovDeg", e.vfovDeg).put("club", e.club)
                    .put("flagHeightM", e.flagHeightM).put("markerPx", e.markerPx)
                    .put("imageHeightPx", e.imageHeightPx)
                    .put("photoPath", e.photoPath ?: JSONObject.NULL)
            )
        }
        return arr.toString()
    }

    fun entriesFromJson(json: String?): List<LogEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val out = mutableListOf<LogEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    LogEntry(
                        id = o.optString("id"),
                        createdAt = o.optLong("createdAt"),
                        dateKey = o.optString("dateKey"),
                        straightM = o.optDouble("straightM"),
                        lowM = o.optDouble("lowM"),
                        highM = o.optDouble("highM"),
                        playsLikeM = o.optDouble("playsLikeM"),
                        slopeDeg = o.optDouble("slopeDeg"),
                        slopeEnabled = o.optBoolean("slopeEnabled", false),
                        lensKey = o.optString("lensKey", "1x"),
                        vfovDeg = o.optDouble("vfovDeg", DEFAULT_LONG_VFOV_DEG),
                        club = o.optString("club"),
                        flagHeightM = o.optDouble("flagHeightM", DEFAULT_FLAG_HEIGHT_M),
                        markerPx = o.optDouble("markerPx"),
                        imageHeightPx = o.optInt("imageHeightPx"),
                        photoPath = if (o.isNull("photoPath")) null else o.optString("photoPath")
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}
