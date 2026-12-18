package com.example.ecosnap.ml

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil

class TFLiteWasteClassifier(private val context: Context) {

    data class ClassificationOutput(
        val label: String,
        val confidence: Float,
        val allScores: Map<String, Float>
    )

    data class WarmupResult(
        val success: Boolean,
        val message: String,
        val latencyMs: Long = 0L
    )

    private var interpreter: Interpreter? = null
    private var labels: List<String> = emptyList()
    var loadError: String? = null
        private set

    init {
        initialize()
    }

    @Synchronized
    private fun initialize() {
        try {
            labels = context.assets.open(LABELS_FILE)
                .bufferedReader()
                .readLines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            val modelBuffer = FileUtil.loadMappedFile(context, MODEL_FILE)
            val options = Interpreter.Options().apply {
                setNumThreads(4)
            }
            interpreter = Interpreter(modelBuffer, options)
            loadError = null
        } catch (e: Exception) {
            interpreter = null
            loadError = e.message ?: "Unable to load $MODEL_FILE from assets"
            Log.w(TAG, "TFLite model initialization deferred: $loadError")
        }
    }

    fun isModelLoaded(): Boolean = interpreter != null && labels.isNotEmpty()

    fun getLabelCount(): Int = labels.size

    @Synchronized
    fun classify(bitmap224: Bitmap): ClassificationOutput? {
        val tflite = interpreter ?: return null
        if (labels.isEmpty()) return null

        val inputBuffer = ImageProcessor.bitmapToNormalizedFloatBuffer(bitmap224)
        val outputTensor = tflite.getOutputTensor(0)
        val outputShape = outputTensor.shape() // Expected: [1, numClasses]
        val numClasses = outputShape.lastOrNull() ?: labels.size

        val probabilities = FloatArray(numClasses)
        when (outputTensor.dataType()) {
            DataType.FLOAT32 -> {
                val outputArray = Array(1) { FloatArray(numClasses) }
                tflite.run(inputBuffer, outputArray)
                outputArray[0].copyInto(probabilities)
            }
            DataType.UINT8 -> {
                val quantParams = outputTensor.quantizationParams()
                val outputArray = Array(1) { ByteArray(numClasses) }
                tflite.run(inputBuffer, outputArray)
                for (i in 0 until numClasses) {
                    val unsigned = outputArray[0][i].toInt() and 0xFF
                    probabilities[i] = (unsigned - quantParams.zeroPoint) * quantParams.scale
                }
            }
            else -> {
                val outputArray = Array(1) { FloatArray(numClasses) }
                tflite.run(inputBuffer, outputArray)
                outputArray[0].copyInto(probabilities)
            }
        }

        return selectTopPrediction(probabilities, labels)
    }

    fun runWarmupInference(): WarmupResult {
        if (!isModelLoaded()) {
            return WarmupResult(
                success = false,
                message = "Model missing ($MODEL_FILE): ${loadError ?: "Run train_ecosnap_tflite.py & copy to assets/"}"
            )
        }
        return try {
            val start = System.currentTimeMillis()
            val dummy = Bitmap.createBitmap(
                ImageProcessor.MODEL_INPUT_SIZE,
                ImageProcessor.MODEL_INPUT_SIZE,
                Bitmap.Config.ARGB_8888
            )
            val result = classify(dummy)
            dummy.recycle()
            val elapsed = System.currentTimeMillis() - start
            if (result != null) {
                WarmupResult(
                    success = true,
                    message = "Warm-up 224x224 OK (${labels.size} classes, ${elapsed}ms)",
                    latencyMs = elapsed
                )
            } else {
                WarmupResult(success = false, message = "Warm-up returned null output")
            }
        } catch (e: Exception) {
            WarmupResult(success = false, message = "Warm-up error: ${e.message}")
        }
    }

    fun close() {
        interpreter?.close()
        interpreter = null
    }

    companion object {
        private const val TAG = "TFLiteWasteClassifier"
        const val MODEL_FILE = "ecosnap_waste_model.tflite"
        const val LABELS_FILE = "labels.txt"

        fun selectTopPrediction(
            probabilities: FloatArray,
            labels: List<String>
        ): ClassificationOutput {
            val limit = minOf(probabilities.size, labels.size)
            require(limit > 0) { "Probabilities and labels must be non-empty" }
            val scoreMap = LinkedHashMap<String, Float>()
            var bestIdx = 0
            var bestScore = Float.NEGATIVE_INFINITY
            for (i in 0 until limit) {
                val score = probabilities[i].coerceIn(0f, 1f)
                scoreMap[labels[i]] = score
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
            return ClassificationOutput(
                label = labels[bestIdx],
                confidence = bestScore.coerceIn(0f, 1f),
                allScores = scoreMap
            )
        }
    }
}
