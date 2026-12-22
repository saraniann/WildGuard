package com.wildguard.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wildguard.app.ai.Detection
import com.wildguard.app.ai.WildGuardDetector
import com.wildguard.app.service.WildGuardCameraService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import kotlin.math.roundToInt

@Composable
internal fun DrivePanel() {
    val context = LocalContext.current
    var permissionMessage by remember {
        mutableStateOf("")
    }

    // Ask separately for optional location logging each time Driving Mode starts.
    var showLocationChoice by remember { mutableStateOf(false) }

    val beginDriving: (Boolean) -> Unit = { includeLocation ->
        try {
            startDrivingService(context, includeLocation)
            permissionMessage = ""
        } catch (e: Exception) {
            permissionMessage = "Unable to start Driving Mode."
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        // Location is optional; camera monitoring continues if the driver declines.
        beginDriving(granted)
    }

    if (showLocationChoice) {
        AlertDialog(
            onDismissRequest = { showLocationChoice = false },
            title = { Text("Log encounter locations?") },
            text = {
                Text("Optionally save the phone's location when an animal is detected. History stays on this device. No route is saved. You can use Driving Mode without location.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showLocationChoice = false
                    val granted =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                            PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                            PackageManager.PERMISSION_GRANTED
                    if (granted) beginDriving(true)
                    else locationPermissionLauncher.launch(arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ))
                }) { Text("Start with location") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showLocationChoice = false
                    beginDriving(false)
                }) { Text("Start without location") }
            }
        )
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->

            val cameraGranted =
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED

            if (cameraGranted) {

                showLocationChoice = true

            } else {

                permissionMessage =
                    "Camera permission is required for Driving Mode."
            }
        }

    fun requestDrivingPermissions() {

        val permissions = mutableListOf(
            Manifest.permission.CAMERA
        )

        if (Build.VERSION.SDK_INT >= 33) {
            permissions.add(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        permissionLauncher.launch(
            permissions.toTypedArray()
        )
    }

    val prefs = remember(context) { context.getSharedPreferences("wildguard_voice", Context.MODE_PRIVATE) }
    val audio = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager }
    val scheme = MaterialTheme.colorScheme
    val now = driveTick()
    val active = WildGuardCameraService.sessionOpen
    val age = now - WildGuardCameraService.frameTime
    val status = when {
        !active -> "Monitoring off"
        WildGuardCameraService.frameError -> "Frame analysis failed"
        age > 10000L -> "Waiting for camera frames"
        WildGuardCameraService.firstFrame -> "Monitoring active"
        else -> "Starting camera…"
    }
    val voice = when {
        !prefs.getBoolean("enabled", true) -> "Muted"
        audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0 -> "Volume off"
        else -> "Enabled"
    }
    val camera = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val notifications = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    fun channelAvailable(id: String): Boolean {
        if (!notifications) return false
        if (android.os.Build.VERSION.SDK_INT < 26) return true
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val channel = manager?.getNotificationChannel(id) ?: return true
        return channel.importance != android.app.NotificationManager.IMPORTANCE_NONE
    }
    val monitorVisible = channelAvailable("wildguard_monitoring")
    val alertsVisible = channelAvailable("wildguard_alerts")
    val gps = context.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
    val location = when {
        !active -> "Optional"
        !WildGuardCameraService.loggingLocation -> "Off"
        !androidx.core.location.LocationManagerCompat.isLocationEnabled(gps) -> "Device off"
        else -> "Enabled"
    }
    Surface(shape = RoundedCornerShape(24.dp), color = scheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column {
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp).background(Color(0xFF0C302B))) {
                RoadScene(Modifier.matchParentSize())
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Driving mode", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                    Text(status, color = Color(0xFFAAF1D8), style = MaterialTheme.typography.titleSmall)
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row {
                    Readout("Camera access", if (camera) "Allowed" else "Required", Modifier.weight(1f))
                    Readout("Notifications", when {
                        !notifications -> "Disabled"
                        !monitorVisible || !alertsVisible -> "Partly disabled"
                        else -> "Allowed"
                    }, Modifier.weight(1f))
                }
                Row {
                    Readout("Voice alerts", voice, Modifier.weight(1f))
                    Readout("Location logging", location, Modifier.weight(1f))
                }
                if (!monitorVisible || !alertsVisible) {
                    Text(when {
                        !notifications -> "Notifications are off. Use the in-app Stop button to end monitoring."
                        !monitorVisible -> "Monitoring controls are hidden. Stop monitoring here."
                        else -> "Wildlife alert notifications are off."
                    }, color = scheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + context.packageName))
                        runCatching { context.startActivity(intent) }.onFailure {
                            android.widget.Toast.makeText(context, "Open Android Settings > Apps > WildGuard", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Open app settings") }
                }
                if (active && (age > 10000L || WildGuardCameraService.frameError)) {
                    Text("Camera analysis is interrupted. Stop and restart monitoring while stationary.",
                        color = scheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (permissionMessage.isNotBlank() && !active) Text(permissionMessage, style = MaterialTheme.typography.bodySmall)
                Button(onClick = {
                    if (active) {
                        try { stopDrivingService(context) }
                        catch (_: Exception) { android.widget.Toast.makeText(context, "Could not stop monitoring", android.widget.Toast.LENGTH_SHORT).show() }
                    } else requestDrivingPermissions()
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    colors = if (active) ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError)
                        else ButtonDefaults.buttonColors()) {
                    Text(if (active) "Stop monitoring" else "Start driving mode")
                }
                Text(if (active && !monitorVisible) "Stop monitoring here before leaving your session."
                    else if (active) "Stop monitoring here or from the notification. If Android closes WildGuard, restart monitoring manually."
                    else "Mount your phone facing the road. Check sound in Settings before driving.",
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Readout(title: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun RoadScene(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun ridge(tint: Long, vararg points: Pair<Float, Float>) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f,h)
                points.forEach { (x,y) -> lineTo(w*x,h*y) }
                lineTo(w,h)
                close()
            }
            drawPath(path, Color(tint))
        }
        drawCircle(Color(0xFFEBCC8E), h*.115f, Offset(w*.84f,h*.29f))
        ridge(0xFF286253,0f to .99f,.52f to .72f,.68f to .36f,.78f to .59f,.96f to .24f,1f to .29f)
        ridge(0xFF16483F,0f to .86f,.34f to .75f,.72f to .85f,.89f to .5f,1f to .65f)
        ridge(0xFF0A2521,0f to .78f,.46f to .96f,.77f to .7f,1f to .78f)
        fun bend(x: Float, width: Float, color: Color) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(.76f*w,.7f*h)
                cubicTo(.54f*w,.86f*h,.9f*w,.79f*h,x*w,h)
                lineTo((x+width)*w,h)
                cubicTo(.95f*w,.78f*h,.57f*w,.85f*h,.76f*w,.7f*h)
                close()
            }
            drawPath(path,color)
        }
        bend(.57f,.29f,Color(0xFF688A7C))
        bend(.697f,.016f,Color(0xFFFFEBC4))
    }
}

@Composable
private fun driveTick(): Long {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000)
            now = android.os.SystemClock.elapsedRealtime()
        }
    }
    return now
}

@Composable
fun LiveDetectionScreen() {
    val tick = driveTick()
    val active = tick >= 0 && WildGuardCameraService.sessionOpen
    var driving by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(active) }
    LaunchedEffect(active) { if (active) driving = true }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(selected = !driving && !active, onClick = { driving = false },
                enabled = !active, label = { Text("Camera scan") }, modifier = Modifier.weight(1f))
            FilterChip(selected = driving || active, onClick = { driving = true },
                label = { Text("Driving mode") }, modifier = Modifier.weight(1f))
        }
        if (driving || active) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                DrivePanel()
                Spacer(Modifier.height(14.dp))
                Text(if (active) "Stop monitoring before switching to camera scan."
                    else "Driving mode uses the rear camera in the background. It can miss hazards.",
                    style = MaterialTheme.typography.bodySmall)
            }
        } else ScanModeContent(Modifier.weight(1f))
    }
}

private fun startDrivingService(context: Context, includeLocation: Boolean) {

    val intent = Intent(
        context,
        WildGuardCameraService::class.java
    ).apply {
        action = WildGuardCameraService.ACTION_START
        putExtra(WildGuardCameraService.EXTRA_LOG_LOCATION, includeLocation)
    }

    ContextCompat.startForegroundService(
        context,
        intent
    )
}

private fun stopDrivingService(context: Context) {

    val intent = Intent(
        context,
        WildGuardCameraService::class.java
    ).apply {
        action = WildGuardCameraService.ACTION_STOP
    }

    context.startService(intent)
}

@Composable
private fun ScanModeContent(
    modifier: Modifier = Modifier
) {

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var cameraPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            cameraPermissionGranted = granted
        }

    LaunchedEffect(Unit) {
        if (!cameraPermissionGranted) {
            permissionLauncher.launch(
                Manifest.permission.CAMERA
            )
        }
    }

    if (!cameraPermissionGranted) {

        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            Text("Camera permission is required.")

            Spacer(Modifier.height(12.dp))

            Button(
                onClick = {
                    permissionLauncher.launch(
                        Manifest.permission.CAMERA
                    )
                }
            ) {
                Text("Grant Camera Permission")
            }
        }

        return
    }

    ScanCameraContent(
        context = context,
        lifecycleOwner = lifecycleOwner,
        modifier = modifier
    )
}

@Composable
private fun ScanCameraContent(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    modifier: Modifier = Modifier
) {

    var scanStatus by remember { mutableStateOf("Starting camera…") }
    var detections by remember {
        mutableStateOf<List<Detection>>(emptyList())
    }

    var frameWidth by remember {
        mutableIntStateOf(640)
    }

    var frameHeight by remember {
        mutableIntStateOf(480)
    }

    var isPaused by remember {
        mutableStateOf(false)
    }

    val pausedFlag = remember {
        AtomicBoolean(false)
    }

    val processing = remember {
        AtomicBoolean(false)
    }

    val mainHandler = remember {
        Handler(Looper.getMainLooper())
    }

    val detector = remember {
        WildGuardDetector(context)
    }

    val analyzerExecutor = remember {
        Executors.newSingleThreadExecutor()
    }

    val cameraController = remember {
        LifecycleCameraController(context).apply {

            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

            setImageAnalysisBackpressureStrategy(
                ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            )

            setImageAnalysisImageQueueDepth(1)
        }
    }

    DisposableEffect(
        cameraController,
        detector,
        analyzerExecutor
    ) {

        cameraController.bindToLifecycle(lifecycleOwner)

        cameraController.setImageAnalysisAnalyzer(
            analyzerExecutor,
            ImageAnalysis.Analyzer { imageProxy ->

                if (
                    pausedFlag.get() ||
                    !processing.compareAndSet(false, true)
                ) {
                    imageProxy.close()
                    return@Analyzer
                }

                var bitmap: Bitmap? = null

                try {

                    bitmap = imageProxy.toBitmap()

                    val rotation =
                        imageProxy.imageInfo.rotationDegrees

                    if (rotation != 0) {

                        val rotated = rotateBitmap(
                            bitmap,
                            rotation
                        )

                        bitmap.recycle()
                        bitmap = rotated
                    }

                    val currentBitmap = bitmap

                    val results = detector.detect(currentBitmap)

                    val width = currentBitmap.width
                    val height = currentBitmap.height
                    mainHandler.post {
                        if (!pausedFlag.get()) {
                            detections = results
                            frameWidth = width
                            frameHeight = height
                            scanStatus = if (results.isEmpty()) "No detections in this frame" else
                                results.joinToString(" · ") { "${it.label} ${(it.confidence * 100).roundToInt()}%" }
                        }
                    }

                } catch (e: Exception) {

                    mainHandler.post {
                        detections = emptyList()
                        scanStatus = "Could not analyse frame"
                    }
                    android.util.Log.e(
                        "WildGuardScan",
                        "Detection failed",
                        e
                    )

                } finally {

                    bitmap?.recycle()
                    imageProxy.close()
                    processing.set(false)
                }
            }
        )

        onDispose {

            cameraController.clearImageAnalysisAnalyzer()
            cameraController.unbind()

            pausedFlag.set(true)
            analyzerExecutor.execute { detector.close() }
            analyzerExecutor.shutdown()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Color.Black,
                    RoundedCornerShape(16.dp)
                )
        ) {

            AndroidView(
                modifier = Modifier.fillMaxSize(),

                factory = { viewContext ->

                    PreviewView(viewContext).apply {

                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        controller = cameraController

                        scaleType =
                            PreviewView.ScaleType.FIT_CENTER
                    }
                },

                update = { previewView ->
                    previewView.controller = cameraController
                }
            )

            DetectionOverlay(
                detections = detections,
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                modifier = Modifier.fillMaxSize()
            )

            if (isPaused) {

                Surface(
                    modifier = Modifier.align(Alignment.Center),
                    color = Color.Black.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(12.dp)
                ) {

                    Text(
                        text = "DETECTION PAUSED",
                        modifier = Modifier.padding(16.dp),
                        color = Color.White
                    )
                }
            }
        }

        Button(
            modifier = Modifier.fillMaxWidth(),

            onClick = {

                isPaused = !isPaused
                pausedFlag.set(isPaused)

                if (isPaused) {
                    detections = emptyList()
                }
            }
        ) {

            Text(
                if (isPaused)
                    "Resume Scanning"
                else
                    "Pause Scanning"
            )
        }

        Text(if (isPaused) "Scanning paused" else scanStatus, style = MaterialTheme.typography.titleSmall,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
private fun DetectionOverlay(
    detections: List<Detection>,
    frameWidth: Int,
    frameHeight: Int,
    modifier: Modifier = Modifier
) {

    Canvas(modifier = modifier) {

        if (frameWidth <= 0 || frameHeight <= 0) {
            return@Canvas
        }

        val scale = min(
            size.width / frameWidth.toFloat(),
            size.height / frameHeight.toFloat()
        )

        val offsetX =
            (size.width - frameWidth * scale) / 2f

        val offsetY =
            (size.height - frameHeight * scale) / 2f

        detections.forEach { detection ->

            val left = offsetX + detection.left * scale
            val top = offsetY + detection.top * scale
            val right = offsetX + detection.right * scale
            val bottom = offsetY + detection.bottom * scale

            drawRect(
                color = if (detection.label.startsWith("Unidentified")) Color(0xFFFFCA70) else Color(0xFF61E9BC),
                topLeft = Offset(left, top),
                size = Size(
                    right - left,
                    bottom - top
                ),
                style = Stroke(width = 3.dp.toPx())
            )

            val pad = 5.dp.toPx()
            val fontSize = 13.dp.toPx()
            drawIntoCanvas { canvas ->
                val paint = AndroidPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK
                    textSize = fontSize
                    typeface = Typeface.DEFAULT_BOLD
                }
                val label = "${detection.label}  ${(detection.confidence * 100).roundToInt()}%"
                val width = paint.measureText(label) + pad * 2
                val height = paint.descent() - paint.ascent() + 2 * pad
                val x = left.coerceIn(0f, (size.width - width).coerceAtLeast(0f))
                val y = (top - height).coerceIn(0f, (size.height - height).coerceAtLeast(0f))
                val fill = AndroidPaint(paint).apply {
                    color = if (detection.label.startsWith("Unidentified")) 0xFFFFCA70.toInt() else 0xFF61E9BC.toInt()
                }
                canvas.nativeCanvas.drawRoundRect(x,y,x+width,y+height,pad,pad,fill)
                canvas.nativeCanvas.drawText(label,x+pad,y+pad-paint.ascent(),paint)
            }
        }
    }
}

private fun rotateBitmap(
    bitmap: Bitmap,
    degrees: Int
): Bitmap {

    val matrix = Matrix().apply {
        postRotate(degrees.toFloat())
    }

    return Bitmap.createBitmap(
        bitmap,
        0,
        0,
        bitmap.width,
        bitmap.height,
        matrix,
        true
    )
}
