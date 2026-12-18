package com.example.ecosnap

import com.example.ecosnap.ml.TFLiteWasteClassifier
import com.example.ecosnap.ml.WasteAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TFLiteInferenceTest {

    @Test
    fun tfliteModelAnd8LabelsExistAndSoftmaxSelectionWorks() {
        val assetsDir = listOf(
            File("app/src/main/assets"),
            File("src/main/assets")
        ).firstOrNull { it.exists() }
            ?: error("Could not locate app/src/main/assets directory")

        val tfliteFile = File(assetsDir, TFLiteWasteClassifier.MODEL_FILE)
        val labelsFile = File(assetsDir, TFLiteWasteClassifier.LABELS_FILE)

        assertTrue("Expected trained model at ${tfliteFile.path}", tfliteFile.exists())
        assertTrue("Expected non-empty .tflite binary", tfliteFile.length() > 100_000L)

        // FlatBuffer TFL3 identifier sits at byte offset 4..7
        val header = tfliteFile.inputStream().use { stream ->
            ByteArray(8).also { stream.read(it) }
        }
        val magic = String(header, 4, 4)
        assertEquals("TFL3", magic)

        val labels = labelsFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        assertEquals(8, labels.size)

        val probs = floatArrayOf(0.02f, 0.03f, 0.05f, 0.01f, 0.04f, 0.02f, 0.03f, 0.80f)
        val prediction = TFLiteWasteClassifier.selectTopPrediction(probs, labels)
        assertEquals("Plastic", prediction.label)
        assertEquals(0.80f, prediction.confidence, 0.0001f)
        assertTrue(prediction.confidence >= WasteAnalyzer.LOW_CONFIDENCE_THRESHOLD)
    }
}
