package com.example.ecosnap.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "chat_sessions",
    indices = [Index(value = ["ownerEmail"])]
)
data class ChatSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val sessionId: Long = 0L,
    val ownerEmail: String = "guest_local",
    val title: String,
    val createdAt: Long,
    val updatedAt: Long
)
