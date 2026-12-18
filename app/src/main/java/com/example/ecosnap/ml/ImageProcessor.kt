package com.example.ecosnap.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

object ImageProcessor {

    const val MODEL_INPUT_SIZE = 224

    data class ProcessedImage(
        val savedImagePath: String,
        val uprightBitmap: Bitmap,
        val modelBitmap224: Bitmap,
        val metadataHints: List<String>
    )

    fun createCameraTempFile(context: Context): Pair<File, Uri> {
        val captureDir = File(context.cacheDir, "camera_captures").apply { mkdirs() }
        val tempFile = File(captureDir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            tempFile
        )
        return tempFile to uri
    }

    fun processAndPersistImage(context: Context, sourceUri: Uri): ProcessedImage {
        val metadataHints = extractMetadataHints(context, sourceUri)
        val orientation = readExifOrientation(context, sourceUri)

        val decoded = decodeSampledBitmap(context, sourceUri, maxDimension = 1280)
            ?: throw IllegalArgumentException("Unable to decode selected image.")

        val upright = applyExifTransform(decoded, orientation)
        if (upright !== decoded) {
            decoded.recycle()
        }

        val savedPath = saveCompressedDisplayCopy(context, upright)

        // Focus tightly on the centermost 78% foreground bounding box to strip outer background edges
        val foregroundCropped = tightForegroundCrop(upright, FOREGROUND_CROP_FRACTION)
        val foregroundForMlKit = applySubtleContrastSharpen(
            if (foregroundCropped.width > 640) {
                Bitmap.createScaledBitmap(foregroundCropped, 640, 640, true)
            } else {
                foregroundCropped
            }
        )
        val modelBitmap224 = applySubtleContrastSharpen(
            centerCropAndResize(foregroundCropped, MODEL_INPUT_SIZE)
        )

        if (foregroundCropped !== upright) {
            foregroundCropped.recycle()
        }
        if (upright !== foregroundForMlKit) {
            upright.recycle()
        }

        return ProcessedImage(
            savedImagePath = savedPath,
            uprightBitmap = foregroundForMlKit,
            modelBitmap224 = modelBitmap224,
            metadataHints = metadataHints
        )
    }

    /**
     * Crops the centermost square region (default 78% of the shortest edge) to isolate the
     * foreground waste item and physically remove desks, floorboards, and edge shadows.
     */
    fun tightForegroundCrop(
        source: Bitmap,
        cropFraction: Float = FOREGROUND_CROP_FRACTION
    ): Bitmap {
        val (offsetX, offsetY, cropEdge) = computeTightCropBounds(
            source.width,
            source.height,
            cropFraction
        )
        return Bitmap.createBitmap(source, offsetX, offsetY, cropEdge, cropEdge)
    }

    /**
     * Pure coordinate helper computing the centermost crop box (left, top, edgeLength).
     */
    fun computeTightCropBounds(
        width: Int,
        height: Int,
        cropFraction: Float = FOREGROUND_CROP_FRACTION
    ): Triple<Int, Int, Int> {
        val clampedFraction = cropFraction.coerceIn(0.5f, 1.0f)
        val cropEdge = (min(width, height) * clampedFraction).roundToInt().coerceAtLeast(1)
        val offsetX = ((width - cropEdge) / 2).coerceAtLeast(0)
        val offsetY = ((height - cropEdge) / 2).coerceAtLeast(0)
        return Triple(offsetX, offsetY, cropEdge)
    }

    /**
     * Applies a subtle contrast boost + 3x3 edge sharpen so object borders stay distinct
     * from underlying surfaces before ML Kit / TFLite classification.
     */
    fun applySubtleContrastSharpen(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height

        // Step 1: Subtle contrast enhancement (1.12x) via ColorMatrix
        val contrasted = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val contrast = 1.12f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val cm = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        Canvas(contrasted).drawBitmap(source, 0f, 0f, paint)

        // Step 2: Mild 3x3 sharpen kernel [0, -0.15, 0; -0.15, 1.6, -0.15; 0, -0.15, 0]
        val srcPixels = IntArray(width * height)
        val dstPixels = IntArray(width * height)
        contrasted.getPixels(srcPixels, 0, width, 0, 0, width, height)
        srcPixels.copyInto(dstPixels)

        for (y in 1 until height - 1) {
            val rowOffset = y * width
            for (x in 1 until width - 1) {
                val idx = rowOffset + x
                val c = srcPixels[idx]
                val up = srcPixels[idx - width]
                val down = srcPixels[idx + width]
                val left = srcPixels[idx - 1]
                val right = srcPixels[idx + 1]

                val r = sharpenChannel(
                    (c shr 16) and 0xFF,
                    (up shr 16) and 0xFF,
                    (down shr 16) and 0xFF,
                    (left shr 16) and 0xFF,
                    (right shr 16) and 0xFF
                )
                val g = sharpenChannel(
                    (c shr 8) and 0xFF,
                    (up shr 8) and 0xFF,
                    (down shr 8) and 0xFF,
                    (left shr 8) and 0xFF,
                    (right shr 8) and 0xFF
                )
                val b = sharpenChannel(
                    c and 0xFF,
                    up and 0xFF,
                    down and 0xFF,
                    left and 0xFF,
                    right and 0xFF
                )
                dstPixels[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        contrasted.setPixels(dstPixels, 0, width, 0, 0, width, height)
        return contrasted
    }

    private fun sharpenChannel(center: Int, up: Int, down: Int, left: Int, right: Int): Int {
        val value = (1.6f * center - 0.15f * (up + down + left + right)).roundToInt()
        return value.coerceIn(0, 255)
    }

    const val FOREGROUND_CROP_FRACTION = 0.78f

    fun centerCropAndResize(source: Bitmap, targetSize: Int = MODEL_INPUT_SIZE): Bitmap {
        val width = source.width
        val height = source.height
        val cropEdge = min(width, height)
        val offsetX = (width - cropEdge) / 2
        val offsetY = (height - cropEdge) / 2

        val square = Bitmap.createBitmap(source, offsetX, offsetY, cropEdge, cropEdge)
        val scaled = if (square.width == targetSize && square.height == targetSize) {
            square.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            Bitmap.createScaledBitmap(square, targetSize, targetSize, true)
        }
        if (square !== source && square !== scaled) {
            square.recycle()
        }
        return scaled
    }

    /**
     * Converts a 224x224 RGB Bitmap into a float32 ByteBuffer normalized to [0.0f, 1.0f],
     * matching the MobileNetV3 model input tensor [1, 224, 224, 3].
     */
    fun bitmapToNormalizedFloatBuffer(bitmap: Bitmap): ByteBuffer {
        val inputSize = MODEL_INPUT_SIZE
        val scaled = if (bitmap.width == inputSize && bitmap.height == inputSize) {
            bitmap
        } else {
            centerCropAndResize(bitmap, inputSize)
        }

        val pixels = IntArray(inputSize * inputSize)
        scaled.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)

        val byteBuffer = packArgbPixelsToNormalizedFloatBuffer(pixels, inputSize)

        if (scaled !== bitmap) {
            scaled.recycle()
        }
        return byteBuffer
    }

    /**
     * Packs ARGB int pixels into a Float32 ByteBuffer normalized to [0.0f, 1.0f]
     * with shape [1, inputSize, inputSize, 3].
     */
    fun packArgbPixelsToNormalizedFloatBuffer(
        pixels: IntArray,
        inputSize: Int = MODEL_INPUT_SIZE
    ): ByteBuffer {
        val byteBuffer = ByteBuffer.allocateDirect(4 * inputSize * inputSize * 3).apply {
            order(ByteOrder.nativeOrder())
        }
        for (pixel in pixels) {
            val r = ((pixel shr 16) and 0xFF) / 255.0f
            val g = ((pixel shr 8) and 0xFF) / 255.0f
            val b = (pixel and 0xFF) / 255.0f
            byteBuffer.putFloat(r)
            byteBuffer.putFloat(g)
            byteBuffer.putFloat(b)
        }
        byteBuffer.rewind()
        return byteBuffer
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun extractMetadataHints(context: Context, uri: Uri): List<String> {
        val hints = mutableListOf<String>()

        // 1. Display filename from ContentResolver (useful for labeled test photos/barcodes)
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.let { fileName ->
                                val cleaned = fileName.substringBeforeLast('.')
                                    .replace('_', ' ')
                                    .replace('-', ' ')
                                // Ignore generic camera/system filenames like IMG_20261125 or capture_1732
                                if (!cleaned.startsWith("IMG", ignoreCase = true) &&
                                    !cleaned.startsWith("PXL", ignoreCase = true) &&
                                    !cleaned.startsWith("capture", ignoreCase = true)
                                ) {
                                    hints.add(cleaned)
                                }
                            }
                        }
                    }
                }
        } catch (_: Exception) {
        }

        // 2. EXIF UserComment / ImageDescription if populated by scanner or camera tag
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                exif.getAttribute(ExifInterface.TAG_USER_COMMENT)?.let { hints.add(it) }
                exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.let { hints.add(it) }
            }
        } catch (_: Exception) {
        }

        return hints
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }

        val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        if (width > maxDim || height > maxDim) {
            var halfW = width / 2
            var halfH = height / 2
            while ((halfW / inSampleSize) >= maxDim && (halfH / inSampleSize) >= maxDim) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun applyExifTransform(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun saveCompressedDisplayCopy(context: Context, bitmap: Bitmap): String {
        val dir = File(context.filesDir, "waste_images").apply { mkdirs() }
        val outputFile = File(dir, "scan_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outputFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            fos.flush()
        }
        return outputFile.absolutePath
    }
}
