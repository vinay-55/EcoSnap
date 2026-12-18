package com.example.ecosnap.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "admin_config")
data class AdminConfigEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    val demandTicketThreshold: Int = DEFAULT_DEMAND_THRESHOLD,
    val dispatchDeadlineDays: Int = DEFAULT_DISPATCH_DEADLINE_DAYS,
    val minWeightOverridesJson: String = "{}"
) {
    companion object {
        const val SINGLETON_ID = 1
        const val DEFAULT_DEMAND_THRESHOLD = 3
        const val DEFAULT_DISPATCH_DEADLINE_DAYS = 15
    }
}
