
package com.wildguard.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import org.tensorflow.lite.Interpreter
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
        private const val MODEL_NAME = "best.tflite"
        private const val INPUT_SIZE = 640
        private const val NUM_CLASSES = 5
        private const val NUM_CANDIDATES = 8400
        private const val CONFIDENCE_THRESHOLD = 0.40f
        private const val SPECIFIC_CLASS_THRESHOLD = 0.70f
        private const val IOU_THRESHOLD = 0.45f

        private val CLASS_NAMES = listOf(
            "Cow", "Monkey", "Tapir", "Dog", "Person"
        )
    }

    private val appContext = context.applicationContext
    private val interpreter: Interpreter

    @Volatile
    private var closed = false

    init {
        Log.i(TAG, "Starting YOLO model loading...")

        val modelBytes = appContext.assets
            .open(MODEL_NAME)
            .use { it.readBytes() }

        val modelBuffer = ByteBuffer
            .allocateDirect(modelBytes.size)
            .order(ByteOrder.nativeOrder())

        modelBuffer.put(modelBytes)
        modelBuffer.rewind()

        interpreter = Interpreter(
            modelBuffer,
            Interpreter.Options().apply {
                setNumThreads(4)
            }
        )

        val input = interpreter.getInputTensor(0)
        val output = interpreter.getOutputTensor(0)

        require(input.shape().contentEquals(intArrayOf(1, 3, 640, 640))) {
            "Unexpected input shape: ${input.shape().contentToString()}"
        }

        require(output.shape().contentEquals(intArrayOf(1, 9, 8400))) {
            "Unexpected output shape: ${output.shape().contentToString()}"
        }

        Log.i(TAG, "YOLO model loaded successfully")
        Log.i(TAG, "Input: ${input.shape().contentToString()}")
        Log.i(TAG, "Output: ${output.shape().contentToString()}")
    }

    @Synchronized
    fun detect(bitmap: Bitmap): List<Detection> {

        check(!closed) {
            "YOLO interpreter has already been closed"
        }

        require(!bitmap.isRecycled)

        val originalWidth = bitmap.width
        val originalHeight = bitmap.height

        Log.i(TAG, "Starting inference...")
        Log.i(TAG, "Image: ${originalWidth}x${originalHeight}")

        // Letterbox preprocessing
        val scale = min(
            INPUT_SIZE.toFloat() / originalWidth,
            INPUT_SIZE.toFloat() / originalHeight
        )

        val resizedWidth = (originalWidth * scale).toInt()
        val resizedHeight = (originalHeight * scale).toInt()

        val padX = (INPUT_SIZE - resizedWidth) / 2f
        val padY = (INPUT_SIZE - resizedHeight) / 2f

        val resizedBitmap = Bitmap.createBitmap(
            INPUT_SIZE,
            INPUT_SIZE,
            Bitmap.Config.ARGB_8888
        )

        val canvas = Canvas(resizedBitmap)
        canvas.drawColor(Color.rgb(114, 114, 114))

        canvas.drawBitmap(
            bitmap,
            null,
            android.graphics.RectF(
                padX,
                padY,
                padX + resizedWidth,
                padY + resizedHeight
            ),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )

        // FLOAT32 NCHW input
        val inputBuffer = ByteBuffer
            .allocateDirect(3 * INPUT_SIZE * INPUT_SIZE * 4)
            .order(ByteOrder.nativeOrder())

        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)

        resizedBitmap.getPixels(
            pixels, 0, INPUT_SIZE,
            0, 0, INPUT_SIZE, INPUT_SIZE
        )

        resizedBitmap.recycle()

        for (channel in 0 until 3) {
            for (pixel in pixels) {
                val value = when (channel) {
                    0 -> Color.red(pixel)
                    1 -> Color.green(pixel)
                    else -> Color.blue(pixel)
                }

                inputBuffer.putFloat(value / 255f)
            }
        }

        inputBuffer.rewind()

        // Run inference
        val outputBuffer = ByteBuffer
            .allocateDirect(9 * NUM_CANDIDATES * 4)
            .order(ByteOrder.nativeOrder())

        interpreter.run(inputBuffer, outputBuffer)
        outputBuffer.rewind()

        val predictions = Array(9) {
            FloatArray(NUM_CANDIDATES)
        }

        for (channel in 0 until 9) {
            for (candidate in 0 until NUM_CANDIDATES) {
                predictions[channel][candidate] = outputBuffer.float
            }
        }

        // Inspect coordinate ranges
        var maxCoordinate = 0f

        for (channel in 0 until 4) {
            val values = predictions[channel]
            val validValues = values.filter { it.isFinite() }

            val minimum = validValues.minOrNull() ?: 0f
            val maximum = validValues.maxOrNull() ?: 0f

            maxCoordinate = max(
                maxCoordinate,
                validValues.maxOfOrNull { kotlin.math.abs(it) } ?: 0f
            )

            Log.i(
                TAG,
                "Coordinate channel $channel: min=$minimum max=$maximum"
            )
        }

        // Normalized coordinates require conversion to 640px.
        val coordinateScale = if (maxCoordinate <= 2f) {
            Log.i(TAG, "Normalized coordinates detected")
            INPUT_SIZE.toFloat()
        } else {
            Log.i(TAG, "Pixel coordinates detected")
            1f
        }

        Log.i(TAG, "Coordinate scale: $coordinateScale")

        // Check class confidence scores
        val classMax = FloatArray(NUM_CLASSES)
        val candidateCounts = IntArray(NUM_CLASSES)

        for (classIndex in 0 until NUM_CLASSES) {
            for (i in 0 until NUM_CANDIDATES) {

                val confidence = predictions[4 + classIndex][i]

                if (confidence.isFinite()) {
                    classMax[classIndex] = max(
                        classMax[classIndex],
                        confidence
                    )

                    if (confidence >= CONFIDENCE_THRESHOLD) {
                        candidateCounts[classIndex]++
                    }
                }
            }

            Log.i(
                TAG,
                "${CLASS_NAMES[classIndex]}: " +
                        "max=${classMax[classIndex]}, " +
                        "candidates=${candidateCounts[classIndex]}"
            )
        }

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
                !height.isFinite()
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

        Log.i(TAG, "Candidates before NMS: ${detections.size}")

        // Suppress overlaps before changing the displayed labels.
        // Keep original classId for compatibility with existing callers.
        val results = applyNms(detections).map { detection ->
            if (detection.confidence >= SPECIFIC_CLASS_THRESHOLD) {
                detection
            } else {
                detection.copy(label = "Unidentified object")
            }
        }

        Log.i(TAG, "Final detections: ${results.size}")

        results.forEach {
            Log.i(
                TAG,
                "${it.label}: ${(it.confidence * 100).toInt()}%"
            )
        }

        // SAVE FINAL DETECTIONS TO HISTORY
        if (results.isNotEmpty()) {
            try {
                DetectionHistoryStore.record(
                    appContext,
                    results
                )

                Log.i(TAG, "Detection history updated")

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
            interpreter.close()
            closed = true
            Log.i(TAG, "YOLO interpreter released")
        }
    }
}
