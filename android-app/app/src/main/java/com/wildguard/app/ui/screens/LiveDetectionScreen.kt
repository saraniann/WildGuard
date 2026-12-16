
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

private enum class DetectionMode {
    SCAN,
    DRIVING
}

@Composable
fun LiveDetectionScreen() {

    val context = LocalContext.current

    var selectedMode by remember {
        mutableStateOf(DetectionMode.SCAN)
    }

    var isMonitoring by remember {
        mutableStateOf(false)
    }

    var permissionMessage by remember {
        mutableStateOf("")
    }

    // Ask separately for optional location logging each time Driving Mode starts.
    var showLocationChoice by remember { mutableStateOf(false) }

    val beginDriving: (Boolean) -> Unit = { includeLocation ->
        try {
            startDrivingService(context, includeLocation)
            isMonitoring = true
            permissionMessage = ""
        } catch (e: Exception) {
            isMonitoring = false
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

    fun stopDriving() {

        stopDrivingService(context)
        isMonitoring = false
        permissionMessage = "Driving Mode stopped."
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {

        Text(
            text = "Live Detection",
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = "Choose how you want to monitor wildlife.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Mode selection
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {

            Button(
                modifier = Modifier.weight(1f),
                onClick = {

                    if (isMonitoring) {
                        stopDriving()
                    }

                    selectedMode = DetectionMode.SCAN
                    permissionMessage = ""
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor =
                        if (selectedMode == DetectionMode.SCAN)
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.surfaceVariant,
                    contentColor =
                        if (selectedMode == DetectionMode.SCAN)
                            MaterialTheme.colorScheme.onPrimary
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Text("Scan Mode")
            }

            Button(
                modifier = Modifier.weight(1f),
                onClick = {
                    selectedMode = DetectionMode.DRIVING
                    permissionMessage = ""
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor =
                        if (selectedMode == DetectionMode.DRIVING)
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.surfaceVariant,
                    contentColor =
                        if (selectedMode == DetectionMode.DRIVING)
                            MaterialTheme.colorScheme.onPrimary
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Text("Driving Mode")
            }
        }

        HorizontalDivider()

        when (selectedMode) {

            DetectionMode.SCAN -> {
                ScanModeContent(
                    modifier = Modifier.weight(1f)
                )
            }

            DetectionMode.DRIVING -> {
                DrivingModeContent(
                    isMonitoring = isMonitoring,
                    message = permissionMessage,
                    onStart = {
                        requestDrivingPermissions()
                    },
                    onStop = {
                        stopDriving()
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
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

                    mainHandler.post {

                        detections = results
                        frameWidth = currentBitmap.width
                        frameHeight = currentBitmap.height
                    }

                } catch (e: Exception) {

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

            analyzerExecutor.shutdown()

            detector.close()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        Text(
            text = "Scan Mode",
            style = MaterialTheme.typography.titleLarge
        )

        Text(
            text = "Point your rear camera towards the surroundings.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(
                    Color.Black,
                    RoundedCornerShape(16.dp)
                )
        ) {

            AndroidView(
                modifier = Modifier.fillMaxSize(),

                factory = { viewContext ->

                    PreviewView(viewContext).apply {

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

        Card(
            modifier = Modifier.fillMaxWidth()
        ) {

            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {

                Text(
                    "Detection Results",
                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    when {
                        isPaused -> "Scanning paused"
                        detections.isEmpty() -> "No wildlife detected"
                        else -> "${detections.size} object(s) detected"
                    },
                    color = MaterialTheme.colorScheme.primary
                )

                detections.forEach { detection ->

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {

                        Text(detection.label)

                        Text(
                            "${(detection.confidence * 100).toInt()}%"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrivingModeContent(
    isMonitoring: Boolean,
    message: String,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {

        Text(
            text = "Driving Mode",
            style = MaterialTheme.typography.titleLarge
        )

        Text(
            text = "Monitor wildlife while using navigation apps.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor =
                    if (isMonitoring)
                        MaterialTheme.colorScheme.primaryContainer
                    else
                        MaterialTheme.colorScheme.surfaceVariant
            )
        ) {

            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                Text(
                    if (isMonitoring)
                        "MONITORING ACTIVE"
                    else
                        "MONITORING INACTIVE",
                    style = MaterialTheme.typography.titleLarge
                )

                Text(
                    if (isMonitoring)
                        "WildGuard background monitoring has been started."
                    else
                        "Start monitoring before opening Waze or Google Maps."
                )
            }
        }

        Button(
            onClick = onStart,
            enabled = !isMonitoring,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Start Driving Mode")
        }

        OutlinedButton(
            onClick = onStop,
            enabled = isMonitoring,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Stop Driving Mode")
        }

        if (message.isNotEmpty()) {

            Text(
                text = message,
                color = MaterialTheme.colorScheme.primary
            )
        }

        HorizontalDivider()

        Text(
            "How to use",
            style = MaterialTheme.typography.titleMedium
        )

        Text("1. Start Driving Mode while WildGuard is open.")

        Text("2. Allow camera and notification permissions.")

        Text("3. Wait for the monitoring notification.")

        Text("4. Switch to Waze or Google Maps.")

        Text("5. Receive notifications when animals are detected.")

        Text("6. Return to WildGuard and stop monitoring.")

        Spacer(Modifier.height(8.dp))

        Text(
            text = "Android may interrupt camera access if another app takes control of the camera. Always check that monitoring remains active.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
                color = Color(0xFF24E59B),
                topLeft = Offset(left, top),
                size = Size(
                    right - left,
                    bottom - top
                ),
                style = Stroke(width = 3.dp.toPx())
            )

            drawIntoCanvas { canvas ->

                val paint = AndroidPaint(
                    AndroidPaint.ANTI_ALIAS_FLAG
                ).apply {
                    color = android.graphics.Color.WHITE
                    textSize = 34f
                    typeface = Typeface.DEFAULT_BOLD
                }

                val label =
                    "${detection.label} " +
                            "${(detection.confidence * 100).toInt()}%"

                val labelTop = (top - 12f).coerceAtLeast(34f)

                val backgroundPaint = AndroidPaint(
                    AndroidPaint.ANTI_ALIAS_FLAG
                ).apply {
                    color = android.graphics.Color.rgb(20, 160, 110)
                    style = AndroidPaint.Style.FILL
                }

                val labelWidth = paint.measureText(label)

                canvas.nativeCanvas.drawRect(
                    left,
                    labelTop - 36f,
                    left + labelWidth + 16f,
                    labelTop + 8f,
                    backgroundPaint
                )

                canvas.nativeCanvas.drawText(
                    label,
                    left + 8f,
                    labelTop,
                    paint
                )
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
