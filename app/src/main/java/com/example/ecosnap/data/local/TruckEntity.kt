package com.example.ecosnap.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "trucks")
data class TruckEntity(
    @PrimaryKey
    val truckId: String,
    val vehicleNumber: String,
    val driverName: String,
    val driverPhone: String,
    val assignedZone: String,
    val status: String = STATUS_AVAILABLE
) {
    companion object {
        const val STATUS_AVAILABLE = "Available"
        const val STATUS_EN_ROUTE = "En Route"
        const val STATUS_MAINTENANCE = "Maintenance"

        val ALL_STATUSES = listOf(STATUS_AVAILABLE, STATUS_EN_ROUTE, STATUS_MAINTENANCE)
    }
}
