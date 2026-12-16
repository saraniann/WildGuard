
package com.wildguard.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.Paint as AndroidPaint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

import com.wildguard.app.ai.Detection
import com.wildguard.app.ai.WildGuardDetector
import com.wildguard.app.video.createWildGuardPlayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

import kotlin.math.min

private const val TAG = "WildGuardVideo"

@OptIn(UnstableApi::class)
@Composable
fun VideoAnalysisScreen() {

    val context = LocalContext.current

    // ==========================================
    // VIDEO STATES
    // ==========================================

    var selectedVideo by remember {
        mutableStateOf<Uri?>(null)
    }

    var playbackError by remember {
        mutableStateOf<String?>(null)
    }

    var playbackStatus by remember {
        mutableStateOf("Waiting for video")
    }

    // ==========================================
    // AI MODEL STATES
    // ==========================================

    var detector by remember {
        mutableStateOf<WildGuardDetector?>(null)
    }

    var modelStatus by remember {
        mutableStateOf("Loading AI model...")
    }

    var modelError by remember {
        mutableStateOf<String?>(null)
    }

    // ==========================================
    // IMAGE DETECTION STATES
    // ==========================================

    var selectedImageUri by remember {
        mutableStateOf<Uri?>(null)
    }

    var selectedBitmap by remember {
        mutableStateOf<Bitmap?>(null)
    }

    var imageDetections by remember {
        mutableStateOf<List<Detection>>(emptyList())
    }

    var imageStatus by remember {
        mutableStateOf("Select an image to begin")
    }

    var isAnalyzing by remember {
        mutableStateOf(false)
    }

    // ==========================================
    // VIDEO DETECTION STATES
    // ==========================================

    var videoFrameBitmap by remember {
        mutableStateOf<Bitmap?>(null)
    }

    var videoDetections by remember {
        mutableStateOf<List<Detection>>(emptyList())
    }

    var videoAnalysisStatus by remember {
        mutableStateOf("Select a video to begin")
    }

    var videoFramesAnalyzed by remember {
        mutableIntStateOf(0)
    }

    // ==========================================
    // CREATE VIDEO PLAYER
    // ==========================================

    val exoPlayer = remember(context) {
        createWildGuardPlayer(context)
    }

    // ==========================================
    // LOAD YOLO MODEL
    // ==========================================

    LaunchedEffect(context) {

        modelStatus = "Loading AI model..."

        try {

            val loadedDetector = withContext(Dispatchers.IO) {
                WildGuardDetector(context.applicationContext)
            }

            detector = loadedDetector
            modelStatus = "YOLO model loaded successfully"

            Log.i(TAG, "YOLO model loaded successfully")

        } catch (error: Exception) {

            modelError = error.localizedMessage
                ?: "Unable to load YOLO model"

            modelStatus = "AI model loading failed"

            Log.e(TAG, "YOLO model loading failed", error)
        }
    }

    // ==========================================
    // RELEASE DETECTOR
    // ==========================================

    val currentDetector by rememberUpdatedState(detector)

    DisposableEffect(Unit) {

        onDispose {
            currentDetector?.close()
        }
    }

    // ==========================================
    // MONITOR VIDEO PLAYBACK
    // ==========================================

    DisposableEffect(exoPlayer) {

        val listener = object : Player.Listener {

            override fun onPlaybackStateChanged(state: Int) {

                playbackStatus = when (state) {

                    Player.STATE_IDLE -> "Idle"

                    Player.STATE_BUFFERING -> "Buffering"

                    Player.STATE_READY -> "Ready to play"

                    Player.STATE_ENDED -> "Playback completed"

                    else -> "Unknown"
                }
            }

            override fun onPlayerError(error: PlaybackException) {

                playbackError =
                    "${error.errorCodeName}: ${error.localizedMessage ?: "Unknown playback error"}"

                Log.e(TAG, "Video playback error", error)
            }
        }

        exoPlayer.addListener(listener)

        onDispose {
            exoPlayer.removeListener(listener)
        }
    }

    // ==========================================
    // IMAGE PICKER
    // ==========================================

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->

        if (uri != null) {

            selectedImageUri = uri
            selectedBitmap = null
            imageDetections = emptyList()

            imageStatus = "Preparing image..."
        }
    }

    // ==========================================
    // VIDEO PICKER
    // ==========================================

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->

        if (uri != null) {

            selectedVideo = uri

            playbackError = null
            playbackStatus = "Preparing video"

            videoFrameBitmap = null
            videoDetections = emptyList()
            videoFramesAnalyzed = 0

            videoAnalysisStatus = "Preparing video for AI analysis..."

        }
    }

    // ==========================================
    // IMAGE DETECTION
    // ==========================================

    LaunchedEffect(selectedImageUri, detector) {

        val uri = selectedImageUri
        val activeDetector = detector

        if (uri != null && activeDetector != null) {

            isAnalyzing = true
            imageStatus = "Running YOLO detection..."

            try {

                val bitmap = withContext(Dispatchers.IO) {

                    context.contentResolver
                        .openInputStream(uri)
                        .use { stream ->

                            requireNotNull(stream) {
                                "Unable to open selected image"
                            }

                            BitmapFactory.decodeStream(stream)
                                ?: throw IllegalArgumentException(
                                    "Unable to decode image"
                                )
                        }
                }

                val detections = withContext(Dispatchers.Default) {

                    activeDetector.detect(bitmap)
                }

                selectedBitmap = bitmap
                imageDetections = detections

                imageStatus = if (detections.isEmpty()) {

                    "No objects detected"

                } else {

                    "${detections.size} detection(s) found"
                }

            } catch (error: Exception) {

                imageStatus = "Image analysis failed: ${
                    error.localizedMessage ?: "Unknown error"
                }"

                Log.e(TAG, "Image detection failed", error)

            } finally {

                isAnalyzing = false
            }

        } else if (uri != null && activeDetector == null) {

            imageStatus = "Waiting for AI model..."
        }
    }

    // ==========================================
    // LOAD SELECTED VIDEO
    // ==========================================

    LaunchedEffect(selectedVideo) {

        selectedVideo?.let { uri ->

            exoPlayer.stop()

            exoPlayer.setMediaItem(
                MediaItem.fromUri(uri)
            )

            exoPlayer.prepare()

            exoPlayer.playWhenReady = false
        }
    }

    // ==========================================
    // VIDEO FRAME DETECTION ENGINE
    // ==========================================

    LaunchedEffect(selectedVideo, detector) {

        val uri = selectedVideo
            ?: return@LaunchedEffect

        val activeDetector = detector
            ?: return@LaunchedEffect

        val retriever = MediaMetadataRetriever()

        try {

            // Open selected video

            withContext(Dispatchers.IO) {

                retriever.setDataSource(context, uri)
            }

            videoAnalysisStatus = "Ready for video analysis. Press Play."

            Log.i(TAG, "Video frame analysis initialized")

            // Continuously analyse frames while video is playing

            while (isActive) {

                if (exoPlayer.isPlaying) {

                    val timestampUs =
                        exoPlayer.currentPosition * 1000L

                    // Extract frame from current video position

                    val frame = withContext(Dispatchers.IO) {

                        retriever.getFrameAtTime(
                            timestampUs,
                            MediaMetadataRetriever.OPTION_CLOSEST
                        )
                    }

                    if (frame != null) {

                        videoAnalysisStatus = "Detecting wildlife..."

                        // Run YOLO inference

                        val detections = withContext(Dispatchers.Default) {

                            activeDetector.detect(frame)
                        }

                        // Update video detection results

                        videoFrameBitmap = frame

                        videoDetections = detections

                        videoFramesAnalyzed++

                        videoAnalysisStatus = if (detections.isEmpty()) {

                            "No supported objects detected in current frame"

                        } else {

                            "${detections.size} object(s) detected"
                        }

                        Log.d(
                            TAG,
                            "Frame $videoFramesAnalyzed: ${detections.size} detections"
                        )

                    } else {

                        Log.w(TAG, "Unable to extract current video frame")
                    }

                    // Sampling interval: approximately 700 ms

                    delay(700)

                } else {

                    delay(200)
                }
            }

        } catch (error: Exception) {

            videoAnalysisStatus =
                "Video analysis failed: ${
                    error.localizedMessage ?: "Unknown error"
                }"

            Log.e(TAG, "Video detection failed", error)

        } finally {

            withContext(Dispatchers.IO) {

                retriever.release()
            }

            Log.i(TAG, "Video frame retriever released")
        }
    }

    // ==========================================
    // RELEASE VIDEO PLAYER
    // ==========================================

    DisposableEffect(exoPlayer) {

        onDispose {

            exoPlayer.release()
        }
    }

    // ==========================================
    // MAIN UI
    // ==========================================

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),

        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {

        // HEADING

        Text(
            text = "Video Analysis",
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = "Analyze road footage and wildlife images using AI detection.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // ======================================
        // AI MODEL STATUS
        // ======================================

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {

            Column(
                modifier = Modifier.padding(16.dp),

                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {

                Text(
                    text = "AI Detection Model",
                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    text = modelStatus,

                    color = if (detector != null) {

                        Color(0xFF17A673)

                    } else if (modelError != null) {

                        MaterialTheme.colorScheme.error

                    } else {

                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )

                modelError?.let {

                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (detector != null) {

                    Text(
                        text = "Classes: Cow, Monkey, Tapir, Dog, Person, Deer",

                        style = MaterialTheme.typography.bodySmall,

                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // ======================================
        // IMAGE DETECTION
        // ======================================

        Text(
            text = "Image Detection",
            style = MaterialTheme.typography.titleLarge
        )

        Text(
            text = "Select an image to detect wildlife using your trained YOLO model.",

            style = MaterialTheme.typography.bodyMedium,

            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Button(
            onClick = {
                imagePicker.launch(arrayOf("image/*"))
            },

            enabled = detector != null && !isAnalyzing,

            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),

            shape = RoundedCornerShape(16.dp)
        ) {

            Text("Select Wildlife Image")
        }

        // IMAGE PREVIEW

        if (selectedBitmap != null) {

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp)
            ) {

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .background(Color.Black),

                    contentAlignment = Alignment.Center
                ) {

                    Image(
                        bitmap = selectedBitmap!!.asImageBitmap(),

                        contentDescription = "Selected wildlife image",

                        modifier = Modifier.fillMaxSize(),

                        contentScale = ContentScale.Fit
                    )

                    Canvas(
                        modifier = Modifier.fillMaxSize()
                    ) {

                        val bitmap = selectedBitmap
                            ?: return@Canvas

                        val scale = min(
                            size.width / bitmap.width,
                            size.height / bitmap.height
                        )

                        val offsetX =
                            (size.width - bitmap.width * scale) / 2f

                        val offsetY =
                            (size.height - bitmap.height * scale) / 2f

                        val labelPaint = AndroidPaint(
                            AndroidPaint.ANTI_ALIAS_FLAG
                        ).apply {

                            color = android.graphics.Color.WHITE

                            textSize = 14.dp.toPx()

                            typeface = Typeface.create(
                                Typeface.DEFAULT,
                                Typeface.BOLD
                            )
                        }

                        val backgroundPaint = AndroidPaint(
                            AndroidPaint.ANTI_ALIAS_FLAG
                        ).apply {

                            color = android.graphics.Color.rgb(
                                23, 166, 115
                            )
                        }

                        imageDetections.forEach { detection ->

                            val left =
                                offsetX + detection.left * scale

                            val top =
                                offsetY + detection.top * scale

                            val right =
                                offsetX + detection.right * scale

                            val bottom =
                                offsetY + detection.bottom * scale

                            drawRect(
                                color = Color(0xFF3DDC97),

                                topLeft = androidx.compose.ui.geometry.Offset(
                                    left,
                                    top
                                ),

                                size = androidx.compose.ui.geometry.Size(
                                    right - left,
                                    bottom - top
                                ),

                                style = Stroke(width = 3.dp.toPx())
                            )

                            val label =
                                "${detection.label} ${(detection.confidence * 100).toInt()}%"

                            val padding = 6.dp.toPx()

                            val labelHeight = 22.dp.toPx()

                            val textWidth =
                                labelPaint.measureText(label)

                            val labelLeft = left.coerceIn(
                                0f,
                                (size.width - textWidth - padding * 2)
                                    .coerceAtLeast(0f)
                            )

                            val labelTop = (top - labelHeight)
                                .coerceAtLeast(offsetY)

                            drawContext.canvas.nativeCanvas.drawRoundRect(

                                RectF(
                                    labelLeft,
                                    labelTop,
                                    labelLeft + textWidth + padding * 2,
                                    labelTop + labelHeight
                                ),

                                6.dp.toPx(),
                                6.dp.toPx(),

                                backgroundPaint
                            )

                            val baseline = labelTop +
                                    labelHeight / 2 -
                                    (labelPaint.ascent() +
                                            labelPaint.descent()) / 2

                            drawContext.canvas.nativeCanvas.drawText(
                                label,
                                labelLeft + padding,
                                baseline,
                                labelPaint
                            )
                        }
                    }
                }
            }
        }

        // IMAGE RESULTS

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {

            Column(
                modifier = Modifier.padding(16.dp),

                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                Text(
                    text = "Detection Results",
                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    text = imageStatus,

                    color = if (imageStatus.contains("failed")) {

                        MaterialTheme.colorScheme.error

                    } else {

                        MaterialTheme.colorScheme.primary
                    }
                )

                if (isAnalyzing) {

                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                HorizontalDivider()

                ResultRow(
                    label = "Objects detected",
                    value = imageDetections.size.toString()
                )

                ResultRow(
                    label = "Image dimensions",

                    value = selectedBitmap?.let {

                        "${it.width} × ${it.height}"

                    } ?: "-"
                )

                imageDetections.forEach { detection ->

                    Row(
                        modifier = Modifier.fillMaxWidth(),

                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {

                        Text(
                            text = detection.label,
                            style = MaterialTheme.typography.bodyMedium
                        )

                        Text(
                            text = "${(detection.confidence * 100).toInt()}%",

                            color = MaterialTheme.colorScheme.primary,

                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
            }
        }

        HorizontalDivider()

        // ======================================
        // VIDEO ANALYSIS
        // ======================================

        Text(
            text = "Video Analysis",
            style = MaterialTheme.typography.titleLarge
        )

        Button(
            onClick = {
                videoPicker.launch(arrayOf("video/*"))
            },

            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),

            shape = RoundedCornerShape(16.dp)
        ) {

            Text("Select Road Video")
        }

        // VIDEO PLAYER

        Card(
            modifier = Modifier.fillMaxWidth(),

            shape = RoundedCornerShape(20.dp),

            colors = CardDefaults.cardColors(
                containerColor = Color(0xFF14221C)
            )
        ) {

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),

                contentAlignment = Alignment.Center
            ) {

                if (selectedVideo != null) {

                    AndroidView(
                        factory = { viewContext ->

                            PlayerView(viewContext).apply {

                                player = exoPlayer

                                useController = true

                                resizeMode =
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT

                                setShowBuffering(
                                    PlayerView.SHOW_BUFFERING_WHEN_PLAYING
                                )
                            }
                        },

                        update = { playerView ->

                            playerView.player = exoPlayer
                        },

                        modifier = Modifier.fillMaxSize()
                    )

                } else {

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,

                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {

                        Text(
                            text = "VIDEO PREVIEW",

                            color = Color.White,

                            style = MaterialTheme.typography.titleMedium
                        )

                        Text(
                            text = "Select a video to begin",

                            color = Color.LightGray,

                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        // ======================================
        // VIDEO AI DETECTION RESULTS
        // ======================================

        Card(
            modifier = Modifier.fillMaxWidth(),

            shape = RoundedCornerShape(16.dp)
        ) {

            Column(
                modifier = Modifier.padding(16.dp),

                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                Text(
                    text = "Video AI Detection",

                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    text = videoAnalysisStatus,

                    color = MaterialTheme.colorScheme.primary
                )

                // ANALYSED FRAME PREVIEW

                if (videoFrameBitmap != null) {

                    val bitmap = videoFrameBitmap!!

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .background(Color.Black),

                        contentAlignment = Alignment.Center
                    ) {

                        Image(
                            bitmap = bitmap.asImageBitmap(),

                            contentDescription = "Analysed video frame",

                            modifier = Modifier.fillMaxSize(),

                            contentScale = ContentScale.Fit
                        )

                        // DRAW BOUNDING BOXES

                        Canvas(
                            modifier = Modifier.fillMaxSize()
                        ) {

                            val scale = min(
                                size.width / bitmap.width,
                                size.height / bitmap.height
                            )

                            val offsetX =
                                (size.width - bitmap.width * scale) / 2f

                            val offsetY =
                                (size.height - bitmap.height * scale) / 2f

                            val labelPaint = AndroidPaint(
                                AndroidPaint.ANTI_ALIAS_FLAG
                            ).apply {

                                color = android.graphics.Color.WHITE

                                textSize = 13.dp.toPx()

                                typeface = Typeface.create(
                                    Typeface.DEFAULT,
                                    Typeface.BOLD
                                )
                            }

                            val backgroundPaint = AndroidPaint(
                                AndroidPaint.ANTI_ALIAS_FLAG
                            ).apply {

                                color = android.graphics.Color.rgb(
                                    23, 166, 115
                                )
                            }

                            videoDetections.forEach { detection ->

                                val left =
                                    offsetX + detection.left * scale

                                val top =
                                    offsetY + detection.top * scale

                                val right =
                                    offsetX + detection.right * scale

                                val bottom =
                                    offsetY + detection.bottom * scale

                                // Bounding box

                                drawRect(
                                    color = Color(0xFF3DDC97),

                                    topLeft = androidx.compose.ui.geometry.Offset(
                                        left,
                                        top
                                    ),

                                    size = androidx.compose.ui.geometry.Size(
                                        right - left,
                                        bottom - top
                                    ),

                                    style = Stroke(width = 3.dp.toPx())
                                )

                                // Label

                                val label =
                                    "${detection.label} ${(detection.confidence * 100).toInt()}%"

                                val padding = 5.dp.toPx()

                                val labelHeight = 21.dp.toPx()

                                val textWidth =
                                    labelPaint.measureText(label)

                                val labelLeft = left.coerceIn(
                                    0f,
                                    (size.width - textWidth - padding * 2)
                                        .coerceAtLeast(0f)
                                )

                                val labelTop = (top - labelHeight)
                                    .coerceAtLeast(offsetY)

                                drawContext.canvas.nativeCanvas.drawRoundRect(

                                    RectF(
                                        labelLeft,
                                        labelTop,
                                        labelLeft + textWidth + padding * 2,
                                        labelTop + labelHeight
                                    ),

                                    5.dp.toPx(),
                                    5.dp.toPx(),

                                    backgroundPaint
                                )

                                val baseline = labelTop +
                                        labelHeight / 2 -
                                        (labelPaint.ascent() +
                                                labelPaint.descent()) / 2

                                drawContext.canvas.nativeCanvas.drawText(
                                    label,
                                    labelLeft + padding,
                                    baseline,
                                    labelPaint
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                // VIDEO STATISTICS

                ResultRow(
                    label = "Frames analysed",
                    value = videoFramesAnalyzed.toString()
                )

                ResultRow(
                    label = "Objects detected",
                    value = videoDetections.size.toString()
                )

                // DETECTED ANIMALS

                videoDetections.forEach { detection ->

                    Row(
                        modifier = Modifier.fillMaxWidth(),

                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {

                        Text(
                            text = detection.label,

                            style = MaterialTheme.typography.bodyMedium
                        )

                        Text(
                            text = "${(detection.confidence * 100).toInt()}%",

                            color = MaterialTheme.colorScheme.primary,

                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
            }
        }

        // ======================================
        // VIDEO INFORMATION
        // ======================================

        Card(
            modifier = Modifier.fillMaxWidth(),

            shape = RoundedCornerShape(16.dp)
        ) {

            Column(
                modifier = Modifier.padding(16.dp),

                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {

                Text(
                    text = "Selected Video",

                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    text = if (selectedVideo != null) {

                        "Video successfully selected"

                    } else {

                        "No video selected"
                    },

                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = "Playback: $playbackStatus",

                    color = MaterialTheme.colorScheme.primary,

                    style = MaterialTheme.typography.bodySmall
                )

                playbackError?.let {

                    Text(
                        text = "Playback error: $it",

                        color = MaterialTheme.colorScheme.error,

                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // ======================================
        // SAFETY DISCLAIMER
        // ======================================

        Text(
            text = "WildGuard is a supplementary driver-awareness system. It cannot guarantee collision prevention.",

            style = MaterialTheme.typography.bodySmall,

            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ==========================================
// RESULT ROW COMPONENT
// ==========================================

@Composable
private fun ResultRow(
    label: String,
    value: String
) {

    Row(
        modifier = Modifier.fillMaxWidth(),

        horizontalArrangement = Arrangement.SpaceBetween
    ) {

        Text(
            text = label,

            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text(
            text = value,

            style = MaterialTheme.typography.titleSmall
        )
    }
}
