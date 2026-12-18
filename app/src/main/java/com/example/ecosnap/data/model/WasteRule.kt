package com.example.ecosnap.data.model

data class WasteRule(
    val id: String,
    val category: String,
    val shortLabel: String,
    val colorHex: String,
    val minWeightKg: Float,
    val isPickupEligible: Boolean,
    val keywords: List<String>,
    val disposalInstructions: List<String>,
    val eligibilityNote: String
)
