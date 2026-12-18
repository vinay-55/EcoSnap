package com.example.ecosnap.data.repository

import com.example.ecosnap.data.local.AdminConfigDao
import com.example.ecosnap.data.local.AdminConfigEntity
import com.example.ecosnap.data.local.ChatMessageDao
import com.example.ecosnap.data.local.ChatMessageEntity
import com.example.ecosnap.data.local.ChatSessionDao
import com.example.ecosnap.data.local.ChatSessionEntity
import com.example.ecosnap.data.local.CollectionTicketDao
import com.example.ecosnap.data.local.CollectionTicketEntity
import com.example.ecosnap.data.local.TruckDao
import com.example.ecosnap.data.local.TruckEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class EcoSnapRepository(
    private val sessionDao: ChatSessionDao,
    private val messageDao: ChatMessageDao,
    private val ticketDao: CollectionTicketDao,
    private val truckDao: TruckDao,
    private val adminConfigDao: AdminConfigDao
) {
    // --- Chat Sessions & Messages (Scoped per ownerEmail) ---

    fun observeSessionsForOwner(ownerEmail: String): Flow<List<ChatSessionEntity>> =
        sessionDao.getAllSessions(ownerEmail)

    fun observeMessagesForSession(sessionId: Long): Flow<List<ChatMessageEntity>> =
        messageDao.observeMessagesForSession(sessionId)

    suspend fun getSessionById(sessionId: Long): ChatSessionEntity? =
        sessionDao.getSessionById(sessionId)

    suspend fun getAllSessionsOnce(): List<ChatSessionEntity> =
        sessionDao.getAllSessionsOnce()

    suspend fun createSession(
        ownerEmail: String,
        title: String,
        now: Long = System.currentTimeMillis()
    ): Long {
        return sessionDao.insertSession(
            ChatSessionEntity(
                ownerEmail = ownerEmail,
                title = title,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    suspend fun updateSessionMetadata(
        sessionId: Long,
        title: String,
        now: Long = System.currentTimeMillis()
    ) {
        sessionDao.updateSessionMetadata(sessionId, title, now)
    }

    suspend fun deleteSession(sessionId: Long) {
        sessionDao.deleteSession(sessionId)
    }

    suspend fun insertMessage(message: ChatMessageEntity): Long {
        val id = messageDao.insertMessage(message)
        sessionDao.touchSession(message.sessionId, message.timestamp)
        return id
    }

    // --- Collection Tickets (User-scoped vs Admin global) ---

    fun observeAllTickets(): Flow<List<CollectionTicketEntity>> = ticketDao.getAllTickets()

    fun observeTicketsForOwner(ownerEmail: String): Flow<List<CollectionTicketEntity>> =
        ticketDao.getTicketsForOwner(ownerEmail)

    fun observeActiveMapTickets(): Flow<List<CollectionTicketEntity>> = ticketDao.getActiveMapTickets()

    suspend fun insertTicket(ticket: CollectionTicketEntity) {
        ticketDao.insertTicket(ticket)
    }

    suspend fun getAllTicketsOnce(): List<CollectionTicketEntity> =
        ticketDao.getAllTicketsOnce()

    suspend fun updateTicketStatus(ticketId: String, status: String) {
        ticketDao.updateTicketStatus(ticketId, status)
    }

    suspend fun assignTruckToTicket(
        ticketId: String,
        truckId: String,
        scheduledDate: Long,
        status: String = CollectionTicketEntity.STATUS_TRUCK_ASSIGNED
    ) {
        ticketDao.assignTruckToTicket(ticketId, truckId, scheduledDate, status)
    }

    suspend fun markTicketResolved(ticketId: String) {
        ticketDao.markTicketResolved(ticketId)
    }

    // --- Fleet / Trucks ---

    fun observeAllTrucks(): Flow<List<TruckEntity>> = truckDao.observeAllTrucks()

    suspend fun getAllTrucksOnce(): List<TruckEntity> = truckDao.getAllTrucksOnce()

    suspend fun insertTruck(truck: TruckEntity) {
        truckDao.insertTruck(truck)
    }

    suspend fun updateTruckStatus(truckId: String, status: String) {
        truckDao.updateTruckStatus(truckId, status)
    }

    suspend fun deleteTruck(truckId: String) {
        truckDao.deleteTruck(truckId)
    }

    // --- Admin Config ---

    fun observeAdminConfig(): Flow<AdminConfigEntity> =
        adminConfigDao.observeConfig().map { it ?: AdminConfigEntity() }

    suspend fun getAdminConfigOnce(): AdminConfigEntity {
        val existing = adminConfigDao.getConfigOnce()
        if (existing != null) return existing
        val defaultConfig = AdminConfigEntity()
        adminConfigDao.upsertConfig(defaultConfig)
        return defaultConfig
    }

    suspend fun saveAdminConfig(config: AdminConfigEntity) {
        adminConfigDao.upsertConfig(config.copy(id = AdminConfigEntity.SINGLETON_ID))
    }
}
