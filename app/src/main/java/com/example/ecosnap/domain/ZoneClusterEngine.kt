package com.example.ecosnap.domain

import android.location.Location
import com.example.ecosnap.data.local.CollectionTicketEntity
import kotlin.math.max

object ZoneClusterEngine {

    const val CLUSTER_RADIUS_METERS = 2000f // 2.0 km radius
    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

    data class WasteZoneCluster(
        val clusterId: String,
        val tickets: List<CollectionTicketEntity>,
        val centerLat: Double,
        val centerLng: Double,
        val totalWeightKg: Float,
        val dominantCategory: String,
        val dominantColorHex: String,
        val categoryBreakdown: String,
        val oldestTicketCreatedAt: Long,
        val daysElapsed: Int,
        val daysRemaining: Int,
        val isHighDemand: Boolean,
        val isUrgent: Boolean
    )

    fun computeDaysElapsed(createdAt: Long, nowMs: Long = System.currentTimeMillis()): Int {
        val diff = max(0L, nowMs - createdAt)
        return (diff / MILLIS_PER_DAY).toInt()
    }

    fun computeDaysRemaining(
        createdAt: Long,
        dispatchDeadlineDays: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        val elapsed = computeDaysElapsed(createdAt, nowMs)
        return dispatchDeadlineDays - elapsed
    }

    fun formatDispatchCountdown(
        createdAt: Long,
        dispatchDeadlineDays: Int,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val remaining = computeDaysRemaining(createdAt, dispatchDeadlineDays, nowMs)
        return when {
            remaining > 1 -> "Dispatch due within $remaining days ($dispatchDeadlineDays-day policy)"
            remaining == 1 -> "Dispatch due within 1 day ($dispatchDeadlineDays-day policy)"
            remaining == 0 -> "Dispatch due TODAY ($dispatchDeadlineDays-day policy)"
            else -> "OVERDUE by ${-remaining} day(s) ($dispatchDeadlineDays-day policy)"
        }
    }

    fun clusterTickets(
        activeTickets: List<CollectionTicketEntity>,
        demandThreshold: Int,
        dispatchDeadlineDays: Int,
        nowMs: Long = System.currentTimeMillis(),
        distanceMetersProvider: (Double, Double, Double, Double) -> Float = ::androidDistanceMeters
    ): List<WasteZoneCluster> {
        if (activeTickets.isEmpty()) return emptyList()

        val validTickets = activeTickets.filter { it.latitude != 0.0 || it.longitude != 0.0 }
        if (validTickets.isEmpty()) return emptyList()

        val visited = BooleanArray(validTickets.size)
        val clusters = mutableListOf<WasteZoneCluster>()

        for (i in validTickets.indices) {
            if (visited[i]) continue
            visited[i] = true

            // BFS connected components within 2.0 km radius
            val queue = ArrayDeque<Int>()
            queue.add(i)
            val group = mutableListOf<CollectionTicketEntity>()

            while (queue.isNotEmpty()) {
                val currentIdx = queue.removeFirst()
                val current = validTickets[currentIdx]
                group.add(current)

                for (j in validTickets.indices) {
                    if (!visited[j]) {
                        val candidate = validTickets[j]
                        val dist = distanceMetersProvider(
                            current.latitude,
                            current.longitude,
                            candidate.latitude,
                            candidate.longitude
                        )
                        if (dist <= CLUSTER_RADIUS_METERS) {
                            visited[j] = true
                            queue.add(j)
                        }
                    }
                }
            }

            val centerLat = group.map { it.latitude }.average()
            val centerLng = group.map { it.longitude }.average()
            val totalWeight = group.sumOf { it.estimatedWeightKg.toDouble() }.toFloat()

            val byCategory = group.groupBy { it.category }
            val dominantEntry = byCategory.maxByOrNull { (_, list) ->
                list.sumOf { it.estimatedWeightKg.toDouble() }
            }
            val dominantCategory = dominantEntry?.key ?: group.first().category
            val dominantColorHex = dominantEntry?.value?.firstOrNull()?.categoryColorHex
                ?: group.first().categoryColorHex

            val breakdown = byCategory.entries
                .sortedByDescending { it.value.size }
                .joinToString(" • ") { (cat, list) ->
                    val short = cat.substringBefore(" (").substringBefore(" /")
                    "$short (${list.size})"
                }

            val oldestTs = group.minOf { it.createdAt }
            val daysElapsed = computeDaysElapsed(oldestTs, nowMs)
            val daysRemaining = dispatchDeadlineDays - daysElapsed
            val isHighDemand = group.size >= demandThreshold

            clusters.add(
                WasteZoneCluster(
                    clusterId = "ZONE-${clusters.size + 1}",
                    tickets = group,
                    centerLat = centerLat,
                    centerLng = centerLng,
                    totalWeightKg = totalWeight,
                    dominantCategory = dominantCategory,
                    dominantColorHex = dominantColorHex,
                    categoryBreakdown = breakdown,
                    oldestTicketCreatedAt = oldestTs,
                    daysElapsed = daysElapsed,
                    daysRemaining = daysRemaining,
                    isHighDemand = isHighDemand,
                    isUrgent = daysRemaining <= 3
                )
            )
        }

        // Prioritize High-Demand zones first, then soonest deadline
        return clusters.sortedWith(
            compareByDescending<WasteZoneCluster> { it.isHighDemand }
                .thenBy { it.daysRemaining }
                .thenByDescending { it.tickets.size }
        )
    }

    private fun androidDistanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ): Float {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return results[0]
    }
}
