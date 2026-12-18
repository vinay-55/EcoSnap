package com.example.ecosnap.ml

import android.graphics.Bitmap
import android.util.Log
import com.example.ecosnap.data.model.WasteRule
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabel
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

class MlKitWasteDetector(
    private val ruleRegistry: WasteRuleRegistry
) {
    data class MlKitDetection(
        val rule: WasteRule,
        val detectedObjectLabel: String,
        val confidence: Float,
        val rawLabels: List<String>
    )

    private val labeler by lazy {
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder()
                .setConfidenceThreshold(CONFIDENCE_THRESHOLD)
                .build()
        )
    }

    suspend fun detect(foregroundBitmap: Bitmap): MlKitDetection? {
        val labels = runLabeling(foregroundBitmap)
        if (labels.isEmpty()) return null

        val sorted = labels.sortedByDescending { it.confidence }
        val rawLabelNames = sorted.map { "${it.text} (${(it.confidence * 100).toInt()}%)" }
        Log.d(TAG, "ML Kit foreground labels (>= $CONFIDENCE_THRESHOLD): $rawLabelNames")

        // Filter out all background surfaces, materials, and generic geometry labels
        val foregroundLabels = sorted.filter { !isIgnoredBackgroundLabel(it.text) }
        if (foregroundLabels.isEmpty()) return null

        val normalizedSet = foregroundLabels.map { it.text.trim().lowercase(Locale.ROOT) }
        val hasExplicitGlass = normalizedSet.any {
            containsAny(it, "glass", "glassware", "wine glass", "jar", "mirror")
        }
        val hasExplicitMetal = normalizedSet.any {
            containsAny(it, "metal", "aluminum", "aluminium", "steel", "tin", "foil")
        }
        val hasExplicitPlastic = normalizedSet.any {
            containsAny(it, "plastic", "polyethylene", "pet bottle", "tupperware", "water bottle")
        }

        // Priority pass 1: High-specificity foreground categories (E-waste, Battery, Paper/Books, Plastic)
        // Ensures specific foreground objects (cables, chargers, spiral notebooks, bottles) beat weak cues
        val priorityCandidates = foregroundLabels.mapNotNull { label ->
            var mappedId = mapSpecificLabelToCategoryId(label.text) ?: return@mapNotNull null
            val low = label.text.trim().lowercase(Locale.ROOT)
            if (mappedId == "Plastic" && !hasExplicitPlastic) {
                if (hasExplicitGlass && containsAny(low, "bottle", "cup", "container", "lid")) {
                    mappedId = "Glass"
                } else if (hasExplicitMetal && containsAny(low, "bottle", "cup", "container", "lid")) {
                    mappedId = "Metal"
                }
            }
            Triple(label, mappedId, categoryPriority(mappedId))
        }

        if (priorityCandidates.isEmpty()) return null

        // Pick highest confidence among matched foreground objects; if within 0.08 confidence, prefer higher priority foreground item
        val bestOverallConf = priorityCandidates.maxOf { it.first.confidence }
        val chosen = priorityCandidates
            .filter { (lbl, _, _) -> lbl.confidence >= bestOverallConf - 0.08f }
            .maxWithOrNull(
                compareBy<Triple<ImageLabel, String, Int>> { it.third }
                    .thenBy { it.first.confidence }
            ) ?: priorityCandidates.first()

        val rule = ruleRegistry.findById(chosen.second) ?: return null
        return MlKitDetection(
            rule = rule,
            detectedObjectLabel = chosen.first.text,
            confidence = chosen.first.confidence,
            rawLabels = rawLabelNames
        )
    }

    suspend fun detectObjectNameOnly(foregroundBitmap: Bitmap): String? {
        val labels = runLabeling(foregroundBitmap)
        return labels.sortedByDescending { it.confidence }
            .firstOrNull { !isIgnoredBackgroundLabel(it.text) }
            ?.text
    }

    private suspend fun runLabeling(bitmap: Bitmap): List<ImageLabel> =
        suspendCancellableCoroutine { continuation ->
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            labeler.process(inputImage)
                .addOnSuccessListener { result ->
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                }
                .addOnFailureListener { error ->
                    Log.w(TAG, "ML Kit labeling failed: ${error.message}")
                    if (continuation.isActive) {
                        continuation.resume(emptyList())
                    }
                }
        }

    private fun categoryPriority(categoryId: String): Int = when (categoryId) {
        "Battery" -> 8
        "E-waste" -> 7
        "Paper" -> 6
        "Plastic" -> 5
        "Cardboard" -> 4
        "Glass" -> 3
        "Metal" -> 2
        "Organic" -> 1
        else -> 0
    }

    private fun mapSpecificLabelToCategoryId(rawText: String): String? {
        val text = rawText.trim().lowercase(Locale.ROOT)
        return when {
            // Battery
            containsAny(text, "battery", "batteries", "accumulator", "cell", "lithium") -> "Battery"

            // E-waste (electronics, cables, adapters, accessories)
            containsAny(
                text,
                "cable", "usb", "charger", "adapter", "wire", "cord", "plug",
                "headphones", "earphone", "earbud", "electronics", "electronic device",
                "electronic", "smartphone", "mobile phone", "telephone", "phone", "laptop",
                "computer", "keyboard", "mouse", "monitor", "screen", "circuit",
                "motherboard", "speaker", "remote", "router", "camera", "hard drive",
                "power bank", "gadget", "appliance", "television", "tablet", "printer",
                "calculator", "watch", "hardware", "technology"
            ) -> "E-waste"

            // Books & Paper (academic, utility, stationery)
            containsAny(
                text,
                "book", "books", "notebook", "spiral", "textbook", "paper", "magazine",
                "newspaper", "document", "manual", "folder", "flyer", "novel",
                "publication", "page", "pages", "envelope", "brochure", "receipt",
                "stationery", "comic", "journal", "diary", "sheet"
            ) -> "Paper"

            // Cardboard
            containsAny(text, "cardboard", "carton", "box", "corrugated", "parcel") -> "Cardboard"

            // Glass (before generic bottle/cup)
            containsAny(
                text,
                "glass", "jar", "wine glass", "glassware", "drinkware", "mug", "tumbler", "mirror"
            ) -> "Glass"

            // Metal
            containsAny(
                text,
                "metal", "can", "tin", "aluminum", "aluminium", "steel", "foil", "cutlery",
                "spoon", "fork", "knife", "utensil", "tool", "nail", "screw", "beverage can"
            ) -> "Metal"

            // Plastic (liquids, packages, utility items)
            containsAny(
                text,
                "bottle", "water bottle", "plastic bag", "container", "cup", "wrapper",
                "packaging", "tub", "jug", "bag", "shampoo", "detergent", "polyethylene",
                "plastic", "straw", "disposable", "pet bottle", "tupperware", "cap", "lid"
            ) -> "Plastic"

            // Organic
            containsAny(
                text,
                "food", "fruit", "vegetable", "plant", "leaf", "flower", "bread", "produce",
                "peel", "banana", "apple", "orange", "tomato", "leafy", "organic", "compost",
                "twig", "dish", "meal", "snack", "baked goods"
            ) -> "Organic"

            else -> null
        }
    }

    private fun isIgnoredBackgroundLabel(rawText: String): Boolean {
        val text = rawText.trim().lowercase(Locale.ROOT)
        return text in IGNORED_BACKGROUND_LABELS
    }

    private fun containsAny(source: String, vararg terms: String): Boolean {
        return terms.any { term -> source == term || source.contains(term) }
    }

    companion object {
        private const val TAG = "MlKitWasteDetector"
        const val CONFIDENCE_THRESHOLD = 0.45f

        private val IGNORED_BACKGROUND_LABELS = setOf(
            "table",
            "desk",
            "hand",
            "wood",
            "tile",
            "floor",
            "flooring",
            "concrete",
            "fabric",
            "indoors",
            "indoor",
            "outdoor",
            "rectangle",
            "square",
            "circle",
            "material",
            "product",
            "finger",
            "wall",
            "room",
            "pattern",
            "font",
            "text",
            "screenshot",
            "furniture",
            "sky",
            "cloud",
            "color",
            "skin",
            "person",
            "human",
            "smile",
            "face",
            "shadow",
            "light",
            "darkness",
            "background",
            "ceiling",
            "countertop",
            "hardwood",
            "plywood",
            "varnish",
            "stain",
            "linen",
            "carpet",
            "rug"
        )
    }
}
