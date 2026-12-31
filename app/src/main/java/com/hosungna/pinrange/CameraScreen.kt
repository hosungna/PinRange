package com.hosungna.pinrange

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.max

private val Gold = Color(0xFFD8B86A)
private val Chalk = Color(0xFFF8F7F2)
private val DeepEmerald = Color(0xFF0D3326)

/**
 * Full-screen flagstick camera:
 *  - CameraX preview with a gold HUD reticle
 *  - live accelerometer pitch ("Slope ▲ 4.2°") recorded for Plays Like
 *  - shutter → ImageCapture → (bitmap, baseVfovDeg, pitchDeg) via [onCapture]
 *
 * Auto FOV comes from Camera2 SENSOR_INFO_PHYSICAL_SIZE + LENS_INFO_AVAILABLE_FOCAL_LENGTHS
 * (falls back to the 70° default when the device does not report them).
 */
@Composable
fun CameraScreen(
    onClose: () -> Unit,
    onCapture: (Bitmap, Double, Double) -> Unit
) {
    val host = LocalHostContext.current
    BackHandler(onBack = onClose)

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(host, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    // Re-check when coming back from the system Settings screen.
    val lifecycleOwner = host as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = ContextCompat.checkSelfPermission(host, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            CameraPreview(onClose = onClose, onCapture = onCapture)
        } else {
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(str(R.string.cam_denied_title), color = Chalk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                Text(
                    str(R.string.cam_denied_body),
                    color = Color(0xFFB7CCC1), fontSize = 14.sp, textAlign = TextAlign.Center, lineHeight = 21.sp
                )
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton(text = str(R.string.cam_open_settings), filled = true) {
                        try {
                            val i = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + host.packageName)
                            )
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            host.startActivity(i)
                        } catch (_: Exception) {
                        }
                    }
                    PillButton(text = str(R.string.cam_back), filled = false, onClick = onClose)
                }
            }
        }
    }
}

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
private fun CameraPreview(
    onClose: () -> Unit,
    onCapture: (Bitmap, Double, Double) -> Unit
) {
    val host = LocalHostContext.current
    val lifecycleOwner = host as LifecycleOwner
    val previewView = remember {
        PreviewView(host).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var captured by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var bindingError by remember { mutableStateOf(false) }
    var pitchDeg by remember { mutableStateOf(0.0) }
    var longVfovDeg by remember { mutableStateOf(Logic.DEFAULT_LONG_VFOV_DEG) }

    // Live tilt from the accelerometer: pitch = atan2(-az, ay); + = camera aimed uphill.
    DisposableEffect(Unit) {
        val sm = host.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        var sx = 0.0
        var sy = 0.0
        var sz = 0.0
        var primed = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val ax = event.values[0].toDouble()
                val ay = event.values[1].toDouble()
                val az = event.values[2].toDouble()
                if (!primed) {
                    sx = ax; sy = ay; sz = az; primed = true
                } else {
                    // Light low-pass filter keeps the HUD readout steady.
                    sx = sx * 0.8 + ax * 0.2
                    sy = sy * 0.8 + ay * 0.2
                    sz = sz * 0.8 + az * 0.2
                }
                pitchDeg = Logic.pitchFromAccel(sx, sy, sz)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (accel != null) sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
        onDispose { if (accel != null) sm.unregisterListener(listener) }
    }

    DisposableEffect(Unit) {
        val mainExecutor = ContextCompat.getMainExecutor(host)
        val future = ProcessCameraProvider.getInstance(host)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                imageCapture = capture
                val camera = provider.bindToLifecycle(
                    lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture
                )
                // Auto FOV: Camera2 physical sensor size + focal length (main back camera).
                try {
                    val cam2 = Camera2CameraInfo.from(camera.cameraInfo)
                    val sensor = cam2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    val focals = cam2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                    if (sensor != null && focals != null && focals.isNotEmpty() && focals[0] > 0f) {
                        val sensorLongMm = max(sensor.width, sensor.height).toDouble()
                        longVfovDeg = Logic.vfovFromFocal(sensorLongMm, focals[0].toDouble())
                    }
                } catch (_: Exception) {
                }
            } catch (_: Exception) {
                bindingError = true
            }
        }, mainExecutor)
        onDispose {
            try {
                future.get().unbindAll()
            } catch (_: Exception) {
            }
        }
    }

    fun takePhoto() {
        val capture = imageCapture ?: return
        if (busy || captured) return
        busy = true
        val pitchAtShutter = pitchDeg
        val longVfovAtShutter = longVfovDeg
        try {
            capture.takePicture(
                ContextCompat.getMainExecutor(host),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val degrees = image.imageInfo.rotationDegrees
                        val bmp = try {
                            image.toBitmap()
                        } catch (_: Exception) {
                            null
                        }
                        image.close()
                        busy = false
                        if (bmp != null) {
                            captured = true
                            val rotated = PhotoStore.rotate(bmp, degrees)
                            val baseVfov = Logic.verticalVfovForImage(longVfovAtShutter, rotated.width, rotated.height)
                            onCapture(rotated, baseVfov, pitchAtShutter)
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        busy = false
                    }
                }
            )
        } catch (_: Exception) {
            busy = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // Gold HUD reticle (corner brackets + center crosshair)
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val boxW = w * 0.62f
            val boxH = h * 0.52f
            val left = (w - boxW) / 2f
            val top = (h - boxH) / 2f
            val right = left + boxW
            val bottom = top + boxH
            val arm = w * 0.08f
            val sw = 2.5.dp.toPx()
            val c = Gold.copy(alpha = 0.92f)
            // Top-left
            drawLine(c, Offset(left, top + arm), Offset(left, top), sw, StrokeCap.Round)
            drawLine(c, Offset(left, top), Offset(left + arm, top), sw, StrokeCap.Round)
            // Top-right
            drawLine(c, Offset(right, top + arm), Offset(right, top), sw, StrokeCap.Round)
            drawLine(c, Offset(right, top), Offset(right - arm, top), sw, StrokeCap.Round)
            // Bottom-left
            drawLine(c, Offset(left, bottom - arm), Offset(left, bottom), sw, StrokeCap.Round)
            drawLine(c, Offset(left, bottom), Offset(left + arm, bottom), sw, StrokeCap.Round)
            // Bottom-right
            drawLine(c, Offset(right, bottom - arm), Offset(right, bottom), sw, StrokeCap.Round)
            drawLine(c, Offset(right, bottom), Offset(right - arm, bottom), sw, StrokeCap.Round)
            // Center tick
            val cx = w / 2f
            val cy = h / 2f
            drawLine(c.copy(alpha = 0.6f), Offset(cx - 12.dp.toPx(), cy), Offset(cx + 12.dp.toPx(), cy), 1.5.dp.toPx())
            drawLine(c.copy(alpha = 0.6f), Offset(cx, cy - 12.dp.toPx()), Offset(cx, cy + 12.dp.toPx()), 1.5.dp.toPx())
        }

        // Top bar: close + title + live slope pill
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape)
                    .background(Color(0x99000000)).clickable { onClose() },
                contentAlignment = Alignment.Center
            ) {
                Text("✕", color = Chalk, fontSize = 17.sp)
            }
            Spacer(Modifier.width(12.dp))
            Text(str(R.string.cam_title), color = Chalk, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            val arrow = when {
                pitchDeg > 0.25 -> "▲"
                pitchDeg < -0.25 -> "▼"
                else -> "•"
            }
            Text(
                text = str(R.string.cam_slope_live, arrow + " " + Logic.fmtSlope(pitchDeg) + "°"),
                color = Gold,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xB30D3326))
                    .border(1.dp, Gold.copy(alpha = 0.6f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }

        // Bottom controls
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .navigationBarsPadding().padding(bottom = 26.dp, start = 24.dp, end = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (busy) str(R.string.cam_capturing) else str(R.string.cam_hint),
                color = Chalk, fontSize = 13.sp, textAlign = TextAlign.Center, lineHeight = 19.sp
            )
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier.size(78.dp).clip(CircleShape)
                    .border(4.dp, Chalk, CircleShape)
                    .clickable(enabled = !busy) { takePhoto() },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(58.dp).clip(CircleShape)
                        .background(if (busy) Color(0x80D8B86A) else Gold)
                )
            }
        }

        if (busy) {
            CircularProgressIndicator(color = Gold, modifier = Modifier.align(Alignment.Center).size(42.dp))
        }
        if (bindingError) {
            Text(
                str(R.string.cam_denied_body), color = Chalk,
                modifier = Modifier.align(Alignment.Center).padding(24.dp), textAlign = TextAlign.Center
            )
        }
    }
}
