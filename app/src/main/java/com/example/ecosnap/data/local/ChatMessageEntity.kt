package com.example.ecosnap.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["sessionId"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sessionId"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val messageId: Long = 0L,
    val sessionId: Long,
    val sender: String, // "USER" or "AI"
    val textContent: String,
    val imagePath: String? = null,
    val detectedCategory: String? = null,
    val categoryColorHex: String? = null,
    val confidence: Float? = null,
    val minWeightKg: Float? = null,
    val isEligible: Boolean = false,
    val isTier1Verified: Boolean = false,
    val isLowConfidence: Boolean = false,
    val timestamp: Long
)
