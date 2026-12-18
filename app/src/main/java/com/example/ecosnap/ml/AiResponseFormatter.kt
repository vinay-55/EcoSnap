package com.example.ecosnap.ml

import com.example.ecosnap.data.model.WasteRule
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

object AiResponseFormatter {

    private val responseCounter = AtomicLong(0L)

    fun format(
        rule: WasteRule,
        detectedObjectName: String?,
        confidence: Float,
        isTier1Verified: Boolean,
        weightHintKg: Float?
    ): String {
        val seed = (System.currentTimeMillis() + responseCounter.incrementAndGet()).toInt()
        val templateIdx = ((seed % 6) + 6) % 6

        val binLabel = "${rule.shortLabel} (${binColorName(rule.colorHex)} Bin)"
        val objectLabel = detectedObjectName?.trim()?.takeIf { it.isNotEmpty() } ?: rule.shortLabel
        val confPct = (confidence * 100).toInt().coerceIn(1, 100)
        val detectionTag = if (isTier1Verified) {
            "verified via EcoSnap Rules"
        } else {
            "$confPct% vision confidence"
        }

        val opening = when (templateIdx) {
            0 -> "I spotted $objectLabel ($detectionTag) — this belongs in $binLabel."
            1 -> "Looking at your scan, I identified $objectLabel ($detectionTag). It classifies under ${rule.category} for the ${binColorName(rule.colorHex)} Bin."
            2 -> "Nice catch! This looks like $objectLabel ($detectionTag), which routes directly to $binLabel."
            3 -> "Scan complete: $objectLabel detected ($detectionTag). Categorized as ${rule.category} (${binColorName(rule.colorHex)} Bin)."
            4 -> "EcoSnap Vision recognized $objectLabel ($detectionTag) — sort this into $binLabel."
            else -> "Here's the breakdown for $objectLabel ($detectionTag): it fits ${rule.category} (${binColorName(rule.colorHex)} Bin)."
        }

        val impactNote = materialImpactInsight(rule.id)

        val stepsTitle = when (templateIdx % 3) {
            0 -> "How to Prepare & Dispose:"
            1 -> "Recommended Segregation Steps:"
            else -> "Actionable Disposal Solution:"
        }
        val stepsBody = rule.disposalInstructions.joinToString("\n") { step -> "• $step" }

        val minKgFormatted = formatKg(rule.minWeightKg)
        val eligibilitySection = if (rule.isPickupEligible) {
            val weightStatus = if (weightHintKg != null) {
                val noted = formatKg(weightHintKg)
                if (weightHintKg >= rule.minWeightKg) {
                    "Your noted weight ($noted kg) meets the $minKgFormatted kg pickup threshold."
                } else {
                    "Your noted weight ($noted kg) is below the $minKgFormatted kg pickup minimum — accumulate a bit more before scheduling."
                }
            } else {
                "Pickup requires at least $minKgFormatted kg for this category."
            }
            when (templateIdx % 2) {
                0 -> "Collection Eligibility:\n$weightStatus Tap RAISE COLLECTION TICKET below when you're ready to schedule a doorstep pickup."
                else -> "Doorstep Pickup Window:\n$weightStatus Use the RAISE COLLECTION TICKET button below to pin your GPS location for dispatch."
            }
        } else {
            "Collection Eligibility:\n${rule.eligibilityNote}"
        }

        return buildString {
            appendLine(opening)
            appendLine()
            appendLine("Why It Matters: $impactNote")
            appendLine()
            appendLine(stepsTitle)
            appendLine(stepsBody)
            appendLine()
            append(eligibilitySection)
        }
    }

    private fun materialImpactInsight(ruleId: String): String = when (ruleId.lowercase(Locale.ROOT)) {
        "plastic" -> "Keeping PET/HDPE clean and dry lets recyclers turn bottles back into food-grade resin instead of landfill microplastics."
        "battery", "batteries" -> "Lithium and heavy-metal cells can spark bin fires if crushed; terminal taping keeps handlers and facilities safe."
        "e-waste", "ewaste" -> "Circuit boards and chargers contain recoverable copper and gold alongside toxic lead that must stay out of soil."
        "cardboard" -> "Flattened, dry corrugated cardboard fibers are among the highest-yield materials for box-to-box repulping."
        "paper", "paper_books" -> "Dry, unsoiled paper and books can be repulped up to 7 times, saving trees, energy, and water."
        "metal" -> "Recycling aluminum and steel uses up to 75–95% less energy than smelting virgin ore."
        "glass" -> "Glass is 100% endlessly recyclable without quality loss when kept intact and separated by container."
        "organic" -> "Composting wet kitchen and garden waste cuts landfill methane emissions and returns nutrients to soil."
        else -> "Proper segregation keeps recyclable streams uncontaminated and maximizes recovery efficiency."
    }

    private fun binColorName(colorHex: String): String = when (colorHex.uppercase()) {
        "#FACC15" -> "Yellow"
        "#A855F7", "#7E22CE" -> "Purple"
        "#16A34A" -> "Emerald Green"
        "#22C55E" -> "Green"
        "#EF4444" -> "Red"
        "#0284C7" -> "Cyan-Blue"
        "#92400E" -> "Brown"
        else -> "Eco"
    }

    private fun formatKg(value: Float): String {
        return if (value % 1.0f == 0f) value.toInt().toString() else value.toString()
    }
}
