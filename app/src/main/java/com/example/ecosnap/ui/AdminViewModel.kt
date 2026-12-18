package com.example.ecosnap.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ecosnap.data.local.AdminConfigEntity
import com.example.ecosnap.data.local.CollectionTicketEntity
import com.example.ecosnap.data.local.TruckEntity
import com.example.ecosnap.data.model.WasteRule
import com.example.ecosnap.data.repository.EcoSnapRepository
import com.example.ecosnap.domain.ZoneClusterEngine
import com.example.ecosnap.ml.WasteRuleRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AdminViewModel(
    private val repository: EcoSnapRepository,
    val ruleRegistry: WasteRuleRegistry
) : ViewModel() {

    data class AdminKpis(
        val totalTickets: Int = 0,
        val pendingTickets: Int = 0,
        val scheduledOrApproved: Int = 0,
        val resolvedOrCompleted: Int = 0,
        val totalWeightKg: Float = 0f,
        val availableTrucks: Int = 0,
        val highDemandZones: Int = 0
    )

    data class DashboardUiState(
        val kpis: AdminKpis = AdminKpis(),
        val filteredTickets: List<CollectionTicketEntity> = emptyList(),
        val zoneClusters: List<ZoneClusterEngine.WasteZoneCluster> = emptyList(),
        val trucks: List<TruckEntity> = emptyList(),
        val config: AdminConfigEntity = AdminConfigEntity(),
        val statusFilter: String = FILTER_ALL,
        val categoryFilter: String = FILTER_ALL
    )

    private val _statusFilter = MutableStateFlow(FILTER_ALL)
    private val _categoryFilter = MutableStateFlow(FILTER_ALL)

    val allWasteRules: List<WasteRule> = ruleRegistry.getAllRules()

    val uiState: StateFlow<DashboardUiState> = combine(
        repository.observeAllTickets(),
        repository.observeAllTrucks(),
        repository.observeAdminConfig(),
        _statusFilter,
        _categoryFilter
    ) { allTickets, trucks, config, statusFilter, categoryFilter ->
        val activeTickets = allTickets.filter {
            it.status !in listOf(
                CollectionTicketEntity.STATUS_RESOLVED,
                CollectionTicketEntity.STATUS_COMPLETED,
                CollectionTicketEntity.STATUS_REJECTED
            )
        }
        val clusters = ZoneClusterEngine.clusterTickets(
            activeTickets = activeTickets,
            demandThreshold = config.demandTicketThreshold,
            dispatchDeadlineDays = config.dispatchDeadlineDays
        )

        val pendingCount = allTickets.count {
            it.status == CollectionTicketEntity.STATUS_SUBMITTED ||
                it.status == CollectionTicketEntity.STATUS_PENDING_VERIFICATION
        }
        val scheduledCount = allTickets.count {
            it.status == CollectionTicketEntity.STATUS_APPROVED ||
                it.status == CollectionTicketEntity.STATUS_SCHEDULED ||
                it.status == CollectionTicketEntity.STATUS_TRUCK_ASSIGNED
        }
        val resolvedCount = allTickets.count {
            it.status == CollectionTicketEntity.STATUS_RESOLVED ||
                it.status == CollectionTicketEntity.STATUS_COMPLETED ||
                it.status == CollectionTicketEntity.STATUS_COLLECTED
        }
        val totalWeight = allTickets.sumOf { it.estimatedWeightKg.toDouble() }.toFloat()
        val availTrucks = trucks.count { it.status == TruckEntity.STATUS_AVAILABLE }
        val highDemandCount = clusters.count { it.isHighDemand }

        val filtered = allTickets.filter { ticket ->
            val statusMatches = statusFilter == FILTER_ALL ||
                ticket.status.equals(statusFilter, ignoreCase = true)
            val categoryMatches = categoryFilter == FILTER_ALL ||
                ticket.category.contains(categoryFilter, ignoreCase = true)
            statusMatches && categoryMatches
        }

        DashboardUiState(
            kpis = AdminKpis(
                totalTickets = allTickets.size,
                pendingTickets = pendingCount,
                scheduledOrApproved = scheduledCount,
                resolvedOrCompleted = resolvedCount,
                totalWeightKg = totalWeight,
                availableTrucks = availTrucks,
                highDemandZones = highDemandCount
            ),
            filteredTickets = filtered,
            zoneClusters = clusters,
            trucks = trucks,
            config = config,
            statusFilter = statusFilter,
            categoryFilter = categoryFilter
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardUiState())

    fun setStatusFilter(status: String) {
        _statusFilter.value = status
    }

    fun setCategoryFilter(category: String) {
        _categoryFilter.value = category
    }

    fun updateTicketStatus(ticketId: String, newStatus: String) {
        viewModelScope.launch {
            repository.updateTicketStatus(ticketId, newStatus)
        }
    }

    fun resolveTicket(ticketId: String) {
        viewModelScope.launch {
            repository.markTicketResolved(ticketId)
        }
    }

    fun assignTruckToZone(
        cluster: ZoneClusterEngine.WasteZoneCluster,
        truckId: String,
        scheduledDateMs: Long
    ) {
        viewModelScope.launch {
            for (ticket in cluster.tickets) {
                repository.assignTruckToTicket(
                    ticketId = ticket.ticketId,
                    truckId = truckId,
                    scheduledDate = scheduledDateMs,
                    status = CollectionTicketEntity.STATUS_TRUCK_ASSIGNED
                )
            }
            repository.updateTruckStatus(truckId, TruckEntity.STATUS_EN_ROUTE)
        }
    }

    fun addTruck(
        vehicleNumber: String,
        driverName: String,
        driverPhone: String,
        assignedZone: String
    ) {
        viewModelScope.launch {
            val existing = repository.getAllTrucksOnce()
            val nextNum = existing.size + 1
            var truckId = "TRK-%02d".format(nextNum)
            val existingIds = existing.map { it.truckId }.toHashSet()
            var suffix = nextNum
            while (truckId in existingIds) {
                suffix++
                truckId = "TRK-%02d".format(suffix)
            }
            repository.insertTruck(
                TruckEntity(
                    truckId = truckId,
                    vehicleNumber = vehicleNumber.trim().uppercase(),
                    driverName = driverName.trim(),
                    driverPhone = driverPhone.trim(),
                    assignedZone = assignedZone.trim(),
                    status = TruckEntity.STATUS_AVAILABLE
                )
            )
        }
    }

    fun cycleTruckStatus(truck: TruckEntity) {
        val statuses = TruckEntity.ALL_STATUSES
        val currentIdx = statuses.indexOf(truck.status)
        val nextStatus = statuses[(currentIdx + 1) % statuses.size]
        viewModelScope.launch {
            repository.updateTruckStatus(truck.truckId, nextStatus)
        }
    }

    fun saveConfiguration(
        demandThreshold: Int,
        dispatchDeadlineDays: Int,
        weightOverrides: Map<String, Float>
    ) {
        viewModelScope.launch {
            val json = ruleRegistry.encodeMinWeightOverrides(weightOverrides)
            repository.saveAdminConfig(
                AdminConfigEntity(
                    id = AdminConfigEntity.SINGLETON_ID,
                    demandTicketThreshold = demandThreshold.coerceAtLeast(1),
                    dispatchDeadlineDays = dispatchDeadlineDays.coerceAtLeast(1),
                    minWeightOverridesJson = json
                )
            )
        }
    }

    class Factory(
        private val repository: EcoSnapRepository,
        private val ruleRegistry: WasteRuleRegistry
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AdminViewModel(repository, ruleRegistry) as T
        }
    }

    companion object {
        const val FILTER_ALL = "All"
    }
}
