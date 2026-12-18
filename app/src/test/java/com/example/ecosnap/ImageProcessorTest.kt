package com.example.ecosnap

import com.example.ecosnap.ml.ImageProcessor
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteOrder

class ImageProcessorTest {

    @Test
    fun normalizedFloatBufferMatches224x224x3Float32TensorShape() {
        val size = ImageProcessor.MODEL_INPUT_SIZE
        assertEquals(224, size)

        val pixels = IntArray(size * size)
        // Pixel 0: pure red (255, 0, 0), Pixel 1: mid gray (128, 128, 128), Pixel 2: blue (0, 0, 255)
        pixels[0] = 0xFFFF0000.toInt()
        pixels[1] = 0xFF808080.toInt()
        pixels[2] = 0xFF0000FF.toInt()

        val buffer = ImageProcessor.packArgbPixelsToNormalizedFloatBuffer(pixels, size)
        assertEquals(ByteOrder.nativeOrder(), buffer.order())
        assertEquals(4 * 224 * 224 * 3, buffer.capacity())

        val floats = buffer.asFloatBuffer()
        // Pixel 0 -> [1.0, 0.0, 0.0]
        assertEquals(1.0f, floats.get(0), 0.0001f)
        assertEquals(0.0f, floats.get(1), 0.0001f)
        assertEquals(0.0f, floats.get(2), 0.0001f)
        // Pixel 1 -> [~0.502, ~0.502, ~0.502]
        assertEquals(128f / 255f, floats.get(3), 0.001f)
        assertEquals(128f / 255f, floats.get(4), 0.001f)
        assertEquals(128f / 255f, floats.get(5), 0.001f)
        // Pixel 2 -> [0.0, 0.0, 1.0]
        assertEquals(0.0f, floats.get(6), 0.0001f)
        assertEquals(0.0f, floats.get(7), 0.0001f)
        assertEquals(1.0f, floats.get(8), 0.0001f)
    }

    @Test
    fun tightForegroundCropIsolatesCenter78PercentBoundingBox() {
        val (offsetX, offsetY, edge) = ImageProcessor.computeTightCropBounds(1000, 1000, 0.78f)
        assertEquals(780, edge)
        assertEquals(110, offsetX)
        assertEquals(110, offsetY)

        val (rectX, rectY, rectEdge) = ImageProcessor.computeTightCropBounds(1600, 1000, 0.78f)
        assertEquals(780, rectEdge)
        assertEquals(410, rectX)
        assertEquals(110, rectY)
    }
}
