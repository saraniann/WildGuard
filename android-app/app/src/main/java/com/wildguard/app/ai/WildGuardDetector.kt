package com.wildguard.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

data class Detection(
    val classId: Int,
    val label: String,
    val confidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

class WildGuardDetector(context: Context) : AutoCloseable {

    companion object {
        private const val TAG = "WildGuardDetector"
        internal const val MODEL_NAME = "wildguard_v3.onnx"
        private const val INPUT_SIZE = 640
        private const val NUM_CANDIDATES = 8400
        private const val CONFIDENCE_THRESHOLD = 0.40f
        private const val SPECIFIC_CLASS_THRESHOLD = 0.52f
        private const val IOU_THRESHOLD = 0.45f

        val CLASS_NAMES = listOf(
            "Cow", "Monkey", "Tapir", "Dog", "Person",
            "Deer", "Elephant", "Monitor Lizard", "Cat"
        )
        private val NUM_CLASSES = CLASS_NAMES.size
        private val OUTPUT_CHANNELS = 4 + NUM_CLASSES
    }


    // Reusable per-detector preprocessing resources.
    // detect() is synchronized, so concurrent callers cannot
    // overwrite the same input buffer during inference.
    private class InferenceWorkspace {

        val pixelCount = INPUT_SIZE * INPUT_SIZE

        val bitmap = Bitmap.createBitmap(
            INPUT_SIZE,
            INPUT_SIZE,
            Bitmap.Config.ARGB_8888
        )

        val canvas = Canvas(bitmap)

        val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        val destination = android.graphics.RectF()

        val pixels = IntArray(pixelCount)

        val input = ByteBuffer
            .allocateDirect(3 * pixelCount * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

        val inputShape = longArrayOf(
            1L,
            3L,
            INPUT_SIZE.toLong(),
            INPUT_SIZE.toLong()
        )

        // Preserve the original pixel / 255f calculation.
        val normalized = FloatArray(256) { value ->
            value / 255f
        }
    }

    private var inferenceWorkspace: InferenceWorkspace? = null

    private val appContext = context.applicationContext
    private val environment = OrtEnvironment.getEnvironment()

    private val inferenceProfile = InferenceProfile.load(appContext)

    internal var activeBackend: String = "CPU"
        private set

    internal val requestedNnapi: Boolean
        get() = inferenceProfile.nnapi

    internal val configuredThreads: Int
        get() = inferenceProfile.threads

    internal val experimentalConfidence: Boolean
        get() = inferenceProfile.cautiousLabels
    private val session: OrtSession
    private val inputName: String

    @Volatile
    private var closed = false

    init {
        Log.i(TAG, "Starting YOLO model loading...")

        val modelBytes = appContext.assets
            .open(MODEL_NAME)
            .use { it.readBytes() }

        fun createConfiguredSession(
            useNnapi: Boolean
        ): OrtSession {
            return OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(inferenceProfile.threads)

                if (useNnapi) {
                    options.addNnapi()
                }

                environment.createSession(modelBytes, options)
            }
        }

        val requestNnapi = inferenceProfile.nnapi &&
            android.os.Build.VERSION.SDK_INT >= 29

        val createdSession = if (requestNnapi) {
            try {
                createConfiguredSession(true).also {
                    activeBackend = "NNAPI requested"
                    Log.i(TAG, "NNAPI session created")
                }
            } catch (e: Exception) {
                Log.w(TAG, "NNAPI unavailable. Using CPU.", e)
                activeBackend = "CPU fallback"
                createConfiguredSession(false)
            } catch (e: LinkageError) {
                Log.w(TAG, "NNAPI binding unavailable. Using CPU.", e)
                activeBackend = "CPU fallback"
                createConfiguredSession(false)
            }
        } else {
            activeBackend = if (inferenceProfile.nnapi) {
                "CPU fallback"
            } else {
                "CPU"
            }

            createConfiguredSession(false)
        }

        Log.i(
            TAG,
            "Inference configuration: backend=$activeBackend, " +
                "threads=${inferenceProfile.threads}, " +
                "cautiousLabels=${inferenceProfile.cautiousLabels}"
        )

        try {
            val modelInputName = createdSession.inputNames.single()
            val input = createdSession.inputInfo.getValue(modelInputName).info as TensorInfo
            val output = createdSession.outputInfo.values.single().info as TensorInfo

            require(input.type == OnnxJavaType.FLOAT &&
                input.shape.contentEquals(longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()))) {
                "Unexpected input tensor: ${input.type}, ${input.shape.contentToString()}"
            }
            require(output.type == OnnxJavaType.FLOAT &&
                output.shape.contentEquals(longArrayOf(1, OUTPUT_CHANNELS.toLong(), NUM_CANDIDATES.toLong()))) {
                "Unexpected output tensor: ${output.type}, ${output.shape.contentToString()}"
            }

            session = createdSession
            inputName = modelInputName
            Log.i(TAG, "WildGuard v3 ONNX model loaded: ${output.shape.contentToString()}")
        } catch (error: Throwable) {
            createdSession.close()
            throw error
        }
    }

    @Synchronized
    fun detect(bitmap: Bitmap, recordHistory: Boolean = true): List<Detection> {

        check(!closed) {
            "YOLO session has already been closed"
        }

        require(!bitmap.isRecycled)

        val originalWidth = bitmap.width
        val originalHeight = bitmap.height

        // Letterbox preprocessing
        val scale = min(
            INPUT_SIZE.toFloat() / originalWidth,
            INPUT_SIZE.toFloat() / originalHeight
        )

        val resizedWidth = (originalWidth * scale).toInt()
        val resizedHeight = (originalHeight * scale).toInt()

        val padX = (INPUT_SIZE - resizedWidth) / 2f
        val padY = (INPUT_SIZE - resizedHeight) / 2f

        val workspace = inferenceWorkspace
            ?: InferenceWorkspace().also {
                inferenceWorkspace = it
            }

        // Preserve the original letterbox geometry and padding.
        workspace.canvas.drawColor(Color.rgb(114, 114, 114))

        workspace.destination.set(
            padX,
            padY,
            padX + resizedWidth,
            padY + resizedHeight
        )

        workspace.canvas.drawBitmap(
            bitmap,
            null,
            workspace.destination,
            workspace.paint
        )

        val pixels = workspace.pixels

        workspace.bitmap.getPixels(
            pixels,
            0,
            INPUT_SIZE,
            0,
            0,
            INPUT_SIZE,
            INPUT_SIZE
        )

        // One pixel traversal, preserving the RGB NCHW layout.
        val inputBuffer = workspace.input
        val normalized = workspace.normalized
        val planeSize = workspace.pixelCount
        val blueOffset = planeSize * 2

        inputBuffer.clear()

        var index = 0

        while (index < planeSize) {
            val pixel = pixels[index]

            inputBuffer.put(
                index,
                normalized[(pixel ushr 16) and 255]
            )

            inputBuffer.put(
                planeSize + index,
                normalized[(pixel ushr 8) and 255]
            )

            inputBuffer.put(
                blueOffset + index,
                normalized[pixel and 255]
            )

            index++
        }

        inputBuffer.rewind()

        // The exported YOLO11 model has four box channels and one score per class.
        // The Java API copies the output to JVM arrays; close native resources after reading.
        val predictions = OnnxTensor.createTensor(
            environment,
            inputBuffer,
            workspace.inputShape
        ).use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { result ->
                val batch = result[0].value as Array<*>
                val channels = batch.single() as Array<*>
                require(channels.size == OUTPUT_CHANNELS)
                Array(OUTPUT_CHANNELS) { channel ->
                    (channels[channel] as FloatArray).also {
                        require(it.size == NUM_CANDIDATES)
                    }
                }
            }
        }

        // Retain compatibility with either normalized or pixel-space boxes.
        // WildGuard V3 uses a fixed 640 x 640 input.
        val maxCoordinate = (0 until 4).maxOf { channel ->
            predictions[channel].fold(0f) { largest, value ->
                if (value.isFinite()) max(largest, kotlin.math.abs(value)) else largest
            }
        }
        val coordinateScale = if (maxCoordinate <= 2f) INPUT_SIZE.toFloat() else 1f

        val detections = mutableListOf<Detection>()

        // Decode bounding boxes
        for (i in 0 until NUM_CANDIDATES) {

            var bestClass = -1
            var bestConfidence = 0f

            for (classIndex in 0 until NUM_CLASSES) {

                val confidence = predictions[4 + classIndex][i]

                if (confidence.isFinite() &&
                    confidence > bestConfidence
                ) {
                    bestConfidence = confidence
                    bestClass = classIndex
                }
            }

            if (bestClass == -1 ||
                bestConfidence < CONFIDENCE_THRESHOLD
            ) {
                continue
            }

            // Convert coordinates into 640px input space.
            val centerX = predictions[0][i] * coordinateScale
            val centerY = predictions[1][i] * coordinateScale
            val width = predictions[2][i] * coordinateScale
            val height = predictions[3][i] * coordinateScale

            if (!centerX.isFinite() ||
                !centerY.isFinite() ||
                !width.isFinite() ||
                !height.isFinite() || width <= 0f || height <= 0f
            ) {
                continue
            }

            // Reverse letterboxing
            val left = (
                    (centerX - width / 2f - padX) / scale
                    ).coerceIn(0f, originalWidth.toFloat())

            val top = (
                    (centerY - height / 2f - padY) / scale
                    ).coerceIn(0f, originalHeight.toFloat())

            val right = (
                    (centerX + width / 2f - padX) / scale
                    ).coerceIn(0f, originalWidth.toFloat())

            val bottom = (
                    (centerY + height / 2f - padY) / scale
                    ).coerceIn(0f, originalHeight.toFloat())

            if (right <= left || bottom <= top) {
                continue
            }

            detections.add(
                Detection(
                    classId = bestClass,
                    label = CLASS_NAMES[bestClass],
                    confidence = bestConfidence,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom
                )
            )
        }

        // Suppress overlaps before changing the displayed labels.
        // Keep original classId for compatibility with existing callers.
        val results = applyNms(detections).map { detection ->
            val namingThreshold = if (
                inferenceProfile.cautiousLabels &&
                detection.label.equals("Person", ignoreCase = true)
            ) {
                0.70f
            } else {
                SPECIFIC_CLASS_THRESHOLD
            }

            if (detection.confidence >= namingThreshold) {
                detection
            } else {
                // Retain the candidate rather than silently discarding it.
                detection.copy(label = "Unidentified object")
            }
        }

        // Preserve the existing detection history behavior.
        if (recordHistory && results.isNotEmpty()) {
            try {
                DetectionHistoryStore.record(
                    appContext,
                    results
                )


            } catch (e: Exception) {
                Log.e(TAG, "Failed to save detection history", e)
            }
        }

        return results
    }

    private fun applyNms(
        detections: List<Detection>
    ): List<Detection> {

        val results = mutableListOf<Detection>()

        for ((_, group) in detections.groupBy { it.classId }) {

            val sorted = group
                .sortedByDescending { it.confidence }
                .toMutableList()

            while (sorted.isNotEmpty()) {

                val best = sorted.removeAt(0)
                results.add(best)

                val iterator = sorted.iterator()

                while (iterator.hasNext()) {
                    if (calculateIoU(best, iterator.next()) > IOU_THRESHOLD) {
                        iterator.remove()
                    }
                }
            }
        }

        return results.sortedByDescending { it.confidence }
    }

    private fun calculateIoU(
        a: Detection,
        b: Detection
    ): Float {

        val intersectionLeft = max(a.left, b.left)
        val intersectionTop = max(a.top, b.top)
        val intersectionRight = min(a.right, b.right)
        val intersectionBottom = min(a.bottom, b.bottom)

        val intersectionWidth = max(
            0f, intersectionRight - intersectionLeft
        )

        val intersectionHeight = max(
            0f, intersectionBottom - intersectionTop
        )

        val intersectionArea =
            intersectionWidth * intersectionHeight

        val areaA =
            (a.right - a.left) * (a.bottom - a.top)

        val areaB =
            (b.right - b.left) * (b.bottom - b.top)

        val unionArea = areaA + areaB - intersectionArea

        return if (unionArea <= 0f) {
            0f
        } else {
            intersectionArea / unionArea
        }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            inferenceWorkspace?.bitmap?.recycle()
            inferenceWorkspace = null
            session.close()
            closed = true
            Log.i(TAG, "YOLO ONNX session released")
        }
    }
}
