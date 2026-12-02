
package com.wildguard.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.wildguard.app.MainActivity
import com.wildguard.app.ai.Detection
import com.wildguard.app.ai.DetectionHistoryStore
import com.wildguard.app.ai.WildGuardDetector
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class WildGuardCameraService : LifecycleService() {

    companion object {
        private const val TAG = "WildGuardCameraService"

        const val ACTION_START =
            "com.wildguard.app.action.START_MONITORING"

        const val ACTION_STOP =
            "com.wildguard.app.action.STOP_MONITORING"

        private const val CHANNEL_ID = "wildguard_monitoring"
        private const val ALERT_CHANNEL_ID = "wildguard_alerts"

        private const val SERVICE_NOTIFICATION_ID = 4101
        private const val ALERT_COOLDOWN = 20_000L

        private const val CAMERA_PERMISSION =
            android.Manifest.permission.CAMERA

        private const val NOTIFICATION_PERMISSION =
            android.Manifest.permission.POST_NOTIFICATIONS
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var detector: WildGuardDetector? = null
    private var cameraExecutor: ExecutorService? = null

    private val processing = AtomicBoolean(false)
    private val lastAlertTime = mutableMapOf<String, Long>()

    @Volatile
    private var running = false

    override fun onCreate() {
        super.onCreate()

        createNotificationChannels()

        cameraExecutor = Executors.newSingleThreadExecutor()

        Log.i(TAG, "Driving service created")
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        super.onStartCommand(intent, flags, startId)

        when (intent?.action) {

            ACTION_STOP -> {
                stopMonitoring()
                return START_NOT_STICKY
            }

            ACTION_START, null -> {

                if (running) {
                    return START_STICKY
                }

                if (!hasCameraPermission()) {
                    Log.e(TAG, "Camera permission missing")
                    stopSelf()
                    return START_NOT_STICKY
                }

                try {
                    startForegroundSafely()
                    running = true
                    startCamera()
                } catch (e: Exception) {
                    Log.e(TAG, "Unable to start monitoring", e)
                    stopMonitoring()
                    return START_NOT_STICKY
                }
            }
        }

        return START_STICKY
    }

    private fun startForegroundSafely() {

        val notification = buildServiceNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

            startForeground(
                SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )

        } else {

            startForeground(
                SERVICE_NOTIFICATION_ID,
                notification
            )
        }
    }

    private fun startCamera() {

        detector = WildGuardDetector(applicationContext)

        val providerFuture =
            ProcessCameraProvider.getInstance(applicationContext)

        providerFuture.addListener({

            try {

                if (!running) return@addListener

                cameraProvider = providerFuture.get()

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(
                        ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                    )
                    .build()

                imageAnalysis = analysis

                analysis.setAnalyzer(
                    cameraExecutor!!
                ) { imageProxy ->

                    analyzeFrame(imageProxy)
                }

                cameraProvider?.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    analysis
                )

                Log.i(TAG, "Background camera started")

            } catch (e: Exception) {

                Log.e(TAG, "Camera initialization failed", e)
                stopMonitoring()
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {

        if (!running ||
            !processing.compareAndSet(false, true)
        ) {
            imageProxy.close()
            return
        }

        var bitmap: Bitmap? = null

        try {

            bitmap = imageProxy.toBitmap()

            val rotation = imageProxy.imageInfo.rotationDegrees

            if (rotation != 0) {

                val rotated = rotateBitmap(bitmap, rotation)

                bitmap.recycle()
                bitmap = rotated
            }

            val results = detector?.detect(bitmap).orEmpty()

            if (results.isNotEmpty() && running) {

                // Save background detections to History.
                DetectionHistoryStore.record(
                    applicationContext,
                    results
                )

                // Send notifications with cooldown.
                sendAnimalAlerts(results)
            }

        } catch (e: Exception) {

            Log.e(TAG, "Frame analysis failed", e)

        } finally {

            bitmap?.recycle()
            imageProxy.close()
            processing.set(false)
        }
    }

    private fun sendAnimalAlerts(
        detections: List<Detection>
    ) {

        val now = System.currentTimeMillis()

        for (detection in detections) {

            if (!running) return

            val label = detection.label

            val previous = lastAlertTime[label] ?: 0L

            // Avoid repeatedly alerting for the same animal.
            if (now - previous < ALERT_COOLDOWN) {
                continue
            }

            lastAlertTime[label] = now

            showAnimalNotification(
                label = label,
                confidence = detection.confidence
            )
        }
    }

    private fun showAnimalNotification(
        label: String,
        confidence: Float
    ) {

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                NOTIFICATION_PERMISSION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Notification permission not granted")
            return
        }

        val animalName = when (label.lowercase()) {
            "cow" -> "Cow"
            "monkey" -> "Monkey"
            "tapir" -> "Tapir"
            "dog" -> "Dog"
            "person" -> "Person"
            else -> label
        }

        val notification = NotificationCompat.Builder(
            this,
            ALERT_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("WildGuard - Wildlife Alert")
            .setContentText(
                "$animalName detected - ${(confidence * 100).toInt()}% confidence"
            )
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(
                        "Wildlife detected: $animalName\n" +
                                "Confidence: ${(confidence * 100).toInt()}%"
                    )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .build()

        try {

            NotificationManagerCompat.from(this).notify(
                5000 + label.hashCode().and(0x7FFFFFFF) % 1000,
                notification
            )

            Log.i(TAG, "Alert sent for $animalName")

        } catch (e: SecurityException) {

            Log.e(TAG, "Notification permission unavailable", e)
        }
    }

    private fun buildServiceNotification(): Notification {

        val openAppIntent = Intent(
            this,
            MainActivity::class.java
        )

        val pendingIntent = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("WildGuard Driving Mode")
            .setContentText("Wildlife monitoring is active")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun createNotificationChannels() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val monitoringChannel = NotificationChannel(
                CHANNEL_ID,
                "Driving Mode",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description =
                    "Shows when WildGuard monitoring is active"
            }

            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Wildlife Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description =
                    "Alerts when animals are detected"
                enableVibration(true)
                setSound(
                    android.provider.Settings.System.DEFAULT_NOTIFICATION_URI,
                    android.media.AudioAttributes.Builder()
                        .setUsage(
                            android.media.AudioAttributes.USAGE_NOTIFICATION
                        )
                        .build()
                )
            }

            val manager =
                getSystemService(NotificationManager::class.java)

            manager.createNotificationChannel(monitoringChannel)
            manager.createNotificationChannel(alertChannel)
        }
    }

    private fun hasCameraPermission(): Boolean {

        return ContextCompat.checkSelfPermission(
            this,
            CAMERA_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED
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

    private fun stopMonitoring() {

        if (!running && detector == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        running = false

        try {
            imageAnalysis?.clearAnalyzer()
            cameraProvider?.unbindAll()
        } catch (e: Exception) {
            Log.e(TAG, "Camera release error", e)
        }

        imageAnalysis = null
        cameraProvider = null

        detector?.close()
        detector = null

        cameraExecutor?.shutdown()
        cameraExecutor = null

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()

        Log.i(TAG, "Driving monitoring stopped")
    }

    override fun onDestroy() {

        running = false

        try {
            imageAnalysis?.clearAnalyzer()
            cameraProvider?.unbindAll()
        } catch (e: Exception) {
            Log.e(TAG, "Cleanup error", e)
        }

        detector?.close()
        detector = null

        cameraExecutor?.shutdownNow()

        super.onDestroy()

        Log.i(TAG, "Driving service destroyed")
    }
}
