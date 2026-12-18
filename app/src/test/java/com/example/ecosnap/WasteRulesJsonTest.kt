package com.example.ecosnap

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WasteRulesJsonTest {

    @Test
    fun wasteRulesJsonContainsAll8CategoriesAndMatchesAlphabeticalLabels() {
        val assetsDir = listOf(
            File("app/src/main/assets"),
            File("src/main/assets")
        ).firstOrNull { it.exists() }
            ?: error("Could not locate app/src/main/assets directory")

        val rulesJson = File(assetsDir, "waste_rules.json").readText()
        val labels = File(assetsDir, "labels.txt")
            .readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val expectedLabels = listOf(
            "Battery",
            "Cardboard",
            "E-waste",
            "Glass",
            "Metal",
            "Organic",
            "Paper",
            "Plastic"
        )
        assertEquals(expectedLabels, labels)

        val root = JSONObject(rulesJson)
        val categories = root.getJSONArray("categories")
        assertEquals(8, categories.length())

        val ruleIds = mutableListOf<String>()
        for (i in 0 until categories.length()) {
            val obj = categories.getJSONObject(i)
            val id = obj.getString("id")
            ruleIds.add(id)
            assertTrue(obj.getString("colorHex").startsWith("#"))
            assertTrue(obj.getJSONArray("keywords").length() >= 5)
            assertTrue(obj.getJSONArray("disposalInstructions").length() >= 3)
            assertTrue(obj.getBoolean("isPickupEligible"))
            assertTrue(obj.getDouble("minWeightKg") >= 1.0)
        }

        assertEquals(expectedLabels, ruleIds)
    }
}
