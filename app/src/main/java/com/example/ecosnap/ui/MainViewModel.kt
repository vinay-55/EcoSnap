package com.example.ecosnap.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ecosnap.auth.SessionRoleManager
import com.example.ecosnap.data.local.AdminConfigEntity
import com.example.ecosnap.data.local.ChatMessageEntity
import com.example.ecosnap.data.local.ChatSessionEntity
import com.example.ecosnap.data.local.CollectionTicketEntity
import com.example.ecosnap.data.model.WasteAnalysisResult
import com.example.ecosnap.data.model.WasteRule
import com.example.ecosnap.data.repository.EcoSnapRepository
import com.example.ecosnap.diagnostics.SystemHealthCheck
import com.example.ecosnap.ml.WasteAnalyzer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val repository: EcoSnapRepository,
    private val wasteAnalyzer: WasteAnalyzer,
    private val healthCheck: SystemHealthCheck,
    private val roleManager: SessionRoleManager
) : ViewModel() {

    // Always starts as null on app launch -> fresh blank "New Chat" screen
    private val _activeSessionId = MutableStateFlow<Long?>(null)
    val activeSessionId: StateFlow<Long?> = _activeSessionId.asStateFlow()

    private val _activeSessionTitle = MutableStateFlow("New Chat")
    val activeSessionTitle: StateFlow<String> = _activeSessionTitle.asStateFlow()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _errorEvent = MutableStateFlow<String?>(null)
    val errorEvent: StateFlow<String?> = _errorEvent.asStateFlow()

    val sessionState: StateFlow<SessionRoleManager.SessionState> = roleManager.sessionState

    val roleState: StateFlow<SessionRoleManager.Role> = roleManager.roleState

    val adminConfig: StateFlow<AdminConfigEntity> = repository.observeAdminConfig()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AdminConfigEntity())

    val sessions: StateFlow<List<ChatSessionEntity>> = roleManager.ownerEmailFlow
        .flatMapLatest { ownerEmail ->
            repository.observeSessionsForOwner(ownerEmail)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tickets: StateFlow<List<CollectionTicketEntity>> = roleManager.sessionState
        .flatMapLatest { session ->
            if (session.role == SessionRoleManager.Role.ADMIN) {
                repository.observeAllTickets()
            } else {
                repository.observeTicketsForOwner(roleManager.currentUserEmail())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeMessages: StateFlow<List<ChatMessageEntity>> = _activeSessionId
        .flatMapLatest { sessionId ->
            if (sessionId == null) {
                flowOf(emptyList())
            } else {
                repository.observeMessagesForSession(sessionId)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val connectivityState: StateFlow<SystemHealthCheck.ConnectivityStatus> =
        healthCheck.connectivityState

    val healthReport: StateFlow<SystemHealthCheck.HealthReport?> =
        healthCheck.latestReport

    val allWasteRules: List<WasteRule> = wasteAnalyzer.ruleRegistry.getAllRules()

    init {
        runHealthDiagnostics()
        viewModelScope.launch {
            var lastOwner = roleManager.currentUserEmail()
            roleManager.ownerEmailFlow.collect { newOwner ->
                if (newOwner != lastOwner) {
                    lastOwner = newOwner
                    startNewChat()
                }
            }
        }
    }

    fun runHealthDiagnostics() {
        viewModelScope.launch {
            healthCheck.runFullDiagnostics()
        }
    }

    fun signOut(context: Context, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            roleManager.signOut(context)
            onComplete()
        }
    }

    fun startNewChat() {
        _activeSessionId.value = null
        _activeSessionTitle.value = "New Chat"
    }

    fun openSession(session: ChatSessionEntity) {
        _activeSessionId.value = session.sessionId
        _activeSessionTitle.value = session.title
    }

    fun deleteSession(session: ChatSessionEntity) {
        viewModelScope.launch {
            repository.deleteSession(session.sessionId)
            if (_activeSessionId.value == session.sessionId) {
                startNewChat()
            }
        }
    }

    fun sendWasteQuery(userText: String?, imageUri: Uri?) {
        val trimmed = userText?.trim().orEmpty()
        if (trimmed.isEmpty() && imageUri == null) return
        if (_isAnalyzing.value) return

        viewModelScope.launch {
            _isAnalyzing.value = true
            try {
                val liveConfig = repository.getAdminConfigOnce()
                val result = wasteAnalyzer.analyze(
                    userText = trimmed.ifEmpty { null },
                    imageUri = imageUri,
                    minWeightOverridesJson = liveConfig.minWeightOverridesJson
                )
                persistInteraction(
                    userDisplayText = trimmed.ifEmpty { "Scanned waste photo" },
                    userImagePath = result.savedImagePath,
                    result = result
                )
            } catch (e: Exception) {
                _errorEvent.value = "Could not analyze input: ${e.message ?: "Unknown error"}"
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    fun selectManualCategory(rule: WasteRule) {
        if (_isAnalyzing.value) return
        viewModelScope.launch {
            val liveConfig = repository.getAdminConfigOnce()
            val result = wasteAnalyzer.analyzeDirectCategorySelection(
                rule = rule,
                minWeightOverridesJson = liveConfig.minWeightOverridesJson
            )
            persistInteraction(
                userDisplayText = "Category selected: ${rule.shortLabel}",
                userImagePath = null,
                result = result
            )
        }
    }

    fun getLiveMinWeightKg(categoryName: String, fallbackWeight: Float): Float {
        return wasteAnalyzer.ruleRegistry.getEffectiveMinWeightKg(
            categoryOrId = categoryName,
            overridesJson = adminConfig.value.minWeightOverridesJson,
            fallbackWeight = fallbackWeight
        )
    }

    suspend fun fetchLiveMinWeightKg(categoryName: String, fallbackWeight: Float): Float {
        val liveConfig = repository.getAdminConfigOnce()
        return wasteAnalyzer.ruleRegistry.getEffectiveMinWeightKg(
            categoryOrId = categoryName,
            overridesJson = liveConfig.minWeightOverridesJson,
            fallbackWeight = fallbackWeight
        )
    }

    private suspend fun persistInteraction(
        userDisplayText: String,
        userImagePath: String?,
        result: WasteAnalysisResult
    ) {
        val now = System.currentTimeMillis()
        var sessionId = _activeSessionId.value
        if (sessionId == null) {
            sessionId = repository.createSession(
                ownerEmail = roleManager.currentUserEmail(),
                title = result.suggestedSessionTitle,
                now = now
            )
            _activeSessionId.value = sessionId
            _activeSessionTitle.value = result.suggestedSessionTitle
        } else if (result.rule != null &&
            (_activeSessionTitle.value == "Waste Photo Scan" || _activeSessionTitle.value == "Waste Disposal Check")
        ) {
            repository.updateSessionMetadata(sessionId, result.suggestedSessionTitle, now)
            _activeSessionTitle.value = result.suggestedSessionTitle
        }

        repository.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                sender = "USER",
                textContent = userDisplayText,
                imagePath = userImagePath,
                timestamp = now
            )
        )

        repository.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                sender = "AI",
                textContent = result.responseText,
                imagePath = null,
                detectedCategory = result.rule?.category,
                categoryColorHex = result.rule?.colorHex,
                confidence = result.confidence,
                minWeightKg = result.rule?.minWeightKg,
                isEligible = result.rule?.isPickupEligible ?: false,
                isTier1Verified = result.isTier1Verified,
                isLowConfidence = result.isLowConfidence,
                timestamp = now + 1
            )
        )
    }

    fun raiseCollectionTicket(
        sourceMessage: ChatMessageEntity,
        userName: String,
        phoneNumber: String,
        weightKg: Float,
        address: String,
        latitude: Double,
        longitude: Double,
        imagePath: String?,
        onCreated: (CollectionTicketEntity) -> Unit
    ) {
        viewModelScope.launch {
            val sessionId = _activeSessionId.value ?: sourceMessage.sessionId
            val category = sourceMessage.detectedCategory ?: "Recyclable Waste"
            val colorHex = sourceMessage.categoryColorHex ?: "#40916C"
            val now = System.currentTimeMillis()
            val ticketId = generateUniqueTicketId()

            val ticket = CollectionTicketEntity(
                ticketId = ticketId,
                sessionId = sessionId,
                ownerEmail = roleManager.currentUserEmail(),
                userName = userName.trim().ifEmpty { "EcoSnap User" },
                phoneNumber = phoneNumber.trim(),
                category = category,
                categoryColorHex = colorHex,
                imagePath = imagePath,
                estimatedWeightKg = weightKg,
                address = address.trim(),
                latitude = latitude,
                longitude = longitude,
                status = CollectionTicketEntity.STATUS_SUBMITTED,
                assignedTruckId = null,
                scheduledDate = null,
                createdAt = now
            )
            repository.insertTicket(ticket)

            val weightLabel = if (weightKg % 1.0f == 0f) weightKg.toInt().toString() else weightKg.toString()
            repository.insertMessage(
                ChatMessageEntity(
                    sessionId = sessionId,
                    sender = "AI",
                    textContent = buildString {
                        append("Collection Ticket Confirmed: $ticketId\n")
                        append("• Category: $category\n")
                        append("• Estimated Weight: $weightLabel kg\n")
                        append("• GPS Pinned: Verified locally\n")
                        append("• Status: Submitted (Saved locally in Room)")
                    },
                    detectedCategory = category,
                    categoryColorHex = colorHex,
                    confidence = 1.0f,
                    minWeightKg = sourceMessage.minWeightKg,
                    isEligible = false,
                    isTier1Verified = true,
                    isLowConfidence = false,
                    timestamp = now
                )
            )
            onCreated(ticket)
        }
    }

    fun extractWeightFromText(text: String?): Float? =
        wasteAnalyzer.ruleRegistry.extractEstimatedWeightKg(text)

    fun clearErrorEvent() {
        _errorEvent.value = null
    }

    private suspend fun generateUniqueTicketId(): String {
        val existingIds = repository.getAllTicketsOnce().map { it.ticketId }.toHashSet()
        repeat(20) {
            val suffix = Random.nextInt(1000, 10000)
            val candidate = "ECO-2026-$suffix"
            if (candidate !in existingIds) return candidate
        }
        return "ECO-2026-${System.currentTimeMillis() % 100000}"
    }

    class Factory(
        private val repository: EcoSnapRepository,
        private val wasteAnalyzer: WasteAnalyzer,
        private val healthCheck: SystemHealthCheck,
        private val roleManager: SessionRoleManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(repository, wasteAnalyzer, healthCheck, roleManager) as T
        }
    }
}
