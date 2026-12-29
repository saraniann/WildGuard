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
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.wildguard.app.MainActivity
import com.wildguard.app.ai.AnimalTracker
import com.wildguard.app.ai.AssessedEncounter
import com.wildguard.app.ai.HazardAssessment
import com.wildguard.app.ai.HazardEngine
import com.wildguard.app.ai.SpokenLabelHistory
import com.wildguard.app.ai.DetectionHistoryStore
import com.wildguard.app.ai.PerformanceMonitor
import com.wildguard.app.ai.WildGuardDetector
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class WildGuardCameraService : LifecycleService() {

    companion object {
        @Volatile internal var sessionOpen = false
            private set
        @Volatile internal var firstFrame = false
            private set
        @Volatile internal var frameError = false
            private set
        @Volatile internal var frameTime = 0L
            private set
        @Volatile internal var loggingLocation = false
            private set

        private const val TAG = "WildGuardCameraService"

        private const val AUTO_ZOOM_RATIO = 2.0f
        private const val AUTO_ZOOM_HOLD_MS = 2500L
        private const val AUTO_ZOOM_COOLDOWN_MS = 6000L

        const val ACTION_START =
            "com.wildguard.app.action.START_MONITORING"

        const val ACTION_STOP =
            "com.wildguard.app.action.STOP_MONITORING"

        const val EXTRA_LOG_LOCATION = "com.wildguard.app.extra.LOG_LOCATION"

        private const val ACTION_TOGGLE_VOICE =
            "com.wildguard.app.action.TOGGLE_VOICE"

        private const val CHANNEL_ID = "wildguard_monitoring"
        private const val ALERT_CHANNEL_ID = "wildguard_alerts"

        private const val SERVICE_NOTIFICATION_ID = 4101

        private const val CAMERA_PERMISSION =
            android.Manifest.permission.CAMERA

        private const val NOTIFICATION_PERMISSION =
            android.Manifest.permission.POST_NOTIFICATIONS
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var detector: WildGuardDetector? = null
    private var cameraExecutor: ExecutorService? = null

    // Optional encounter evidence, separate from camera inference.
    private val snapshotExecutor = Executors.newSingleThreadExecutor()
    private val snapshotSlots = java.util.concurrent.Semaphore(2)

    // Refresh only on status transitions, not on every camera frame.
    private val healthHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastHealth = ""
    private fun health(): String = when {
        frameError -> "Analysis failed"
        SystemClock.elapsedRealtime() - frameTime > 10_000L -> "No recent frames"
        firstFrame -> "Monitoring active"
        else -> "Starting camera"
    }
    private val healthCheck = object : Runnable {
        override fun run() {
            if (!running) return
            if (!hasCameraPermission()) {
                Log.w(TAG, "Camera permission lost; stopping monitoring")
                stopMonitoring()
                return
            }
            val next = health()
            if (next != lastHealth) {
                lastHealth = next
                refreshMonitoringNotification()
            }
            healthHandler.postDelayed(this, 2000L)
        }
    }

    private val processing = AtomicBoolean(false)
    private var camera: Camera? = null
    @Volatile private var isZoomed = false
    private var lastZoomTime = 0L
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var zoomRevertRunnable: Runnable? = null

    private val tracker = AnimalTracker()
    private val hazardEngine = HazardEngine()
    @Volatile private var voiceAlerts: DrivingVoiceAlerts? = null
    @Volatile private var locationProvider: EncounterLocationProvider? = null
    private var locationForeground = false
    private var locationActive = false
    private val sessionId = UUID.randomUUID().toString()
    private val spokenLabelHistory = SpokenLabelHistory()
    private val performanceMonitor = PerformanceMonitor()

    @Volatile
    private var running = false

    private val voicePreferenceListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "enabled" && running) android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (running) refreshMonitoringNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()

        createNotificationChannels()
        voiceAlerts = DrivingVoiceAlerts(applicationContext)
        getSharedPreferences("wildguard_voice", MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(voicePreferenceListener)
        locationProvider = EncounterLocationProvider(applicationContext)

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

            ACTION_TOGGLE_VOICE -> {
                if (!running) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                voiceAlerts?.toggle()
                refreshMonitoringNotification()
                return START_NOT_STICKY
            }

            ACTION_STOP -> {
                stopMonitoring()
                return START_NOT_STICKY
            }

            // Restarting a killed process must not start the camera without a new user action.
            null -> {
                if (!running) stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {

                if (running) {
                    return START_NOT_STICKY
                }

                if (!hasCameraPermission()) {
                    Log.e(TAG, "Camera permission missing")
                    stopSelf()
                    return START_NOT_STICKY
                }

                try {
                    // Only add location foreground type if selected for this session and available.
                    locationForeground = intent?.getBooleanExtra(EXTRA_LOG_LOCATION, false) == true &&
                        locationProvider?.isAvailable() == true
                    try {
                        startForegroundSafely()
                    } catch (e: SecurityException) {
                        if (!locationForeground) throw e
                        // A denied/revoked location permission must not prevent camera monitoring.
                        Log.w(TAG, "Location service type unavailable; continuing camera-only", e)
                        locationForeground = false
                        startForegroundSafely()
                    }
                    spokenLabelHistory.reset()
                    performanceMonitor.start()
                    running = true
                    locationActive = locationForeground && locationProvider?.start() == true
                    firstFrame = false
                    frameError = false
                    frameTime = SystemClock.elapsedRealtime()
                    loggingLocation = locationActive
                    sessionOpen = true
                    lastHealth = health()
                    healthHandler.removeCallbacks(healthCheck)
                    healthHandler.postDelayed(healthCheck, 2000L)
                    refreshMonitoringNotification()
                    startCamera()
                } catch (e: Exception) {
                    Log.e(TAG, "Unable to start monitoring", e)
                    stopMonitoring()
                    return START_NOT_STICKY
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun startForegroundSafely() {

        val notification = buildServiceNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

            startForeground(
                SERVICE_NOTIFICATION_ID,
                notification,
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) or
                    (if (locationForeground) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
            )

        } else {

            startForeground(
                SERVICE_NOTIFICATION_ID,
                notification
            )
        }
    }

    private fun refreshMonitoringNotification() {
        try {
            getSystemService(NotificationManager::class.java)
                ?.notify(SERVICE_NOTIFICATION_ID, buildServiceNotification())
        } catch (e: Exception) {
            Log.w(TAG, "Unable to refresh monitoring notification", e)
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

                camera = cameraProvider?.bindToLifecycle(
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

            val activeDetector = detector ?: return
            val detectionStartedNs = SystemClock.elapsedRealtimeNanos()

            val results = activeDetector.detect(bitmap, recordHistory = false)

            val detectionElapsedNs =
                SystemClock.elapsedRealtimeNanos() - detectionStartedNs

            if (!running) return

            performanceMonitor.recordFrame(detectionElapsedNs, activeDetector)

            frameTime = SystemClock.elapsedRealtime()
            firstFrame = true
            frameError = false

            val now = SystemClock.elapsedRealtime()

            // Automatically zoom camera to identify detected object in driving mode, then revert back
            if (results.isNotEmpty() && !isZoomed && (now - lastZoomTime > AUTO_ZOOM_COOLDOWN_MS)) {
                triggerAutoZoom(now)
            }

            // Empty frames must reach both tracker and hazard engine.
            val observations = tracker.update(results, bitmap.width, bitmap.height, now)

            // Record every analysed frame, including empty frames.
            spokenLabelHistory.update(observations)
            val alerts = hazardEngine.update(observations, bitmap.width, bitmap.height, now)
                .filter { it.shouldAlert }
            if (alerts.isNotEmpty() && running) {
                try {
                    val location = try {
                        locationProvider?.snapshot()
                    } catch (e: Exception) {
                        Log.w(TAG, "Location fix unavailable; continuing without location", e)
                        null
                    }
                    DetectionHistoryStore.recordHazardAlerts(applicationContext, sessionId, alerts, location)
                } catch (e: Exception) {
                    Log.e(TAG, "Unable to record tracked encounter", e)
                }
                val decisionTime = SystemClock.elapsedRealtime()

                for (alert in alerts) {
                    performanceMonitor.recordAlert(
                        firstSeenMillis = alert.observation.firstSeenMillis,
                        decisionMillis = decisionTime,
                        escalation = alert.escalation
                    )
                }

                sendAnimalAlerts(alerts)

                // Dispatch alerts before preparing optional evidence.
                if (running) {
                    try {
                        if (DetectionHistoryStore.snapshotsEnabled(applicationContext)) {
                            val encounterIds = alerts.map {
                                "$sessionId:${it.observation.trackId}"
                            }.distinct()

                            saveEncounterSnapshots(bitmap, encounterIds)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Snapshot preparation skipped", e)
                    } catch (e: OutOfMemoryError) {
                        Log.w(TAG, "Insufficient memory for snapshot")
                    }
                }
            }

        } catch (e: Exception) {

            if (running) frameError = true
            Log.e(TAG, "Frame analysis failed", e)

        } finally {

            bitmap?.recycle()
            imageProxy.close()
            processing.set(false)
        }
    }


    private fun saveEncounterSnapshots(
        frame: Bitmap,
        encounterIds: List<String>
    ) {
        if (!running || frame.isRecycled || encounterIds.isEmpty()) return

        val app = applicationContext

        val pending = encounterIds.filter {
            DetectionHistoryStore.needsSnapshot(app, it)
        }

        if (pending.isEmpty()) return

        // Bound memory usage during closely spaced alerts.
        if (!snapshotSlots.tryAcquire()) {
            Log.d(TAG, "Snapshot skipped: worker busy")
            return
        }

        var ownedBitmap: Bitmap? = null
        var submitted = false

        try {
            val longestSide = maxOf(frame.width, frame.height)

            val snapshot = if (longestSide > 960) {
                val scale = 960f / longestSide

                Bitmap.createScaledBitmap(
                    frame,
                    (frame.width * scale).toInt().coerceAtLeast(1),
                    (frame.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                frame.copy(Bitmap.Config.ARGB_8888, false) ?: return
            }

            // Never allow the worker to own the camera's original bitmap.
            if (snapshot === frame) return

            ownedBitmap = snapshot

            snapshotExecutor.execute {
                try {
                    if (DetectionHistoryStore.snapshotsEnabled(app)) {
                        val jpeg = java.io.ByteArrayOutputStream().use { output ->
                            if (snapshot.compress(
                                    Bitmap.CompressFormat.JPEG,
                                    80,
                                    output
                                )
                            ) {
                                output.toByteArray()
                            } else {
                                null
                            }
                        }

                        if (jpeg != null) {
                            for (encounterId in pending) {
                                if (!DetectionHistoryStore.snapshotsEnabled(app)) {
                                    break
                                }

                                if (DetectionHistoryStore.attachSnapshot(
                                        app,
                                        encounterId,
                                        jpeg
                                    )
                                ) {
                                    Log.i(TAG, "Encounter snapshot saved")
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to save encounter snapshot", e)
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "Insufficient memory for JPEG encoding")
                } finally {
                    snapshot.recycle()
                    snapshotSlots.release()
                }
            }

            submitted = true

        } finally {
            if (!submitted) {
                ownedBitmap?.recycle()
                snapshotSlots.release()
            }
        }
    }

    private fun triggerAutoZoom(now: Long) {
        isZoomed = true
        lastZoomTime = now
        mainHandler.post {
            try {
                val activeCamera = camera ?: return@post
                val zoomState = activeCamera.cameraInfo.zoomState.value
                val maxZoom = zoomState?.maxZoomRatio ?: AUTO_ZOOM_RATIO
                val targetZoom = AUTO_ZOOM_RATIO.coerceIn(1.0f, maxZoom)

                Log.i(TAG, "Object detected in driving mode. Auto-zooming to ${targetZoom}x for identification")
                activeCamera.cameraControl.setZoomRatio(targetZoom)

                zoomRevertRunnable?.let { mainHandler.removeCallbacks(it) }

                val revertRunnable = Runnable {
                    try {
                        Log.i(TAG, "Identification window complete. Reverting camera zoom to 1.0x")
                        camera?.cameraControl?.setZoomRatio(1.0f)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to revert camera zoom", e)
                    } finally {
                        isZoomed = false
                    }
                }
                zoomRevertRunnable = revertRunnable
                mainHandler.postDelayed(revertRunnable, AUTO_ZOOM_HOLD_MS)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to apply auto-zoom", e)
                isZoomed = false
            }
        }
    }

    private fun sendAnimalAlerts(encounters: List<AssessedEncounter>) {
        // Speech does not block notifications, inference, or history logging.
        if (running) {
            voiceAlerts?.offer(
                spokenLabelHistory.forSpeech(encounters)
            )
        }
        for (encounter in encounters) {
            if (!running) return
            if (!encounter.shouldAlert) continue
            val observation = encounter.observation
            val detection = observation.detection
            val assessment = encounter.assessment
            Log.i(TAG, "Encounter #${observation.trackId}: ${detection.label}, visual attention ${assessment.level} (${assessment.score}/100), escalation=${encounter.escalation}")
            showAnimalNotification(
                label = detection.label,
                confidence = detection.confidence,
                trackId = observation.trackId,
                assessment = assessment
            )
        }
    }

    private fun showAnimalNotification(
        label: String,
        confidence: Float,
        trackId: Long,
        assessment: HazardAssessment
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
            "deer" -> "Deer"
            "dog" -> "Dog"
            "person" -> "Person"
            else -> label
        }

        val notification = NotificationCompat.Builder(
            this,
            ALERT_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("WildGuard - ${assessment.level.displayName}")
            .setContentText(
                "$animalName detected - ${assessment.score}/100 visual score"
            )
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(
                        "Detected: $animalName\n" +
                                "Visual attention: ${assessment.level.displayName} (${assessment.score}/100)\n" +
                                "${assessment.reason}\n" +
                                "Model confidence: ${(confidence * 100).toInt()}%\n" +
                                "Experimental score, not distance or collision probability."
                    )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .build()

        try {

            NotificationManagerCompat.from(this).notify(
                5000 + (trackId % 1_000_000L).toInt(),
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

        val voiceEnabled = voiceAlerts?.enabled == true
        val stopAction = PendingIntent.getService(
            this, 102,
            Intent(this, WildGuardCameraService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val voiceToggle = PendingIntent.getService(
            this,
            101,
            Intent(this, WildGuardCameraService::class.java).setAction(ACTION_TOGGLE_VOICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("WildGuard · " + if (running) health() else "Starting camera")
            .setContentText(
                (if (voiceEnabled) "Voice enabled" else "Voice muted") +
                    (if (locationActive) " · Location logging enabled" else " · Location off")
            )
            .setContentIntent(pendingIntent)
            .addAction(
                if (voiceEnabled) android.R.drawable.ic_lock_silent_mode else android.R.drawable.ic_lock_silent_mode_off,
                if (voiceEnabled) "Mute voice" else "Unmute voice",
                voiceToggle
            )
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop monitoring", stopAction)
            .setOnlyAlertOnce(true)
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
        healthHandler.removeCallbacks(healthCheck)
        zoomRevertRunnable?.let { mainHandler.removeCallbacks(it) }
        zoomRevertRunnable = null
        try {
            camera?.cameraControl?.setZoomRatio(1.0f)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to reset camera zoom", e)
        }
        camera = null
        isZoomed = false
        sessionOpen = false
        loggingLocation = false

        locationProvider?.stop()
        locationActive = false
        locationForeground = false
        voiceAlerts?.close()
        voiceAlerts = null

        if (!running && detector == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        running = false
        performanceMonitor.finish(applicationContext)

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

        snapshotExecutor.shutdown()
        cameraExecutor?.shutdown()
        cameraExecutor = null

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()

        Log.i(TAG, "Driving monitoring stopped")
    }

    override fun onDestroy() {
        performanceMonitor.finish(applicationContext)
        healthHandler.removeCallbacks(healthCheck)
        getSharedPreferences("wildguard_voice", MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(voicePreferenceListener)

        running = false
        locationProvider?.stop()
        locationProvider = null
        locationActive = false
        locationForeground = false
        voiceAlerts?.close()
        voiceAlerts = null

        try {
            imageAnalysis?.clearAnalyzer()
            cameraProvider?.unbindAll()
        } catch (e: Exception) {
            Log.e(TAG, "Cleanup error", e)
        }

        detector?.close()
        detector = null

        snapshotExecutor.shutdown()
        cameraExecutor?.shutdownNow()

        sessionOpen = false
        loggingLocation = false
        super.onDestroy()

        Log.i(TAG, "Driving service destroyed")
    }
}
