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
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AdminMapViewModel(
    private val repository: EcoSnapRepository,
    ruleRegistry: WasteRuleRegistry
) : ViewModel() {

    data class MapUiState(
        val filteredTickets: List<CollectionTicketEntity> = emptyList(),
        val highDemandClusters: List<ZoneClusterEngine.WasteZoneCluster> = emptyList(),
        val allClusters: List<ZoneClusterEngine.WasteZoneCluster> = emptyList(),
        val trucks: List<TruckEntity> = emptyList(),
        val config: AdminConfigEntity = AdminConfigEntity(),
        val selectedCategoryFilter: String = FILTER_ALL
    )

    private val _selectedCategoryFilter = MutableStateFlow(FILTER_ALL)
    val selectedCategoryFilter: StateFlow<String> = _selectedCategoryFilter.asStateFlow()

    val wasteRules: List<WasteRule> = ruleRegistry.getAllRules()

    val uiState: StateFlow<MapUiState> = combine(
        repository.observeActiveMapTickets(),
        repository.observeAllTrucks(),
        repository.observeAdminConfig(),
        _selectedCategoryFilter
    ) { activeTickets, trucks, config, filter ->
        val filtered = if (filter == FILTER_ALL) {
            activeTickets
        } else {
            activeTickets.filter {
                it.category.equals(filter, ignoreCase = true) ||
                    it.category.contains(filter, ignoreCase = true)
            }
        }
        val clusters = ZoneClusterEngine.clusterTickets(
            activeTickets = filtered,
            demandThreshold = config.demandTicketThreshold,
            dispatchDeadlineDays = config.dispatchDeadlineDays
        )
        MapUiState(
            filteredTickets = filtered,
            highDemandClusters = clusters.filter { it.isHighDemand },
            allClusters = clusters,
            trucks = trucks,
            config = config,
            selectedCategoryFilter = filter
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MapUiState())

    fun setCategoryFilter(filter: String) {
        _selectedCategoryFilter.value = filter
    }

    fun updateTicketStatus(ticketId: String, newStatus: String) {
        viewModelScope.launch {
            repository.updateTicketStatus(ticketId, newStatus)
        }
    }

    fun assignTruck(ticketId: String, truckId: String, scheduledDateMs: Long) {
        viewModelScope.launch {
            repository.assignTruckToTicket(
                ticketId = ticketId,
                truckId = truckId,
                scheduledDate = scheduledDateMs,
                status = CollectionTicketEntity.STATUS_TRUCK_ASSIGNED
            )
            repository.updateTruckStatus(truckId, TruckEntity.STATUS_EN_ROUTE)
        }
    }

    fun resolveTicket(ticketId: String) {
        viewModelScope.launch {
            repository.markTicketResolved(ticketId)
        }
    }

    class Factory(
        private val repository: EcoSnapRepository,
        private val ruleRegistry: WasteRuleRegistry
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AdminMapViewModel(repository, ruleRegistry) as T
        }
    }

    companion object {
        const val FILTER_ALL = "All"
    }
}
