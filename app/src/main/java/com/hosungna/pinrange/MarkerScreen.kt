package com.hosungna.pinrange

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_ZOOM = 10f
private const val LOUPE_MAG = 2.5f

private enum class MarkerKind { TOP, BASE }

/**
 * Precision marker placement over the captured flagstick photo:
 *  - pinch-to-zoom + pan, tap to place TOP then BASE, drag either pin
 *  - floating zoom loupe above the active pin (never under the thumb)
 *  - 1-pixel D-pad nudge with a TOP/BASE toggle in the center
 *  - lens chips (0.5×/1×/2×/3×/5× + custom focal) and FOV readout
 *  - live result: honest range, straight, plays-like, club suggestion
 *  - slope slider (starts at the capture pitch; can be turned off) and flag height
 *  - Save to Log, or Save Calibration when [calib] is set
 */
@Composable
fun MarkerScreen(
    shot: Shot,
    settings: AppSettings,
    calib: CalibRequest?,
    onClose: () -> Unit,
    onSaveLog: (MarkerOutcome) -> Unit,
    onSaveCalibration: (lensKey: String, factor: Double, knownM: Double) -> Unit
) {
    val pal = LocalPalette.current
    val units = settings.units
    val bmp = remember(shot.photoPath) { shot.bitmap }
    val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
    val imgW = bmp.width.toFloat()
    val imgH = bmp.height.toFloat()
    val imgHeightPx = bmp.height

    var lensKey by remember { mutableStateOf(calib?.lensKey ?: shot.autoLensKey) }
    var customFocal35 by remember { mutableStateOf<Double?>(null) }
    var showCustomDialog by remember { mutableStateOf(false) }

    var top by remember { mutableStateOf<Offset?>(null) }
    var base by remember { mutableStateOf<Offset?>(null) }
    var active by remember { mutableStateOf(MarkerKind.TOP) }

    var zoom by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    var isDragging by remember { mutableStateOf(false) }
    var loupeOn by remember { mutableStateOf(false) }
    var loupeTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(loupeTick) {
        if (loupeOn) {
            delay(1600)
            loupeOn = false
        }
    }

    var slopeEnabled by remember { mutableStateOf(true) }
    var slopeDeg by remember { mutableStateOf(snapHalf(shot.capturedPitchDeg)) }
    var flagHeightM by remember { mutableStateOf(settings.flagHeightM) }
    var showFlagDialog by remember { mutableStateOf(false) }

    // ── Derived measurement ─────────────────────────────────────────────────
    val vfovDeg: Double = when (lensKey) {
        "custom" -> if (customFocal35 != null) Logic.verticalVfovFromFocal35(customFocal35!!, bmp.width, bmp.height)
        else shot.baseVfovDeg
        else -> {
            val z = LENS_CHOICES.firstOrNull { it.key == lensKey }?.zoom ?: 1.0
            Logic.vfovForZoom(shot.baseVfovDeg, z)
        }
    }
    val calFactor = settings.calibration[lensKey] ?: 1.0
    val calibrated = settings.calibration.containsKey(lensKey)
    val markerPx: Double? = if (top != null && base != null) (top!! - base!!).getDistance().toDouble() else null
    val distM: Double? = markerPx?.let { Logic.straightDistanceM(it, imgHeightPx, vfovDeg, flagHeightM, calFactor) }
    val range: Pair<Double, Double>? = markerPx?.let {
        Logic.uncertaintyRangeM(it, imgHeightPx, vfovDeg, flagHeightM, calFactor, calibrated)
    }
    val slopeEff = if (slopeEnabled) slopeDeg else 0.0
    val playsM: Double? = distM?.let { Logic.playsLikeM(it, slopeEff) }
    val clubs: List<String> = (if (slopeEnabled) playsM else distM)?.let { Logic.suggestClubs(it, settings.bag) } ?: emptyList()
    val showPlays = slopeEnabled && abs(slopeDeg) >= 0.05

    // ── Coordinate helpers (read live state so the pointer coroutine stays fresh) ──
    fun fitScaleNow(): Float {
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        if (w <= 0f || h <= 0f) return 1f
        return min(w / imgW, h / imgH)
    }

    fun imgToScr(p: Offset): Offset {
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        val s = fitScaleNow() * zoom
        return Offset(w / 2f + pan.x + (p.x - imgW / 2f) * s, h / 2f + pan.y + (p.y - imgH / 2f) * s)
    }

    fun scrToImg(p: Offset): Offset {
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        val s = fitScaleNow() * zoom
        if (s <= 0f) return Offset(imgW / 2f, imgH / 2f)
        return Offset(imgW / 2f + (p.x - w / 2f - pan.x) / s, imgH / 2f + (p.y - h / 2f - pan.y) / s)
    }

    fun clampPan(p: Offset): Offset {
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        if (w <= 0f || h <= 0f) return p
        val s = fitScaleNow() * zoom
        val maxX = max(0f, (imgW * s - w) / 2f)
        val maxY = max(0f, (imgH * s - h) / 2f)
        return Offset(p.x.coerceIn(-maxX, maxX), p.y.coerceIn(-maxY, maxY))
    }

    fun clampToImage(p: Offset): Offset =
        Offset(p.x.coerceIn(0f, imgW - 1f), p.y.coerceIn(0f, imgH - 1f))

    fun nudge(dx: Float, dy: Float) {
        val cur = if (active == MarkerKind.TOP) top else base
        if (cur == null) return
        val moved = clampToImage(Offset(cur.x + dx, cur.y + dy))
        if (active == MarkerKind.TOP) top = moved else base = moved
        loupeOn = true
        loupeTick++
    }

    fun selectLens(key: String) {
        if (key == "custom") {
            if (customFocal35 == null) showCustomDialog = true else lensKey = "custom"
        } else {
            lensKey = key
        }
    }

    val hintText = when {
        top == null -> str(R.string.marker_hint_top)
        base == null -> str(R.string.marker_hint_base)
        else -> str(R.string.marker_hint_adjust)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // ── Top bar ─────────────────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = str(R.string.cancel), tint = pal.chalk)
            }
            Text(
                str(R.string.marker_title),
                color = pal.chalk, fontSize = 17.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            Text(
                str(R.string.lens_fov, Logic.fmtFov(vfovDeg)),
                color = pal.gold, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 8.dp)
            )
        }

        if (calib != null) {
            Text(
                text = str(R.string.cal_banner, lensLabel(lensKey), Logic.formatDist(calib.knownM, units)),
                color = pal.onGold, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(pal.gold)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            )
        }

        // ── Lens chips ──────────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (lens in LENS_CHOICES) {
                val label = if (lens.key == "custom") {
                    if (lensKey == "custom" && customFocal35 != null) String.format(java.util.Locale.US, "%.0fmm", customFocal35) else str(R.string.lens_custom)
                } else lens.label
                val sel = lensKey == lens.key
                Text(
                    text = label,
                    color = if (sel) pal.onGold else pal.chalk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) pal.gold else pal.card)
                        .border(1.dp, if (sel) pal.gold else pal.border, RoundedCornerShape(50))
                        .clickable { selectLens(lens.key) }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // ── Image viewer ───────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(pal.cardDeep)
                .onSizeChanged { canvasSize = it }
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(imgW, imgH) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val hitR = 40.dp.toPx()

                            // 1. Did the finger land on an existing pin? → drag it.
                            var hit: MarkerKind? = null
                            if (top != null && base != null) {
                                val dTop = (down.position - imgToScr(top!!)).getDistance()
                                val dBase = (down.position - imgToScr(base!!)).getDistance()
                                hit = when {
                                    dTop <= hitR && dTop <= dBase -> MarkerKind.TOP
                                    dBase <= hitR -> MarkerKind.BASE
                                    else -> null
                                }
                            }
                            if (hit != null) {
                                active = hit
                                isDragging = true
                                down.consume()
                                try {
                                    drag(down.id) { change ->
                                        val ip = clampToImage(scrToImg(change.position))
                                        if (active == MarkerKind.TOP) top = ip else base = ip
                                        change.consume()
                                    }
                                } finally {
                                    isDragging = false
                                    loupeOn = true
                                    loupeTick++
                                }
                            } else {
                                // 2. Otherwise: pinch / pan, and a tap (no movement) places the next pin.
                                var moved = false
                                var prevDist = 0f
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    if (pressed.size >= 2) {
                                        moved = true
                                        val a = pressed[0].position
                                        val b = pressed[1].position
                                        val centroid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
                                        val dist = (b - a).getDistance()
                                        if (prevDist > 0f && dist > 0f) {
                                            val factor = dist / prevDist
                                            val newZoom = (zoom * factor).coerceIn(1f, MAX_ZOOM)
                                            val w = canvasSize.width.toFloat()
                                            val h = canvasSize.height.toFloat()
                                            val fs = fitScaleNow()
                                            if (newZoom <= 1.001f) {
                                                zoom = 1f
                                                pan = Offset.Zero
                                            } else {
                                                val oldS = fs * zoom
                                                val imgPt = Offset(
                                                    imgW / 2f + (centroid.x - w / 2f - pan.x) / oldS,
                                                    imgH / 2f + (centroid.y - h / 2f - pan.y) / oldS
                                                )
                                                val newS = fs * newZoom
                                                val newPan = Offset(
                                                    centroid.x - w / 2f - (imgPt.x - imgW / 2f) * newS,
                                                    centroid.y - h / 2f - (imgPt.y - imgH / 2f) * newS
                                                )
                                                zoom = newZoom
                                                pan = clampPan(newPan)
                                            }
                                        }
                                        prevDist = dist
                                        event.changes.forEach { it.consume() }
                                    } else {
                                        prevDist = 0f
                                        val c = pressed[0]
                                        val delta = c.position - c.previousPosition
                                        if (delta.getDistance() > 0.5f) {
                                            moved = true
                                            if (zoom > 1.001f) pan = clampPan(pan + delta)
                                            c.consume()
                                        }
                                    }
                                }
                                if (!moved) {
                                    val ip = clampToImage(scrToImg(down.position))
                                    if (top == null) {
                                        top = ip
                                        active = MarkerKind.TOP
                                    } else if (base == null) {
                                        base = ip
                                        active = MarkerKind.BASE
                                        loupeOn = true
                                        loupeTick++
                                    }
                                }
                            }
                        }
                    }
            ) {
                // 1. Photo
                val fs = min(size.width / imgW, size.height / imgH)
                val s = fs * zoom
                val left = size.width / 2f + pan.x - imgW * s / 2f
                val topY = size.height / 2f + pan.y - imgH * s / 2f
                drawImage(
                    image = imageBitmap,
                    dstOffset = IntOffset(left.roundToInt(), topY.roundToInt()),
                    dstSize = IntSize((imgW * s).roundToInt().coerceAtLeast(1), (imgH * s).roundToInt().coerceAtLeast(1)),
                    filterQuality = FilterQuality.Medium
                )

                fun scrOf(p: Offset): Offset = Offset(
                    size.width / 2f + pan.x + (p.x - imgW / 2f) * s,
                    size.height / 2f + pan.y + (p.y - imgH / 2f) * s
                )

                // 2. Connecting line between the pins
                val t = top
                val b = base
                if (t != null && b != null) {
                    val p1 = scrOf(t)
                    val p2 = scrOf(b)
                    drawLine(
                        color = pal.gold.copy(alpha = 0.85f),
                        start = p1, end = p2,
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()), 0f)
                    )
                }

                // 3. Pins
                val r = 11.dp.toPx()
                fun drawPin(p: Offset, kind: MarkerKind, isActive: Boolean) {
                    val ring = if (kind == MarkerKind.TOP) pal.gold else pal.flagRed
                    if (isActive) {
                        drawCircle(pal.goldHi.copy(alpha = 0.9f), radius = r + 6.dp.toPx(), center = p, style = Stroke(1.5.dp.toPx()))
                        // four corner ticks around the active pin
                        val a = r + 9.dp.toPx()
                        val l = 5.dp.toPx()
                        val sw = 2.dp.toPx()
                        val col = pal.goldHi
                        drawLine(col, Offset(p.x - a, p.y - a), Offset(p.x - a + l, p.y - a), sw, StrokeCap.Round)
                        drawLine(col, Offset(p.x - a, p.y - a), Offset(p.x - a, p.y - a + l), sw, StrokeCap.Round)
                        drawLine(col, Offset(p.x + a, p.y - a), Offset(p.x + a - l, p.y - a), sw, StrokeCap.Round)
                        drawLine(col, Offset(p.x + a, p.y - a), Offset(p.x + a, p.y - a + l), sw, StrokeCap.Round)
                        drawLine(col, Offset(p.x - a, p.y + a), Offset(p.x - a + l, p.y + a), sw, StrokeCap.Round)
                        drawLine(col, Offset(p.x - a, p.y + a), Offset(p.x - a, p.y + a - l), sw, StrokeCap.Round)
                        drawLine(col, Offset(p.x + a, p.y + a), Offset(p.x + a - l, p.y + a), sw, StrokeCap.Round)
                        drawLine(col, Offset(p.x + a, p.y + a), Offset(p.x + a, p.y + a - l), sw, StrokeCap.Round)
                    }
                    // dark halo for contrast on any background
                    drawCircle(Color(0xB3000000), radius = r + 2.dp.toPx(), center = p, style = Stroke(5.dp.toPx()))
                    drawCircle(ring, radius = r, center = p, style = Stroke(3.dp.toPx()))
                    // inner glyph: TOP = bar through centre, BASE = bar near the bottom
                    val barY = if (kind == MarkerKind.TOP) p.y else p.y + r * 0.45f
                    drawLine(pal.chalk, Offset(p.x - r * 0.5f, barY), Offset(p.x + r * 0.5f, barY), 2.5.dp.toPx(), StrokeCap.Round)
                    if (kind == MarkerKind.TOP) {
                        drawLine(pal.chalk, Offset(p.x, p.y - r * 0.45f), Offset(p.x, p.y - r * 0.05f), 2.5.dp.toPx(), StrokeCap.Round)
                    }
                }
                if (t != null) drawPin(scrOf(t), MarkerKind.TOP, active == MarkerKind.TOP)
                if (b != null) drawPin(scrOf(b), MarkerKind.BASE, active == MarkerKind.BASE)

                // 4. Floating zoom loupe above the active pin
                val anchorImg: Offset? = when (active) {
                    MarkerKind.TOP -> top
                    MarkerKind.BASE -> base
                }
                if ((isDragging || loupeOn) && anchorImg != null) {
                    val aScr = scrOf(anchorImg)
                    val lr = 62.dp.toPx()
                    val gap = 94.dp.toPx()
                    val lx = aScr.x.coerceIn(lr + 6.dp.toPx(), max(lr + 6.dp.toPx(), size.width - lr - 6.dp.toPx()))
                    var ly = aScr.y - gap - lr
                    if (ly < lr + 6.dp.toPx()) ly = aScr.y + gap + lr
                    ly = ly.coerceIn(lr + 6.dp.toPx(), max(lr + 6.dp.toPx(), size.height - lr - 6.dp.toPx()))

                    val srcHalf = (lr / (s * LOUPE_MAG)).coerceAtMost(min(imgW, imgH) / 2f - 1f).coerceAtLeast(1f)
                    val sx0 = (anchorImg.x - srcHalf).coerceIn(0f, imgW - 2f * srcHalf)
                    val sy0 = (anchorImg.y - srcHalf).coerceIn(0f, imgH - 2f * srcHalf)
                    val clip = Path().apply { addOval(Rect(Offset(lx, ly), lr)) }
                    clipPath(clip) {
                        drawRect(Color(0xFF06170F), Offset(lx - lr, ly - lr), androidx.compose.ui.geometry.Size(lr * 2f, lr * 2f))
                        drawImage(
                            image = imageBitmap,
                            srcOffset = IntOffset(sx0.roundToInt(), sy0.roundToInt()),
                            srcSize = IntSize((2f * srcHalf).roundToInt().coerceAtLeast(1), (2f * srcHalf).roundToInt().coerceAtLeast(1)),
                            dstOffset = IntOffset((lx - lr).roundToInt(), (ly - lr).roundToInt()),
                            dstSize = IntSize((lr * 2f).roundToInt(), (lr * 2f).roundToInt()),
                            filterQuality = FilterQuality.High
                        )
                        // crosshair through the exact pin pixel
                        val px = lx - lr + ((anchorImg.x - sx0) / (2f * srcHalf)) * 2f * lr
                        val py = ly - lr + ((anchorImg.y - sy0) / (2f * srcHalf)) * 2f * lr
                        val cc = pal.goldHi.copy(alpha = 0.85f)
                        drawLine(cc, Offset(lx - lr, py), Offset(px - 8.dp.toPx(), py), 1.dp.toPx())
                        drawLine(cc, Offset(px + 8.dp.toPx(), py), Offset(lx + lr, py), 1.dp.toPx())
                        drawLine(cc, Offset(px, ly - lr), Offset(px, py - 8.dp.toPx()), 1.dp.toPx())
                        drawLine(cc, Offset(px, py + 8.dp.toPx()), Offset(px, ly + lr), 1.dp.toPx())
                        drawCircle(pal.gold, radius = 5.dp.toPx(), center = Offset(px, py), style = Stroke(1.8.dp.toPx()))
                    }
                    drawCircle(Color(0xCC000000), radius = lr + 2.dp.toPx(), center = Offset(lx, ly), style = Stroke(5.dp.toPx()))
                    drawCircle(pal.goldHi, radius = lr, center = Offset(lx, ly), style = Stroke(2.2.dp.toPx()))
                }
            }

            // Hint pill (top-start) + Fit chip (top-end when zoomed)
            Text(
                text = hintText,
                color = pal.chalk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Start,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xB3000000))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
            if (zoom > 1.02f) {
                Text(
                    text = str(R.string.zoom_fit),
                    color = pal.onGold, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(pal.gold)
                        .clickable { zoom = 1f; pan = Offset.Zero }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }

        // ── D-pad + hint ───────────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                DPadButton("↑") { nudge(0f, -1f) }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    DPadButton("←") { nudge(-1f, 0f) }
                    // Center = TOP/BASE toggle
                    Box(
                        modifier = Modifier
                            .size(width = 46.dp, height = 32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.gold)
                            .clickable { active = if (active == MarkerKind.TOP) MarkerKind.BASE else MarkerKind.TOP; loupeOn = true; loupeTick++ },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (active == MarkerKind.TOP) str(R.string.pin_top) else str(R.string.pin_base),
                            color = pal.onGold, fontSize = 11.sp, fontWeight = FontWeight.Black
                        )
                    }
                    DPadButton("→") { nudge(1f, 0f) }
                }
                DPadButton("↓") { nudge(0f, 1f) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(str(R.string.nudge_label), color = pal.gold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (markerPx != null) str(R.string.marker_px_fmt, Logic.roundInt(markerPx).toString())
                    else str(R.string.marker_no_distance),
                    color = pal.muted, fontSize = 12.sp
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = str(R.string.zoom_fmt, Logic.fmtFov(zoom.toDouble())),
                    color = pal.muted, fontSize = 11.sp
                )
            }
        }

        // ── Result card ─────────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(pal.card)
                .border(1.dp, pal.border, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            if (distM == null || range == null || playsM == null) {
                Text(
                    str(R.string.marker_no_distance),
                    color = pal.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 10.dp)
                )
            } else {
                // Huge chalk-white yardage range + unit
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = Logic.formatRangeVal(range.first, range.second, units),
                        color = pal.chalk, fontSize = 42.sp, fontWeight = FontWeight.Black, lineHeight = 46.sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = Logic.unitLabel(units),
                        color = pal.gold, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 7.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = str(R.string.result_estimate_tag),
                        color = pal.muted, fontSize = 10.sp,
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = str(R.string.result_straight, Logic.formatDist(distM, units)),
                        color = pal.chalk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                    )
                    if (showPlays) {
                        Text("  ·  ", color = pal.muted, fontSize = 13.sp)
                        Text(
                            text = str(R.string.result_plays_like, Logic.formatDist(playsM, units)),
                            color = pal.gold, fontSize = 13.sp, fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (clubs.isEmpty()) str(R.string.result_club_none)
                    else str(R.string.result_club, clubs.joinToString(" / ")),
                    color = if (clubs.isEmpty()) pal.muted else pal.gold,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(3.dp))
                val calText = if (calibrated) str(R.string.result_calibrated, Logic.fmtFactor(calFactor))
                else str(R.string.result_uncalibrated)
                Text(
                    text = str(
                        R.string.result_lens_line,
                        if (lensKey == "custom") str(R.string.lens_custom) else lensLabel(lensKey),
                        Logic.fmtFov(vfovDeg)
                    ) + " · " + calText,
                    color = pal.muted, fontSize = 11.sp
                )
            }
        }

        // ── Slope (Plays Like) ─────────────────────────────────────────────
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = slopeEnabled,
                    onCheckedChange = { slopeEnabled = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.onGold, checkedTrackColor = pal.gold,
                        uncheckedThumbColor = pal.muted, uncheckedTrackColor = pal.cardDeep,
                        uncheckedBorderColor = pal.border
                    )
                )
                Spacer(Modifier.width(6.dp))
                Text(str(R.string.slope_label), color = pal.chalk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    text = when {
                        !slopeEnabled -> str(R.string.slope_off)
                        abs(slopeDeg) < 0.25 -> str(R.string.slope_level)
                        slopeDeg > 0 -> str(R.string.slope_uphill, Logic.fmtSlope(slopeDeg))
                        else -> str(R.string.slope_downhill, Logic.fmtSlope(slopeDeg))
                    },
                    color = if (slopeEnabled) pal.gold else pal.muted,
                    fontSize = 13.sp, fontWeight = FontWeight.Bold
                )
            }
            if (slopeEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("−15°", color = pal.muted, fontSize = 10.sp)
                    Slider(
                        value = slopeDeg.toFloat(),
                        onValueChange = { slopeDeg = snapHalf(it.toDouble()) },
                        valueRange = -Logic.SLIDER_SLOPE_DEG.toFloat()..Logic.SLIDER_SLOPE_DEG.toFloat(),
                        steps = 59,
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = pal.gold, activeTrackColor = pal.gold,
                            inactiveTrackColor = pal.border, activeTickColor = pal.onGold, inactiveTickColor = pal.border
                        )
                    )
                    Text("+15°", color = pal.muted, fontSize = 10.sp)
                }
                Text(
                    text = if (shot.fromCamera) str(R.string.slope_recorded) else str(R.string.slope_upload_hint),
                    color = pal.muted, fontSize = 10.sp
                )
            }
        }

        // ── Flag height + Save ─────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 2.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { showFlagDialog = true },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = pal.chalk),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    str(R.string.flag_height) + " " + Logic.flagHeightText(flagHeightM, units),
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                )
            }
            Spacer(Modifier.weight(1f))
            val canSave = distM != null && range != null && playsM != null
            Button(
                onClick = {
                    val px = markerPx ?: return@Button
                    if (calib != null) {
                        val raw = Logic.rawDistanceM(px, imgHeightPx, vfovDeg, flagHeightM)
                        val factor = Logic.calibrationFactor(raw, calib.knownM) ?: return@Button
                        onSaveCalibration(lensKey, factor, calib.knownM)
                    } else {
                        val d = distM ?: return@Button
                        val rg = range ?: return@Button
                        val pl = playsM ?: return@Button
                        onSaveLog(
                            MarkerOutcome(
                                straightM = d, lowM = rg.first, highM = rg.second, playsLikeM = pl,
                                slopeDeg = slopeEff, slopeEnabled = slopeEnabled,
                                lensKey = lensKey, vfovDeg = vfovDeg,
                                club = clubs.joinToString(" / "),
                                flagHeightM = flagHeightM, markerPx = px, imageHeightPx = imgHeightPx
                            )
                        )
                    }
                },
                enabled = canSave,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = pal.gold, contentColor = pal.onGold,
                    disabledContainerColor = pal.card, disabledContentColor = pal.muted
                ),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 22.dp, vertical = 10.dp)
            ) {
                Text(
                    if (calib != null) str(R.string.cal_save_button) else str(R.string.save_to_log),
                    fontSize = 14.sp, fontWeight = FontWeight.Black
                )
            }
        }
    }

    if (showFlagDialog) {
        FlagHeightDialog(
            flagM = flagHeightM,
            units = units,
            onDismiss = { showFlagDialog = false },
            onApply = { flagHeightM = it; showFlagDialog = false }
        )
    }

    if (showCustomDialog) {
        CustomFocalDialog(
            initial = customFocal35,
            onDismiss = { showCustomDialog = false },
            onApply = { f ->
                customFocal35 = f
                lensKey = "custom"
                showCustomDialog = false
            }
        )
    }
}

private fun snapHalf(v: Double): Double = (v * 2.0).roundToInt() / 2.0

@Composable
private fun DPadButton(symbol: String, onClick: () -> Unit) {
    val pal = LocalPalette.current
    Box(
        modifier = Modifier
            .size(width = 34.dp, height = 32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(pal.card)
            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, color = pal.chalk, fontSize = 16.sp, fontWeight = FontWeight.Black)
    }
}

/** Flagstick height dialog — value is typed in the current unit (ft for imperial, m for metric). */
@Composable
fun FlagHeightDialog(
    flagM: Double,
    units: Units,
    onDismiss: () -> Unit,
    onApply: (Double) -> Unit
) {
    val pal = LocalPalette.current
    var text by remember { mutableStateOf(trimNum(Logic.flagHeightInputValue(flagM, units))) }
    var invalid by remember { mutableStateOf(false) }
    val unit = Logic.flagUnitLabel(units)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        titleContentColor = pal.chalk,
        textContentColor = pal.chalk,
        title = { Text(str(R.string.flag_height_dialog_title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(str(R.string.flag_height_hint, unit), color = pal.muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; invalid = false },
                    singleLine = true,
                    isError = invalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = fieldColors()
                )
                if (invalid) {
                    Spacer(Modifier.height(4.dp))
                    Text(str(R.string.flag_height_invalid), color = pal.danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = text.replace(',', '.').toDoubleOrNull()
                val ok = v != null && (if (units == Units.YD) v in 5.0..12.0 else v in 1.5..3.7)
                if (v != null && ok) onApply(Logic.flagHeightFromInput(v, units)) else invalid = true
            }) { Text(str(R.string.apply), color = pal.gold, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(str(R.string.cancel), color = pal.muted) }
        }
    )
}

/** Custom 35mm-equivalent focal length dialog (8–300 mm) → FOV via Logic.verticalVfovFromFocal35. */
@Composable
fun CustomFocalDialog(
    initial: Double?,
    onDismiss: () -> Unit,
    onApply: (Double) -> Unit
) {
    val pal = LocalPalette.current
    var text by remember { mutableStateOf(initial?.let { trimNum(it) } ?: "26") }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        titleContentColor = pal.chalk,
        textContentColor = pal.chalk,
        title = { Text(str(R.string.custom_focal_title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(str(R.string.custom_focal_label), color = pal.muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; invalid = false },
                    singleLine = true,
                    isError = invalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = fieldColors()
                )
                if (invalid) {
                    Spacer(Modifier.height(4.dp))
                    Text(str(R.string.custom_focal_invalid), color = pal.danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = text.replace(',', '.').toDoubleOrNull()
                if (v != null && v >= Logic.MIN_CUSTOM_FOCAL35 && v <= Logic.MAX_CUSTOM_FOCAL35) onApply(v) else invalid = true
            }) { Text(str(R.string.apply), color = pal.gold, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(str(R.string.cancel), color = pal.muted) }
        }
    )
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = PinPalette.chalk, unfocusedTextColor = PinPalette.chalk,
    focusedBorderColor = PinPalette.gold, unfocusedBorderColor = PinPalette.border,
    cursorColor = PinPalette.gold, errorBorderColor = PinPalette.danger
)

private fun trimNum(v: Double): String {
    if (abs(v - v.roundToInt()) < 0.005) return v.roundToInt().toString()
    var s = String.format(java.util.Locale.US, "%.2f", v)
    while (s.contains('.') && s.endsWith("0")) s = s.dropLast(1)
    if (s.endsWith(".")) s = s.dropLast(1)
    return s
}
