package com.example.ecosnap.ml

import android.content.Context
import com.example.ecosnap.data.model.WasteRule
import org.json.JSONObject
import java.util.Locale

class WasteRuleRegistry(context: Context) {

    private val rules: List<WasteRule>
    private val rulesById: Map<String, WasteRule>
    private val sortedKeywords: List<Pair<String, WasteRule>>

    init {
        val jsonText = context.assets.open("waste_rules.json").bufferedReader().use { it.readText() }
        rules = parseRules(jsonText)
        rulesById = rules.associateBy { it.id.lowercase(Locale.ROOT) }
        // Sort longest keywords first so specific phrases (e.g. "glass bottle", "aa battery")
        // match before shorter generic tokens (e.g. "bottle").
        sortedKeywords = rules
            .flatMap { rule ->
                val allTerms = (rule.keywords + listOf(rule.shortLabel, rule.id.replace("_", " ")))
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
                    .distinct()
                allTerms.map { term -> term to rule }
            }
            .sortedByDescending { it.first.length }
    }

    fun getAllRules(): List<WasteRule> = rules

    fun findById(id: String): WasteRule? = rulesById[id.trim().lowercase(Locale.ROOT)]

    fun findByCategoryName(categoryName: String): WasteRule? {
        val normalized = categoryName.trim().lowercase(Locale.ROOT)
        return rules.firstOrNull {
            it.category.lowercase(Locale.ROOT) == normalized ||
                it.shortLabel.lowercase(Locale.ROOT) == normalized ||
                it.id.lowercase(Locale.ROOT) == normalized
        }
    }

    fun parseMinWeightOverrides(overridesJson: String?): Map<String, Float> {
        if (overridesJson.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(overridesJson)
            val result = LinkedHashMap<String, Float>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = obj.optDouble(key, Double.NaN).toFloat()
                if (!value.isNaN() && value >= 0f) {
                    result[key.lowercase(Locale.ROOT)] = value
                }
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun encodeMinWeightOverrides(overrides: Map<String, Float>): String {
        val obj = JSONObject()
        overrides.forEach { (key, value) ->
            obj.put(key, value.toDouble())
        }
        return obj.toString()
    }

    fun applyOverridesToRule(rule: WasteRule, overridesJson: String?): WasteRule {
        val overrides = parseMinWeightOverrides(overridesJson)
        val overrideWeight = overrides[rule.id.lowercase(Locale.ROOT)]
            ?: overrides[rule.category.lowercase(Locale.ROOT)]
            ?: overrides[rule.shortLabel.lowercase(Locale.ROOT)]
        return if (overrideWeight != null && rule.isPickupEligible) {
            val formatted = if (overrideWeight % 1.0f == 0f) {
                overrideWeight.toInt().toString()
            } else {
                overrideWeight.toString()
            }
            rule.copy(
                minWeightKg = overrideWeight,
                eligibilityNote = "Eligible for EcoSnap pickup (Minimum: $formatted kg)."
            )
        } else {
            rule
        }
    }

    fun getEffectiveMinWeightKg(categoryOrId: String, overridesJson: String?, fallbackWeight: Float = 1.0f): Float {
        val baseRule = findByCategoryName(categoryOrId) ?: findById(categoryOrId)
        val overrides = parseMinWeightOverrides(overridesJson)
        val overrideWeight = overrides[categoryOrId.trim().lowercase(Locale.ROOT)]
            ?: baseRule?.let {
                overrides[it.id.lowercase(Locale.ROOT)]
                    ?: overrides[it.category.lowercase(Locale.ROOT)]
                    ?: overrides[it.shortLabel.lowercase(Locale.ROOT)]
            }
        return overrideWeight ?: baseRule?.minWeightKg ?: fallbackWeight
    }

    fun matchKeywordOrMetadata(
        userText: String?,
        metadataHints: List<String> = emptyList()
    ): WasteRule? {
        val candidates = buildList {
            if (!userText.isNullOrBlank()) add(userText)
            metadataHints.filter { it.isNotBlank() }.forEach { add(it) }
        }

        for (candidate in candidates) {
            val normalized = candidate.lowercase(Locale.ROOT)
            for ((keyword, rule) in sortedKeywords) {
                val escaped = Regex.escape(keyword)
                val boundaryRegex = Regex("(^|[^a-z0-9])$escaped([^a-z0-9]|$)")
                if (boundaryRegex.containsMatchIn(normalized)) {
                    return rule
                }
            }
        }
        return null
    }

    fun extractEstimatedWeightKg(text: String?): Float? {
        if (text.isNullOrBlank()) return null
        val regex = Regex("""(\d+(?:\.\d+)?)\s*(?:kg|kgs|kilo|kilos|kilogram|kilograms)\b""", RegexOption.IGNORE_CASE)
        val match = regex.find(text) ?: return null
        return match.groupValues[1].toFloatOrNull()?.takeIf { it > 0f }
    }

    fun buildSessionTitle(
        rule: WasteRule?,
        userText: String?,
        weightKg: Float?,
        hasImage: Boolean
    ): String {
        val cleanWeight = weightKg?.let {
            if (it % 1.0f == 0f) "${it.toInt()}kg" else "${it}kg"
        }
        if (rule != null) {
            return when {
                cleanWeight != null -> "${rule.shortLabel} Scan - $cleanWeight"
                !userText.isNullOrBlank() && userText.length <= 28 ->
                    userText.trim().replaceFirstChar { it.titlecase(Locale.ROOT) }
                hasImage -> "${rule.shortLabel} Photo Scan"
                else -> "${rule.shortLabel} Disposal Check"
            }
        }
        val snippet = userText?.trim()?.take(28)
        return when {
            !snippet.isNullOrEmpty() -> snippet.replaceFirstChar { it.titlecase(Locale.ROOT) }
            hasImage -> "Waste Photo Scan"
            else -> "Waste Disposal Check"
        }
    }

    private fun parseRules(jsonText: String): List<WasteRule> {
        val root = JSONObject(jsonText)
        val array = root.getJSONArray("categories")
        val list = ArrayList<WasteRule>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val keywordsJson = obj.getJSONArray("keywords")
            val keywords = List(keywordsJson.length()) { idx -> keywordsJson.getString(idx) }

            val stepsJson = obj.getJSONArray("disposalInstructions")
            val steps = List(stepsJson.length()) { idx -> stepsJson.getString(idx) }

            list.add(
                WasteRule(
                    id = obj.getString("id"),
                    category = obj.getString("category"),
                    shortLabel = obj.getString("shortLabel"),
                    colorHex = obj.getString("colorHex"),
                    minWeightKg = obj.getDouble("minWeightKg").toFloat(),
                    isPickupEligible = obj.getBoolean("isPickupEligible"),
                    keywords = keywords,
                    disposalInstructions = steps,
                    eligibilityNote = obj.getString("eligibilityNote")
                )
            )
        }
        return list
    }
}
