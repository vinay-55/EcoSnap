package com.example.ecosnap.data.model

data class WasteAnalysisResult(
    val rule: WasteRule?,
    val savedImagePath: String?,
    val confidence: Float?,
    val isTier1Verified: Boolean,
    val isLowConfidence: Boolean,
    val responseText: String,
    val suggestedSessionTitle: String,
    val detectedWeightKg: Float? = null
)
