package com.example.ecosnap.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatSessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ChatSessionEntity): Long

    @Query("SELECT * FROM chat_sessions WHERE ownerEmail = :ownerEmail ORDER BY updatedAt DESC")
    fun getAllSessions(ownerEmail: String): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE ownerEmail = :ownerEmail ORDER BY updatedAt DESC")
    suspend fun getAllSessionsForOwnerOnce(ownerEmail: String): List<ChatSessionEntity>

    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC")
    suspend fun getAllSessionsOnce(): List<ChatSessionEntity>

    @Query("SELECT * FROM chat_sessions WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): ChatSessionEntity?

    @Query("UPDATE chat_sessions SET title = :title, updatedAt = :updatedAt WHERE sessionId = :sessionId")
    suspend fun updateSessionMetadata(sessionId: Long, title: String, updatedAt: Long)

    @Query("UPDATE chat_sessions SET updatedAt = :updatedAt WHERE sessionId = :sessionId")
    suspend fun touchSession(sessionId: Long, updatedAt: Long)

    @Query("DELETE FROM chat_sessions WHERE sessionId = :sessionId")
    suspend fun deleteSession(sessionId: Long)
}

@Dao
interface ChatMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, messageId ASC")
    fun observeMessagesForSession(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, messageId ASC")
    suspend fun getMessagesForSessionOnce(sessionId: Long): List<ChatMessageEntity>
}

@Dao
interface CollectionTicketDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTicket(ticket: CollectionTicketEntity)

    @Query("SELECT * FROM collection_tickets ORDER BY createdAt DESC")
    fun getAllTickets(): Flow<List<CollectionTicketEntity>>

    @Query("SELECT * FROM collection_tickets WHERE ownerEmail = :ownerEmail ORDER BY createdAt DESC")
    fun getTicketsForOwner(ownerEmail: String): Flow<List<CollectionTicketEntity>>

    @Query(
        "SELECT * FROM collection_tickets " +
            "WHERE status NOT IN ('Resolved', 'Completed', 'Rejected') " +
            "ORDER BY createdAt DESC"
    )
    fun getActiveMapTickets(): Flow<List<CollectionTicketEntity>>

    @Query("SELECT * FROM collection_tickets ORDER BY createdAt DESC")
    suspend fun getAllTicketsOnce(): List<CollectionTicketEntity>

    @Query("SELECT * FROM collection_tickets WHERE ticketId = :ticketId LIMIT 1")
    suspend fun getTicketById(ticketId: String): CollectionTicketEntity?

    @Query("UPDATE collection_tickets SET status = :status WHERE ticketId = :ticketId")
    suspend fun updateTicketStatus(ticketId: String, status: String)

    @Query(
        "UPDATE collection_tickets " +
            "SET assignedTruckId = :truckId, scheduledDate = :scheduledDate, status = :status " +
            "WHERE ticketId = :ticketId"
    )
    suspend fun assignTruckToTicket(
        ticketId: String,
        truckId: String,
        scheduledDate: Long,
        status: String = CollectionTicketEntity.STATUS_TRUCK_ASSIGNED
    )

    @Query("UPDATE collection_tickets SET status = 'Resolved' WHERE ticketId = :ticketId")
    suspend fun markTicketResolved(ticketId: String)
}

@Dao
interface TruckDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTruck(truck: TruckEntity)

    @Query("SELECT * FROM trucks ORDER BY truckId ASC")
    fun observeAllTrucks(): Flow<List<TruckEntity>>

    @Query("SELECT * FROM trucks ORDER BY truckId ASC")
    suspend fun getAllTrucksOnce(): List<TruckEntity>

    @Query("UPDATE trucks SET status = :status WHERE truckId = :truckId")
    suspend fun updateTruckStatus(truckId: String, status: String)

    @Query("DELETE FROM trucks WHERE truckId = :truckId")
    suspend fun deleteTruck(truckId: String)
}

@Dao
interface AdminConfigDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConfig(config: AdminConfigEntity)

    @Query("SELECT * FROM admin_config WHERE id = 1 LIMIT 1")
    fun observeConfig(): Flow<AdminConfigEntity?>

    @Query("SELECT * FROM admin_config WHERE id = 1 LIMIT 1")
    suspend fun getConfigOnce(): AdminConfigEntity?
}
