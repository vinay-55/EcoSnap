package com.example.ecosnap

import com.example.ecosnap.data.local.CollectionTicketEntity
import com.example.ecosnap.domain.ZoneClusterEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class ZoneClusterEngineTest {

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return (2 * r * atan2(sqrt(a), sqrt(1 - a))).toFloat()
    }

    @Test
    fun clustersTicketsWithin2KmAndCalculates15DayPolicy() {
        val now = 1_760_000_000_000L
        val threeDaysAgo = now - 3L * 24L * 60L * 60L * 1000L

        val tickets = listOf(
            CollectionTicketEntity(
                ticketId = "ECO-2026-1001",
                sessionId = 1L,
                category = "Plastic (PET/HDPE Bottles & Containers)",
                categoryColorHex = "#FACC15",
                estimatedWeightKg = 6f,
                address = "MG Road",
                latitude = 12.9716,
                longitude = 77.5946,
                createdAt = threeDaysAgo
            ),
            CollectionTicketEntity(
                ticketId = "ECO-2026-1002",
                sessionId = 2L,
                category = "Plastic (PET/HDPE Bottles & Containers)",
                categoryColorHex = "#FACC15",
                estimatedWeightKg = 8f,
                address = "Cubbon Park",
                latitude = 12.9760,
                longitude = 77.5929,
                createdAt = now
            ),
            CollectionTicketEntity(
                ticketId = "ECO-2026-1003",
                sessionId = 3L,
                category = "Metal (Aluminum Cans, Steel, Copper Scrap)",
                categoryColorHex = "#EF4444",
                estimatedWeightKg = 10f,
                address = "Brigade Road",
                latitude = 12.9730,
                longitude = 77.6060,
                createdAt = now
            ),
            // Farther than 2 km away (~12 km south)
            CollectionTicketEntity(
                ticketId = "ECO-2026-1004",
                sessionId = 4L,
                category = "Glass (Bottles & Jars)",
                categoryColorHex = "#0284C7",
                estimatedWeightKg = 5f,
                address = "Electronic City",
                latitude = 12.8452,
                longitude = 77.6602,
                createdAt = now
            )
        )

        val clusters = ZoneClusterEngine.clusterTickets(
            activeTickets = tickets,
            demandThreshold = 3,
            dispatchDeadlineDays = 15,
            nowMs = now,
            distanceMetersProvider = ::haversineMeters
        )

        assertEquals(2, clusters.size)
        val hotspot = clusters[0]
        assertTrue(hotspot.isHighDemand)
        assertEquals(3, hotspot.tickets.size)
        assertEquals(24f, hotspot.totalWeightKg, 0.01f)
        assertEquals(12, hotspot.daysRemaining)

        val single = clusters[1]
        assertFalse(single.isHighDemand)
        assertEquals(1, single.tickets.size)
        assertEquals(15, single.daysRemaining)
    }
}
