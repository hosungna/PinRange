package com.hosungna.pinrange

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.os.Bundle
import android.os.LocaleList
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.MobileAds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val PREFS_NAME = "pinrange_prefs"
private const val KEY_SETTINGS = "settings_v1"
private const val KEY_LOG = "log_v1"

// ─────────────────────────────────────────────────────────────────────────────
// AdMob — live IDs from hosungna.cpa@gmail.com / pub-2947983745736162
// (AdMob app "PinRange", banner "PinRange Banner"). The matching app ID
// (com.google.android.gms.ads.APPLICATION_ID) is in AndroidManifest.xml.
// ─────────────────────────────────────────────────────────────────────────────
const val ADMOB_BANNER_UNIT_ID: String = "ca-app-pub-2947983745736162/3284710554"

/** Host (Activity) context, kept outside the in-app localized context override. */
val LocalHostContext = staticCompositionLocalOf<Context> { error("Host context not provided") }

/**
 * Every visible label is read through this wrapper, built from a Context resolved for the
 * chosen in-app language (KO/EN) — never through Compose's stringResource resource cache.
 */
class LocalizedStrings(private val res: Resources) {
    fun get(id: Int, vararg args: Any): String =
        if (args.isEmpty()) res.getString(id) else res.getString(id, *args)
}

val LocalStrings = staticCompositionLocalOf<LocalizedStrings> { error("Localized strings not provided") }

/** Composable shorthand: the string for the active in-app language (KO or EN). */
@Composable
@ReadOnlyComposable
fun str(id: Int, vararg args: Any): String = LocalStrings.current.get(id, *args)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        try {
            MobileAds.initialize(this) {}
        } catch (_: Throwable) {
            // Placeholder AdMob ID: the app keeps working without ads.
        }
        setContent { PinRangeApp() }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Root state + persistence + live KO/EN and yds/m switches
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun PinRangeApp() {
    val hostContext = LocalContext.current
    val prefs = remember { hostContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var settings by remember { mutableStateOf(loadSettings(prefs)) }
    var log by remember { mutableStateOf(loadLog(prefs)) }
    var showCamera by rememberSaveable { mutableStateOf(false) }
    var activeShot by remember { mutableStateOf<Shot?>(null) }
    var calibMode by remember { mutableStateOf<CalibRequest?>(null) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    var showFlagDialog by remember { mutableStateOf(false) }
    var showBagDialog by remember { mutableStateOf(false) }
    var showCalDialog by remember { mutableStateOf(false) }
    var lastDeleted by remember { mutableStateOf<LogEntry?>(null) }
    val scope = rememberCoroutineScope()

    fun persistSettings(s: AppSettings) {
        settings = s
        prefs.edit().putString(KEY_SETTINGS, Logic.settingsToJson(s)).apply()
    }

    fun persistLog(list: List<LogEntry>) {
        log = list
        prefs.edit().putString(KEY_LOG, Logic.entriesToJson(list)).apply()
    }

    // The removed-entry bar disappears on its own after 6 seconds; only then its photo is deleted.
    LaunchedEffect(lastDeleted) {
        val pending = lastDeleted
        if (pending != null) {
            delay(6000)
            PhotoStore.delete(pending.photoPath)
            lastDeleted = null
        }
    }

    fun deleteEntry(e: LogEntry) {
        val prev = lastDeleted
        if (prev != null && prev.id != e.id) PhotoStore.delete(prev.photoPath)
        persistLog(log.filter { it.id != e.id })
        lastDeleted = e
    }

    fun undoDelete() {
        val d = lastDeleted
        if (d != null && log.none { it.id == d.id }) persistLog(listOf(d) + log)
        lastDeleted = null
    }

    fun openShot(bitmap: Bitmap, path: String, baseVfov: Double, pitch: Double, fromCamera: Boolean, autoFov: Boolean, autoLensKey: String) {
        activeShot = Shot(
            bitmap = bitmap, photoPath = path, baseVfovDeg = baseVfov, autoLensKey = autoLensKey,
            capturedPitchDeg = pitch, fromCamera = fromCamera, autoFov = autoFov
        )
    }

    // ── Camera result → store the photo → open the marker screen ────────────
    fun handleCameraCapture(bmp: Bitmap, baseVfov: Double, pitch: Double) {
        showCamera = false
        val id = "p" + System.currentTimeMillis()
        val path = PhotoStore.save(hostContext, bmp, id, 1600)
        if (path == null) {
            notice = Notice(R.string.photo_error)
            calibMode = null
            return
        }
        val stored = PhotoStore.loadBitmap(path, 1600) ?: bmp
        openShot(stored, path, baseVfov, pitch, fromCamera = true, autoFov = true, autoLensKey = "1x")
    }

    // ── Upload → decode + EXIF FOV → store → open the marker screen ──────────
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val decoded = withContext(Dispatchers.IO) {
                    val bmp = PhotoStore.decodeUri(hostContext, uri, 1600)
                    if (bmp == null) null else {
                        val rot = ExifFov.orientationDegrees(hostContext, uri)
                        if (rot != 0) PhotoStore.rotate(bmp, rot) else bmp
                    }
                }
                val longVfov = withContext(Dispatchers.IO) { ExifFov.longVfovDeg(hostContext, uri) }
                if (decoded == null) {
                    notice = Notice(R.string.photo_error)
                    calibMode = null
                } else {
                    val id = "p" + System.currentTimeMillis()
                    val path = withContext(Dispatchers.IO) { PhotoStore.save(hostContext, decoded, id, 1600) }
                    val stored = withContext(Dispatchers.IO) { PhotoStore.loadBitmap(path, 1600) } ?: decoded
                    val lf = longVfov ?: Logic.DEFAULT_LONG_VFOV_DEG
                    val baseVfov = Logic.verticalVfovForImage(lf, stored.width, stored.height)
                    openShot(stored, path ?: "", baseVfov, 0.0, fromCamera = false, autoFov = longVfov != null, autoLensKey = "1x")
                }
            }
        } else {
            calibMode = null
        }
    }

    fun launchUpload() {
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    fun saveOutcome(o: MarkerOutcome) {
        val shot = activeShot ?: return
        val entry = LogEntry(
            id = "e" + System.currentTimeMillis() + "-" + (1000..9999).random(),
            createdAt = System.currentTimeMillis(),
            dateKey = Logic.todayKey(),
            straightM = o.straightM, lowM = o.lowM, highM = o.highM, playsLikeM = o.playsLikeM,
            slopeDeg = o.slopeDeg, slopeEnabled = o.slopeEnabled,
            lensKey = o.lensKey, vfovDeg = o.vfovDeg, club = o.club,
            flagHeightM = o.flagHeightM, markerPx = o.markerPx, imageHeightPx = o.imageHeightPx,
            photoPath = shot.photoPath
        )
        persistLog(listOf(entry) + log)
        activeShot = null
        calibMode = null
        notice = null
    }

    fun closeMarker() {
        PhotoStore.delete(activeShot?.photoPath)
        activeShot = null
        calibMode = null
    }

    fun saveCalibration(lensKey: String, factor: Double, knownM: Double) {
        val rounded = Logic.roundTo(factor, 4)
        persistSettings(
            settings.copy(
                calibration = settings.calibration + (lensKey to rounded),
                lastLensKey = lensKey
            )
        )
        PhotoStore.delete(activeShot?.photoPath)
        activeShot = null
        calibMode = null
        notice = Notice(R.string.cal_saved, lensLabel(lensKey), Logic.fmtFactor(rounded))
    }

    CompositionLocalProvider(LocalHostContext provides hostContext) {
        LocalizedContent(settings.lang) {
            PinRangeTheme {
                val shot = activeShot
                when {
                    shot != null -> {
                        BackHandler { closeMarker() }
                        MarkerScreen(
                            shot = shot,
                            settings = settings,
                            calib = calibMode,
                            onClose = { closeMarker() },
                            onSaveLog = { saveOutcome(it) },
                            onSaveCalibration = { lensKey, factor, knownM -> saveCalibration(lensKey, factor, knownM) }
                        )
                    }
                    showCamera -> {
                        CameraScreen(
                            onClose = {
                                showCamera = false
                                if (calibMode != null) calibMode = null
                            },
                            onCapture = { bmp, baseVfov, pitch -> handleCameraCapture(bmp, baseVfov, pitch) }
                        )
                    }
                    else -> {
                        HomeScreen(
                            settings = settings,
                            log = log,
                            notice = notice,
                            undoEntry = lastDeleted,
                            onLangChange = { persistSettings(settings.copy(lang = it)) },
                            onUnitsChange = { persistSettings(settings.copy(units = it)) },
                            onTakePhoto = { showCamera = true },
                            onUpload = { launchUpload() },
                            onCalibrate = { showCalDialog = true },
                            onEditFlag = { showFlagDialog = true },
                            onEditBag = { showBagDialog = true },
                            onDeleteEntry = { deleteEntry(it) },
                            onUndo = { undoDelete() },
                            onDismissNotice = { notice = null }
                        )
                    }
                }

                if (showFlagDialog) {
                    FlagHeightDialog(
                        flagM = settings.flagHeightM,
                        units = settings.units,
                        onDismiss = { showFlagDialog = false },
                        onApply = { persistSettings(settings.copy(flagHeightM = it)); showFlagDialog = false }
                    )
                }
                if (showBagDialog) {
                    BagDialog(
                        bag = settings.bag,
                        units = settings.units,
                        onDismiss = { showBagDialog = false },
                        onSave = { b -> persistSettings(settings.copy(bag = b)); showBagDialog = false }
                    )
                }
                if (showCalDialog) {
                    CalibrationDialog(
                        units = settings.units,
                        lastLensKey = settings.lastLensKey,
                        calibration = settings.calibration,
                        onDismiss = { showCalDialog = false },
                        onStart = { knownM, lensKey, useCamera ->
                            showCalDialog = false
                            calibMode = CalibRequest(knownM, lensKey)
                            if (useCamera) showCamera = true else launchUpload()
                        }
                    )
                }
            }
        }
    }
}

/**
 * Wraps the UI in the chosen in-app language (KO or EN) so it switches live on every phone:
 * the Configuration carries the explicit Locale AND LocaleList and is provided via both
 * LocalConfiguration and LocalContext, every label goes through LocalStrings, and key(lang)
 * discards the previous language's composition so no remembered text survives.
 */
@Composable
fun LocalizedContent(lang: Lang, content: @Composable () -> Unit) {
    val hostContext = LocalHostContext.current
    val config = remember(lang, hostContext) {
        val locale = if (lang == Lang.KO) Locale.KOREAN else Locale.ENGLISH
        Configuration(hostContext.resources.configuration).apply {
            setLocale(locale)
            setLocales(LocaleList(locale))
        }
    }
    val localized = remember(lang, hostContext, config) {
        hostContext.createConfigurationContext(config)
    }
    val strings = remember(localized) { LocalizedStrings(localized.resources) }
    CompositionLocalProvider(
        LocalContext provides localized,
        LocalConfiguration provides config,
        LocalStrings provides strings
    ) {
        key(lang) { content() }
    }
}

private fun loadSettings(prefs: SharedPreferences): AppSettings {
    prefs.getString(KEY_SETTINGS, null)?.let { json ->
        Logic.settingsFromJson(json)?.let { return it }
    }
    val defaultLang = if (Locale.getDefault().language == "ko") Lang.KO else Lang.EN
    return Logic.defaultSettings(defaultLang)
}

private fun loadLog(prefs: SharedPreferences): List<LogEntry> =
    Logic.entriesFromJson(prefs.getString(KEY_LOG, null))

// ─────────────────────────────────────────────────────────────────────────────
// HOME
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun HomeScreen(
    settings: AppSettings,
    log: List<LogEntry>,
    notice: Notice?,
    undoEntry: LogEntry?,
    onLangChange: (Lang) -> Unit,
    onUnitsChange: (Units) -> Unit,
    onTakePhoto: () -> Unit,
    onUpload: () -> Unit,
    onCalibrate: () -> Unit,
    onEditFlag: () -> Unit,
    onEditBag: () -> Unit,
    onDeleteEntry: (LogEntry) -> Unit,
    onUndo: () -> Unit,
    onDismissNotice: () -> Unit
) {
    val pal = LocalPalette.current

    Scaffold(
        containerColor = pal.bg,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        bottomBar = {
            Column(Modifier.fillMaxWidth()) {
                if (undoEntry != null) UndoBar(onUndo = onUndo)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(pal.bg)
                        .padding(horizontal = 16.dp)
                        .padding(top = 6.dp, bottom = 6.dp)
                ) {
                    // Big thumb-friendly primary action
                    Button(
                        onClick = onTakePhoto,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = pal.gold, contentColor = pal.onGold)
                    ) {
                        Text(str(R.string.take_photo), fontSize = 17.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = onUpload,
                            modifier = Modifier.weight(1f).height(50.dp),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.5.dp, pal.gold.copy(alpha = 0.75f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = pal.gold, containerColor = pal.card)
                        ) {
                            Text(str(R.string.upload_photo), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onCalibrate,
                            modifier = Modifier.weight(1f).height(50.dp),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.5.dp, pal.gold.copy(alpha = 0.75f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = pal.gold, containerColor = pal.card)
                        ) {
                            Text(str(R.string.calibrate), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                BannerAdView()
            }
        }
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            TopBar(lang = settings.lang, units = settings.units, onLangChange = onLangChange, onUnitsChange = onUnitsChange)

            if (notice != null) {
                val text = when {
                    notice.arg != null && notice.arg2 != null -> str(notice.resId, notice.arg, notice.arg2)
                    notice.arg != null -> str(notice.resId, notice.arg)
                    else -> str(notice.resId)
                }
                Text(
                    text = text + "  ✕",
                    color = pal.onGold, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pal.gold)
                        .clickable { onDismissNotice() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            // ── Hero graphic: golf green + red flagstick + gold HUD reticle ──
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .height(176.dp)
                    .clip(RoundedCornerShape(22.dp))
            ) {
                Canvas(Modifier.fillMaxSize()) { drawHero(pal) }
                Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                    Text(
                        text = Logic.formatRangeVal(Logic.ydToM(118.0), Logic.ydToM(132.0), settings.units),
                        color = pal.chalk, fontSize = 30.sp, fontWeight = FontWeight.Black, lineHeight = 32.sp
                    )
                    Text(
                        text = Logic.unitLabel(settings.units) + " · " + str(R.string.result_estimate_tag),
                        color = pal.gold, fontSize = 12.sp, fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = str(R.string.hero_plays_like, Logic.formatDist(Logic.ydToM(131.0), settings.units)),
                    color = pal.goldHi, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x660A2A1F))
                        .border(1.dp, pal.gold.copy(alpha = 0.7f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            // ── Headline ────────────────────────────────────────────────────
            Row(Modifier.padding(top = 14.dp)) {
                Text(
                    text = str(R.string.hero_pre) + " ",
                    color = pal.chalk, fontFamily = FontFamily.Serif, fontSize = 28.sp, lineHeight = 32.sp
                )
                Text(
                    text = str(R.string.hero_accent),
                    color = pal.gold, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                    fontSize = 28.sp, lineHeight = 32.sp
                )
            }
            Text(
                text = str(R.string.hero_sub),
                color = pal.muted, fontSize = 13.sp, lineHeight = 19.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp)
            )

            // ── How it works ────────────────────────────────────────────────
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(pal.card)
                    .border(1.dp, pal.border, RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Text(str(R.string.how_title).uppercase(), color = pal.gold, fontSize = 11.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(8.dp))
                HowRow(1, str(R.string.how_1))
                Spacer(Modifier.height(6.dp))
                HowRow(2, str(R.string.how_2))
                Spacer(Modifier.height(6.dp))
                HowRow(3, str(R.string.how_3))
            }

            // ── Settings card ───────────────────────────────────────────────
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(pal.card)
                    .border(1.dp, pal.border, RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(str(R.string.settings_title).uppercase(), color = pal.gold, fontSize = 11.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(4.dp))
                SettingRow(
                    title = str(R.string.flag_height),
                    value = Logic.flagHeightText(settings.flagHeightM, settings.units),
                    onClick = onEditFlag
                )
                SettingRow(
                    title = str(R.string.bag),
                    value = str(R.string.bag_sub, settings.bag.count { it.carryYd > 0.0 }),
                    onClick = onEditBag
                )
                val calText = if (settings.calibration.isEmpty()) str(R.string.calibration_none)
                else {
                    val parts = mutableListOf<String>()
                    for ((k, v) in settings.calibration) {
                        parts.add(str(R.string.calibration_factor_fmt, lensLabel(k), Logic.fmtFactor(v)))
                    }
                    parts.joinToString("   ")
                }
                SettingRow(
                    title = str(R.string.calibration_title),
                    value = calText,
                    valueGold = settings.calibration.isNotEmpty(),
                    onClick = onCalibrate
                )
            }

            // ── Estimate log ────────────────────────────────────────────────
            Text(
                text = str(R.string.log_title),
                color = pal.chalk, fontFamily = FontFamily.Serif, fontSize = 21.sp,
                modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
            )
            if (log.isEmpty()) {
                Text(
                    str(R.string.log_empty), color = pal.muted, fontSize = 12.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(pal.card)
                        .border(1.dp, pal.border, RoundedCornerShape(18.dp))
                ) {
                    log.forEachIndexed { idx, e ->
                        LogRow(entry = e, lang = settings.lang, units = settings.units, onDelete = { onDeleteEntry(e) })
                        if (idx != log.lastIndex) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(pal.border))
                        }
                    }
                }
            }

            // ── Disclaimer ──────────────────────────────────────────────────
            Text(
                text = str(R.string.disclaimer),
                color = pal.muted, fontSize = 10.5.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(top = 14.dp, bottom = 18.dp)
            )
        }
    }
}

/** Vector hero: emerald green with mowing stripes, hole, chalk pole + red pennant, gold HUD brackets. */
private fun DrawScope.drawHero(pal: Palette) {
    val w = size.width
    val h = size.height
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFF1B5C46), Color(0xFF0D3326))),
        cornerRadius = CornerRadius(22.dp.toPx())
    )
    // soft light rays from top-left
    drawCircle(
        brush = Brush.radialGradient(listOf(Color(0x22F8F7F2), Color(0x00F8F7F2)), center = Offset(w * 0.12f, h * 0.05f), radius = w * 0.7f),
        radius = w * 0.7f, center = Offset(w * 0.12f, h * 0.05f)
    )
    // putting green (striped oval)
    val gx = w * 0.68f
    val gy = h * 0.92f
    val grx = w * 0.52f
    val gry = h * 0.42f
    val ovalPath = Path().apply { addOval(Rect(gx - grx, gy - gry, gx + grx, gy + gry)) }
    drawOval(Color(0xFF1E6A52), Offset(gx - grx, gy - gry), Size(grx * 2f, gry * 2f))
    clipPath(ovalPath) {
        val stripe = gry * 0.42f
        var y = gy - gry
        var i = 0
        while (y < gy + gry) {
            if (i % 2 == 1) drawRect(Color(0x26FFFFFF), Offset(gx - grx, y), Size(grx * 2f, stripe))
            y += stripe
            i++
        }
    }
    drawOval(Color(0x80B9E4CE), Offset(gx - grx, gy - gry), Size(grx * 2f, gry * 2f), style = Stroke(1.5.dp.toPx()))

    // hole
    val holeX = w * 0.66f
    val holeY = h * 0.80f
    drawOval(Color(0xFF04120C), Offset(holeX - 16.dp.toPx(), holeY - 4.5.dp.toPx()), Size(32.dp.toPx(), 9.dp.toPx()))
    drawOval(Color(0x55F8F7F2), Offset(holeX - 16.dp.toPx(), holeY - 4.5.dp.toPx()), Size(32.dp.toPx(), 9.dp.toPx()), style = Stroke(1.dp.toPx()))

    // gold HUD brackets around the flagstick
    val left = holeX - 34.dp.toPx()
    val topY = h * 0.10f
    val right = holeX + 66.dp.toPx()
    val bottom = holeY + 8.dp.toPx()
    val arm = 14.dp.toPx()
    val sw = 2.4.dp.toPx()
    val c = pal.gold
    // TL
    drawLine(c, Offset(left, topY + arm), Offset(left, topY), sw, StrokeCap.Round)
    drawLine(c, Offset(left, topY), Offset(left + arm, topY), sw, StrokeCap.Round)
    // TR
    drawLine(c, Offset(right, topY + arm), Offset(right, topY), sw, StrokeCap.Round)
    drawLine(c, Offset(right, topY), Offset(right - arm, topY), sw, StrokeCap.Round)
    // BL
    drawLine(c, Offset(left, bottom - arm), Offset(left, bottom), sw, StrokeCap.Round)
    drawLine(c, Offset(left, bottom), Offset(left + arm, bottom), sw, StrokeCap.Round)
    // BR
    drawLine(c, Offset(right, bottom - arm), Offset(right, bottom), sw, StrokeCap.Round)
    drawLine(c, Offset(right, bottom), Offset(right - arm, bottom), sw, StrokeCap.Round)

    // flagstick pole (chalk) + red pennant + gold finial
    val poleTop = h * 0.16f
    drawLine(Color(0x55000000), Offset(holeX + 2.dp.toPx(), holeY), Offset(holeX + 2.dp.toPx(), poleTop + 2.dp.toPx()), 5.dp.toPx(), StrokeCap.Round)
    drawLine(pal.chalk, Offset(holeX, holeY), Offset(holeX, poleTop), 3.5.dp.toPx(), StrokeCap.Round)
    val fw = 52.dp.toPx()
    val fh = 26.dp.toPx()
    val pennant = Path().apply {
        moveTo(holeX + 1.dp.toPx(), poleTop - 2.dp.toPx())
        lineTo(holeX + fw, poleTop + fh * 0.42f)
        lineTo(holeX + 1.dp.toPx(), poleTop + fh)
        close()
    }
    drawPath(pennant, pal.flagRed)
    drawPath(pennant, Color(0xFFF5A39B), style = Stroke(1.dp.toPx()))
    drawCircle(pal.goldHi, 4.5.dp.toPx(), Offset(holeX, poleTop - 2.dp.toPx()))
    // tiny dashed measurement line beside the pole
    drawLine(
        pal.goldHi.copy(alpha = 0.7f),
        Offset(holeX - 18.dp.toPx(), poleTop + 4.dp.toPx()),
        Offset(holeX - 18.dp.toPx(), holeY - 2.dp.toPx()),
        1.2.dp.toPx(),
        StrokeCap.Round,
        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()), 0f)
    )
}

@Composable
private fun HowRow(n: Int, text: String) {
    val pal = LocalPalette.current
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier.size(20.dp).clip(CircleShape).background(pal.gold.copy(alpha = 0.18f))
                .border(1.dp, pal.gold, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(n.toString(), color = pal.gold, fontSize = 11.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.width(9.dp))
        Text(text, color = pal.chalk, fontSize = 12.5.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun SettingRow(title: String, value: String, valueGold: Boolean = true, onClick: () -> Unit) {
    val pal = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = pal.chalk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
            color = if (valueGold) pal.gold else pal.muted,
            fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
        Text(" ›", color = pal.muted, fontSize = 14.sp)
    }
}

@Composable
private fun LogRow(entry: LogEntry, lang: Lang, units: Units, onDelete: () -> Unit) {
    val pal = LocalPalette.current
    val thumb = remember(entry.id) { PhotoStore.loadThumb(entry.photoPath, 160) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(pal.cardDeep),
            contentAlignment = Alignment.Center
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text("⛳", fontSize = 20.sp)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = Logic.formatRange(entry.lowM, entry.highM, units) + "   ·   " + Logic.formatStamp(entry.createdAt, lang),
                color = pal.muted, fontSize = 10.5.sp
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = if (entry.slopeEnabled && abs(entry.slopeDeg) >= 0.05) {
                    str(
                        R.string.log_straight_plays,
                        Logic.formatDist(entry.straightM, units),
                        Logic.formatDist(entry.playsLikeM, units)
                    )
                } else {
                    str(R.string.log_straight_only, Logic.formatDist(entry.straightM, units))
                },
                color = pal.chalk, fontSize = 13.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(1.dp))
            val meta = buildString {
                append(str(R.string.log_meta_lens, lensLabel(entry.lensKey), Logic.fmtFov(entry.vfovDeg)))
                if (entry.club.isNotBlank()) append(" · ").append(str(R.string.log_meta_club, entry.club))
            }
            Text(meta, color = pal.gold, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = str(R.string.delete_estimate), tint = pal.muted)
        }
    }
}

private fun abs(v: Double): Double = kotlin.math.abs(v)

@Composable
private fun UndoBar(onUndo: () -> Unit) {
    val pal = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().background(pal.cardDeep).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(str(R.string.deleted), color = pal.chalk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onUndo) {
            Text(str(R.string.undo), color = pal.gold, fontSize = 13.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun TopBar(lang: Lang, units: Units, onLangChange: (Lang) -> Unit, onUnitsChange: (Units) -> Unit) {
    val pal = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // small gold flag mark + wordmark
        Canvas(Modifier.size(20.dp)) {
            val w = size.width
            val h = size.height
            drawCircle(pal.gold.copy(alpha = 0.18f), radius = w * 0.5f, center = Offset(w * 0.5f, h * 0.5f))
            drawLine(pal.chalk, Offset(w * 0.36f, h * 0.82f), Offset(w * 0.36f, h * 0.16f), 2.dp.toPx(), StrokeCap.Round)
            val p = Path().apply {
                moveTo(w * 0.38f, h * 0.16f)
                lineTo(w * 0.82f, h * 0.32f)
                lineTo(w * 0.38f, h * 0.48f)
                close()
            }
            drawPath(p, pal.flagRed)
        }
        Spacer(Modifier.width(6.dp))
        Text(str(R.string.app_name), color = pal.chalk, fontSize = 16.sp, fontWeight = FontWeight.Black)
        Spacer(Modifier.weight(1f))
        // units pill: yds | m
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(pal.card)
                .border(1.dp, pal.border, RoundedCornerShape(50))
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillsPill(text = str(R.string.unit_yds), active = units == Units.YD) { onUnitsChange(Units.YD) }
            PillsPill(text = str(R.string.unit_m), active = units == Units.M) { onUnitsChange(Units.M) }
        }
        Spacer(Modifier.width(8.dp))
        // language pill: KO | EN
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(pal.card)
                .border(1.dp, pal.border, RoundedCornerShape(50))
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillsPill(text = str(R.string.lang_ko), active = lang == Lang.KO) { onLangChange(Lang.KO) }
            PillsPill(text = str(R.string.lang_en), active = lang == Lang.EN) { onLangChange(Lang.EN) }
        }
    }
}

@Composable
private fun PillsPill(text: String, active: Boolean, onClick: () -> Unit) {
    val pal = LocalPalette.current
    Text(
        text = text,
        color = if (active) pal.onGold else pal.muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) pal.gold else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp)
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Dialogs: bag editor, calibration wizard
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun BagDialog(
    bag: List<BagClub>,
    units: Units,
    onDismiss: () -> Unit,
    onSave: (List<BagClub>) -> Unit
) {
    val pal = LocalPalette.current
    val unit = Logic.unitLabel(units)
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            for (c in bag) put(c.code, Logic.bagDisplayValue(c.carryYd, units).toString())
        }
    }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        titleContentColor = pal.chalk,
        textContentColor = pal.chalk,
        title = { Text(str(R.string.bag_dialog_title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(str(R.string.bag_dialog_hint, unit), color = pal.muted, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    for (c in bag) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(c.code, color = pal.chalk, fontSize = 14.sp, fontWeight = FontWeight.Black,
                                modifier = Modifier.width(44.dp))
                            OutlinedTextField(
                                value = values[c.code] ?: "",
                                onValueChange = { values[c.code] = it; invalid = false },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = pal.chalk, unfocusedTextColor = pal.chalk,
                                    focusedBorderColor = pal.gold, unfocusedBorderColor = pal.border,
                                    cursorColor = pal.gold
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(unit, color = pal.muted, fontSize = 12.sp, modifier = Modifier.width(30.dp))
                        }
                    }
                }
                if (invalid) {
                    Spacer(Modifier.height(4.dp))
                    Text(str(R.string.bag_invalid, unit), color = pal.danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    for (c in Logic.DEFAULT_BAG) values[c.code] = Logic.bagDisplayValue(c.carryYd, units).toString()
                    invalid = false
                }) { Text(str(R.string.bag_reset), color = pal.muted, fontSize = 12.sp) }
                TextButton(onClick = {
                    val out = mutableListOf<BagClub>()
                    var ok = true
                    for (c in bag) {
                        val v = (values[c.code] ?: "").trim().toDoubleOrNull()
                        if (v == null || v < 0.0 || v > Logic.MAX_BAG_DISTANCE) {
                            ok = false
                            break
                        }
                        out.add(BagClub(c.code, Logic.bagValueFromInput(v, units)))
                    }
                    if (ok) onSave(out) else invalid = true
                }) { Text(str(R.string.save), color = pal.gold, fontWeight = FontWeight.Bold) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(str(R.string.cancel), color = pal.muted) }
        }
    )
}

@Composable
private fun CalibrationDialog(
    units: Units,
    lastLensKey: String,
    calibration: Map<String, Double>,
    onDismiss: () -> Unit,
    onStart: (knownM: Double, lensKey: String, useCamera: Boolean) -> Unit
) {
    val pal = LocalPalette.current
    val unit = Logic.unitLabel(units)
    val zoomLenses = LENS_CHOICES.filter { it.zoom != null }
    var lensKey by remember {
        mutableStateOf(if (zoomLenses.any { it.key == lastLensKey }) lastLensKey else "1x")
    }
    var text by remember { mutableStateOf(if (units == Units.M) "91" else "100") }
    var invalid by remember { mutableStateOf(false) }

    fun parsedKnownM(): Double? {
        val v = text.replace(',', '.').toDoubleOrNull() ?: return null
        if (v < 10.0 || v > 400.0) return null
        return if (units == Units.YD) Logic.ydToM(v) else v
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        titleContentColor = pal.chalk,
        textContentColor = pal.chalk,
        title = { Text(str(R.string.cal_dialog_title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(str(R.string.cal_dialog_body), color = pal.muted, fontSize = 12.sp, lineHeight = 17.sp)
                Spacer(Modifier.height(10.dp))
                Text(str(R.string.cal_distance_label, unit), color = pal.chalk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; invalid = false },
                    singleLine = true,
                    isError = invalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = pal.chalk, unfocusedTextColor = pal.chalk,
                        focusedBorderColor = pal.gold, unfocusedBorderColor = pal.border,
                        cursorColor = pal.gold, errorBorderColor = pal.danger
                    )
                )
                Spacer(Modifier.height(10.dp))
                Text(str(R.string.cal_lens_label), color = pal.chalk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (lens in zoomLenses) {
                        val sel = lensKey == lens.key
                        Text(
                            text = lens.label,
                            color = if (sel) pal.onGold else pal.chalk,
                            fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (sel) pal.gold else pal.cardDeep)
                                .border(1.dp, if (sel) pal.gold else pal.border, RoundedCornerShape(50))
                                .clickable { lensKey = lens.key }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                val existing = if (calibration.isEmpty()) "" else {
                    val parts = mutableListOf<String>()
                    for ((k, v) in calibration) {
                        parts.add(str(R.string.calibration_factor_fmt, lensLabel(k), Logic.fmtFactor(v)))
                    }
                    parts.joinToString("   ")
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (calibration.isEmpty()) str(R.string.calibration_none) else str(R.string.calibration_list, existing),
                    color = if (calibration.isEmpty()) pal.muted else pal.gold, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                )
                if (invalid) {
                    Spacer(Modifier.height(4.dp))
                    Text(str(R.string.cal_invalid, unit), color = pal.danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val km = parsedKnownM()
                    if (km == null) invalid = true else onStart(km, lensKey, true)
                }) { Text(str(R.string.take_photo), color = pal.gold, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                TextButton(onClick = {
                    val km = parsedKnownM()
                    if (km == null) invalid = true else onStart(km, lensKey, false)
                }) { Text(str(R.string.upload_photo), color = pal.gold, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(str(R.string.cancel), color = pal.muted) }
        }
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// AdMob banner (placeholder unit until the real PinRange banner exists)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun BannerAdView() {
    val host = LocalHostContext.current
    val pal = LocalPalette.current
    Box(
        modifier = Modifier.fillMaxWidth().background(pal.bg).navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.fillMaxWidth().height(50.dp),
            factory = {
                AdView(host).apply {
                    setAdSize(AdSize.BANNER)
                    adUnitId = ADMOB_BANNER_UNIT_ID
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    try {
                        loadAd(AdRequest.Builder().build())
                    } catch (_: Throwable) {
                    }
                }
            }
        )
    }
}

@Composable
fun PillButton(text: String, filled: Boolean, onClick: () -> Unit) {
    val pal = LocalPalette.current
    if (filled) {
        Button(
            onClick = onClick,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = pal.gold, contentColor = pal.onGold)
        ) { Text(text, fontWeight = FontWeight.Bold) }
    } else {
        OutlinedButton(
            onClick = onClick,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, Color(0x88F8F7F2)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = pal.chalk)
        ) { Text(text, fontWeight = FontWeight.Bold) }
    }
}
