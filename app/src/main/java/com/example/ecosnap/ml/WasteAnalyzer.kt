package com.example.ecosnap.ml

import android.content.Context
import android.net.Uri
import com.example.ecosnap.data.model.WasteAnalysisResult
import com.example.ecosnap.data.model.WasteRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class WasteAnalyzer(
    private val context: Context,
    val ruleRegistry: WasteRuleRegistry,
    val mlKitDetector: MlKitWasteDetector,
    val classifier: TFLiteWasteClassifier
) {
    suspend fun analyze(
        userText: String?,
        imageUri: Uri?,
        minWeightOverridesJson: String? = null
    ): WasteAnalysisResult =
        withContext(Dispatchers.IO) {
            val weightHint = ruleRegistry.extractEstimatedWeightKg(userText)

            // Image Normalization, EXIF orientation fix, 224x224 resize & persistent save
            val processedImage = imageUri?.let {
                ImageProcessor.processAndPersistImage(context, it)
            }

            try {
                // Step 1: Explicit User Text / Filename Hint (waste_rules.json)
                val layer1Raw = ruleRegistry.matchKeywordOrMetadata(
                    userText = userText,
                    metadataHints = processedImage?.metadataHints ?: emptyList()
                )
                if (layer1Raw != null) {
                    val effectiveRule = ruleRegistry.applyOverridesToRule(layer1Raw, minWeightOverridesJson)
                    val matchedLabel = userText?.trim()?.takeIf { it.isNotEmpty() } ?: effectiveRule.shortLabel
                    return@withContext buildRuleResult(
                        rule = effectiveRule,
                        detectedObjectName = matchedLabel,
                        savedImagePath = processedImage?.savedImagePath,
                        confidence = 1.0f,
                        isTier1Verified = true,
                        userText = userText,
                        weightHint = weightHint,
                        hasImage = processedImage != null
                    )
                }

                // Step 2: Google ML Kit Vision as PRIMARY Image Classifier (0.45f threshold + all labels)
                if (processedImage != null) {
                    val mlKitResult = mlKitDetector.detect(processedImage.uprightBitmap)
                    if (mlKitResult != null) {
                        val effectiveRule = ruleRegistry.applyOverridesToRule(
                            mlKitResult.rule,
                            minWeightOverridesJson
                        )
                        return@withContext buildRuleResult(
                            rule = effectiveRule,
                            detectedObjectName = mlKitResult.detectedObjectLabel,
                            savedImagePath = processedImage.savedImagePath,
                            confidence = mlKitResult.confidence,
                            isTier1Verified = false,
                            userText = userText,
                            weightHint = weightHint,
                            hasImage = true
                        )
                    }

                    // Step 3: TFLiteWasteClassifier (ecosnap_waste_model.tflite) as Secondary Fallback
                    val tfliteOutput = classifier.classify(processedImage.modelBitmap224)
                    if (tfliteOutput != null && tfliteOutput.confidence >= LOW_CONFIDENCE_THRESHOLD) {
                        val matchedRaw = ruleRegistry.findById(tfliteOutput.label)
                            ?: ruleRegistry.findByCategoryName(tfliteOutput.label)
                        if (matchedRaw != null) {
                            val effectiveRule = ruleRegistry.applyOverridesToRule(
                                matchedRaw,
                                minWeightOverridesJson
                            )
                            val helperObjectName = mlKitDetector.detectObjectNameOnly(processedImage.uprightBitmap)
                            return@withContext buildRuleResult(
                                rule = effectiveRule,
                                detectedObjectName = helperObjectName ?: effectiveRule.shortLabel,
                                savedImagePath = processedImage.savedImagePath,
                                confidence = tfliteOutput.confidence,
                                isTier1Verified = false,
                                userText = userText,
                                weightHint = weightHint,
                                hasImage = true
                            )
                        }
                    }

                    // Polite Low-Confidence Fallback with 8-category quick-select chips
                    val confPct = ((tfliteOutput?.confidence ?: 0f) * 100).toInt()
                    val message = if (confPct > 0) {
                        "I'm not fully confident in this scan ($confPct% confidence). Please take a clearer, well-lit photo or tap one of the 8 waste categories below."
                    } else {
                        "I couldn't clearly identify a waste item in that photo. Please snap a closer, well-lit shot or tap one of the 8 waste categories below."
                    }
                    return@withContext WasteAnalysisResult(
                        rule = null,
                        savedImagePath = processedImage.savedImagePath,
                        confidence = tfliteOutput?.confidence ?: 0f,
                        isTier1Verified = false,
                        isLowConfidence = true,
                        responseText = message,
                        suggestedSessionTitle = ruleRegistry.buildSessionTitle(
                            rule = null,
                            userText = userText,
                            weightKg = weightHint,
                            hasImage = true
                        ),
                        detectedWeightKg = weightHint
                    )
                }

                // Fallback when unrecognized text was typed without an image
                WasteAnalysisResult(
                    rule = null,
                    savedImagePath = null,
                    confidence = 0f,
                    isTier1Verified = false,
                    isLowConfidence = true,
                    responseText = "I couldn't match that description to a waste rule yet. Snap a photo using '+' or tap one of the 8 waste categories below to get disposal instructions and pickup eligibility.",
                    suggestedSessionTitle = ruleRegistry.buildSessionTitle(
                        rule = null,
                        userText = userText,
                        weightKg = weightHint,
                        hasImage = false
                    ),
                    detectedWeightKg = weightHint
                )
            } finally {
                processedImage?.uprightBitmap?.recycle()
                processedImage?.modelBitmap224?.recycle()
            }
        }

    fun analyzeDirectCategorySelection(
        rule: WasteRule,
        minWeightOverridesJson: String? = null,
        existingImagePath: String? = null,
        weightHint: Float? = null
    ): WasteAnalysisResult {
        val effectiveRule = ruleRegistry.applyOverridesToRule(rule, minWeightOverridesJson)
        return buildRuleResult(
            rule = effectiveRule,
            detectedObjectName = effectiveRule.shortLabel,
            savedImagePath = existingImagePath,
            confidence = 1.0f,
            isTier1Verified = true,
            userText = effectiveRule.shortLabel,
            weightHint = weightHint,
            hasImage = existingImagePath != null
        )
    }

    private fun buildRuleResult(
        rule: WasteRule,
        detectedObjectName: String?,
        savedImagePath: String?,
        confidence: Float,
        isTier1Verified: Boolean,
        userText: String?,
        weightHint: Float?,
        hasImage: Boolean
    ): WasteAnalysisResult {
        val dynamicResponse = AiResponseFormatter.format(
            rule = rule,
            detectedObjectName = detectedObjectName,
            confidence = confidence,
            isTier1Verified = isTier1Verified,
            weightHintKg = weightHint
        )

        val titleHint = userText ?: detectedObjectName
        return WasteAnalysisResult(
            rule = rule,
            savedImagePath = savedImagePath,
            confidence = confidence,
            isTier1Verified = isTier1Verified,
            isLowConfidence = false,
            responseText = dynamicResponse,
            suggestedSessionTitle = ruleRegistry.buildSessionTitle(
                rule = rule,
                userText = titleHint,
                weightKg = weightHint,
                hasImage = hasImage
            ),
            detectedWeightKg = weightHint
        )
    }

    companion object {
        const val LOW_CONFIDENCE_THRESHOLD = 0.55f
    }
}
