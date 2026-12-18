package com.example.ecosnap.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "collection_tickets",
    foreignKeys = [
        ForeignKey(
            entity = TruckEntity::class,
            parentColumns = ["truckId"],
            childColumns = ["assignedTruckId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["assignedTruckId"]),
        Index(value = ["ownerEmail"])
    ]
)
data class CollectionTicketEntity(
    @PrimaryKey
    val ticketId: String,
    val sessionId: Long,
    val ownerEmail: String = "guest_local",
    val userName: String = "EcoSnap User",
    val phoneNumber: String = "",
    val category: String,
    val categoryColorHex: String = "#40916C",
    val imagePath: String? = null,
    val estimatedWeightKg: Float,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val status: String = STATUS_SUBMITTED,
    val assignedTruckId: String? = null,
    val scheduledDate: Long? = null,
    val createdAt: Long
) {
    companion object {
        const val STATUS_SUBMITTED = "Submitted"
        const val STATUS_PENDING_VERIFICATION = "Pending Verification"
        const val STATUS_APPROVED = "Approved"
        const val STATUS_SCHEDULED = "Scheduled for Collection"
        const val STATUS_TRUCK_ASSIGNED = "Truck Assigned"
        const val STATUS_COLLECTED = "Collected"
        const val STATUS_COMPLETED = "Completed"
        const val STATUS_REJECTED = "Rejected"
        const val STATUS_RESOLVED = "Resolved"

        val ALL_STATUSES = listOf(
            STATUS_SUBMITTED,
            STATUS_PENDING_VERIFICATION,
            STATUS_APPROVED,
            STATUS_SCHEDULED,
            STATUS_TRUCK_ASSIGNED,
            STATUS_COLLECTED,
            STATUS_COMPLETED,
            STATUS_REJECTED,
            STATUS_RESOLVED
        )
    }
}
