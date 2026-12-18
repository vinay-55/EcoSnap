package com.example.ecosnap

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.ecosnap.data.local.AdminConfigEntity
import com.example.ecosnap.data.local.CollectionTicketEntity
import com.example.ecosnap.data.local.TruckEntity
import com.example.ecosnap.databinding.ActivityAdminDashboardBinding
import com.example.ecosnap.databinding.DialogAssignTruckBinding
import com.example.ecosnap.databinding.ItemConfigWeightBinding
import com.example.ecosnap.domain.ZoneClusterEngine
import com.example.ecosnap.ui.AdminTicketsAdapter
import com.example.ecosnap.ui.AdminViewModel
import com.example.ecosnap.ui.FleetTrucksAdapter
import com.example.ecosnap.ui.ZoneClustersAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch
import java.util.Locale

class AdminDashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminDashboardBinding

    private val viewModel: AdminViewModel by viewModels {
        val app = application as EcoSnapApplication
        AdminViewModel.Factory(app.repository, app.ruleRegistry)
    }

    private lateinit var ticketsAdapter: AdminTicketsAdapter
    private lateinit var zoneClustersAdapter: ZoneClustersAdapter
    private lateinit var fleetAdapter: FleetTrucksAdapter

    private val weightConfigRows = mutableListOf<Pair<String, ItemConfigWeightBinding>>()
    private var configFieldsPopulatedForHash: Int? = null
    private var latestTrucks: List<TruckEntity> = emptyList()
    private var latestDispatchDays: Int = AdminConfigEntity.DEFAULT_DISPATCH_DEADLINE_DAYS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Strict Access Guard: Admin Mode only
        val app = application as EcoSnapApplication
        if (!app.sessionRoleManager.isAdmin()) {
            Toast.makeText(this, "Admin access required", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        enableEdgeToEdge()
        binding = ActivityAdminDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        binding.toolbarAdminDashboard.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbarAdminDashboard.setNavigationOnClickListener { finish() }

        binding.btnOpenLiveMap.setOnClickListener {
            startActivity(Intent(this, AdminMapActivity::class.java))
        }

        setupTabs()
        setupTicketFiltersAndList()
        setupZonesList()
        setupFleetSection()
        setupConfigSection()
        observeUiState()
    }

    override fun onResume() {
        super.onResume()
        val app = application as EcoSnapApplication
        if (!app.sessionRoleManager.isAdmin()) {
            finish()
        }
    }

    private fun setupTabs() {
        binding.tabLayoutAdmin.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val pos = tab.position
                binding.tabTicketsContainer.visibility = if (pos == 0) View.VISIBLE else View.GONE
                binding.tabZonesContainer.visibility = if (pos == 1) View.VISIBLE else View.GONE
                binding.tabFleetContainer.visibility = if (pos == 2) View.VISIBLE else View.GONE
                binding.tabConfigContainer.visibility = if (pos == 3) View.VISIBLE else View.GONE
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun setupTicketFiltersAndList() {
        val statusOptions = listOf(AdminViewModel.FILTER_ALL) + CollectionTicketEntity.ALL_STATUSES
        binding.actvFilterStatus.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, statusOptions)
        )
        binding.actvFilterStatus.setOnItemClickListener { _, _, position, _ ->
            viewModel.setStatusFilter(statusOptions[position])
        }

        val categoryOptions = listOf(AdminViewModel.FILTER_ALL) +
            viewModel.allWasteRules.map { it.shortLabel }
        binding.actvFilterCategory.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, categoryOptions)
        )
        binding.actvFilterCategory.setOnItemClickListener { _, _, position, _ ->
            viewModel.setCategoryFilter(categoryOptions[position])
        }

        ticketsAdapter = AdminTicketsAdapter(
            onCycleStatusClick = { ticket -> showStatusPickerDialog(ticket) },
            onResolveClick = { ticket ->
                viewModel.resolveTicket(ticket.ticketId)
                Toast.makeText(this, "${ticket.ticketId} marked Resolved", Toast.LENGTH_SHORT).show()
            }
        )
        binding.rvAdminTickets.apply {
            layoutManager = LinearLayoutManager(this@AdminDashboardActivity)
            adapter = ticketsAdapter
        }
    }

    private fun showStatusPickerDialog(ticket: CollectionTicketEntity) {
        val statuses = CollectionTicketEntity.ALL_STATUSES.toTypedArray()
        val checkedIdx = statuses.indexOf(ticket.status).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Update Status (${ticket.ticketId})")
            .setSingleChoiceItems(statuses, checkedIdx) { dialog, which ->
                val chosen = statuses[which]
                viewModel.updateTicketStatus(ticket.ticketId, chosen)
                Toast.makeText(this, "${ticket.ticketId} -> $chosen", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupZonesList() {
        zoneClustersAdapter = ZoneClustersAdapter(
            dispatchDeadlineDaysProvider = { latestDispatchDays },
            onScheduleZoneClick = { cluster -> showAssignTruckDialog(cluster) }
        )
        binding.rvZoneClusters.apply {
            layoutManager = LinearLayoutManager(this@AdminDashboardActivity)
            adapter = zoneClustersAdapter
        }
    }

    private fun showAssignTruckDialog(cluster: ZoneClusterEngine.WasteZoneCluster) {
        val availableTrucks = latestTrucks.filter { it.status == TruckEntity.STATUS_AVAILABLE }
        val candidates = availableTrucks.ifEmpty { latestTrucks }

        if (candidates.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("No Fleet Trucks Registered")
                .setMessage("Please add a truck and driver in the Fleet & Drivers tab before scheduling a zone dispatch.")
                .setPositiveButton("Go to Fleet") { _, _ ->
                    binding.tabLayoutAdmin.getTabAt(2)?.select()
                }
                .setNegativeButton("Close", null)
                .show()
            return
        }

        val dialogBinding = DialogAssignTruckBinding.inflate(layoutInflater)
        dialogBinding.tvAssignZoneSummary.text =
            "${cluster.clusterId} • ${cluster.tickets.size} ticket(s) • ${cluster.totalWeightKg} kg (${cluster.categoryBreakdown})"

        val truckLabels = candidates.map {
            "${it.truckId} • ${it.vehicleNumber} (${it.driverName}) [${it.status}]"
        }
        dialogBinding.actvDialogTruck.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, truckLabels)
        )
        dialogBinding.actvDialogTruck.setText(truckLabels.first(), false)

        val dayOptions = listOf(
            "Tomorrow (+1 day)" to 1L,
            "In 2 Days (+2 days)" to 2L,
            "In 3 Days (+3 days)" to 3L,
            "Within 7 Days (+7 days)" to 7L
        )
        dialogBinding.actvDialogPickupWindow.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, dayOptions.map { it.first })
        )
        dialogBinding.actvDialogPickupWindow.setText(dayOptions.first().first, false)

        MaterialAlertDialogBuilder(this)
            .setTitle("Confirm Zone Truck Dispatch")
            .setView(dialogBinding.root)
            .setPositiveButton("Confirm & Assign") { _, _ ->
                val chosenLabel = dialogBinding.actvDialogTruck.text?.toString().orEmpty()
                val chosenTruck = candidates.firstOrNull { chosenLabel.startsWith(it.truckId) }
                    ?: candidates.first()

                val chosenWindow = dialogBinding.actvDialogPickupWindow.text?.toString().orEmpty()
                val daysOffset = dayOptions.firstOrNull { it.first == chosenWindow }?.second ?: 1L
                val scheduledMs = System.currentTimeMillis() + daysOffset * 24L * 60L * 60L * 1000L

                viewModel.assignTruckToZone(cluster, chosenTruck.truckId, scheduledMs)
                Toast.makeText(
                    this,
                    "Assigned ${chosenTruck.vehicleNumber} to ${cluster.tickets.size} ticket(s) in ${cluster.clusterId}",
                    Toast.LENGTH_LONG
                ).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupFleetSection() {
        fleetAdapter = FleetTrucksAdapter { truck ->
            viewModel.cycleTruckStatus(truck)
        }
        binding.rvFleetTrucks.apply {
            layoutManager = LinearLayoutManager(this@AdminDashboardActivity)
            adapter = fleetAdapter
        }

        binding.btnAddTruck.setOnClickListener {
            binding.tilVehicleNumber.error = null
            binding.tilDriverName.error = null
            binding.tilDriverPhone.error = null
            binding.tilAssignedZone.error = null

            val vehicle = binding.etVehicleNumber.text?.toString()?.trim().orEmpty()
            val driver = binding.etDriverName.text?.toString()?.trim().orEmpty()
            val phone = binding.etDriverPhone.text?.toString()?.trim().orEmpty()
            val zone = binding.etAssignedZone.text?.toString()?.trim().orEmpty()

            var hasError = false
            if (vehicle.length < 4) {
                binding.tilVehicleNumber.error = "Enter vehicle plate"
                hasError = true
            }
            if (driver.length < 2) {
                binding.tilDriverName.error = "Enter driver name"
                hasError = true
            }
            if (phone.filter { it.isDigit() }.length < 7) {
                binding.tilDriverPhone.error = "Enter valid phone"
                hasError = true
            }
            if (zone.isEmpty()) {
                binding.tilAssignedZone.error = "Enter assigned zone"
                hasError = true
            }

            if (!hasError) {
                viewModel.addTruck(vehicle, driver, phone, zone)
                binding.etVehicleNumber.text?.clear()
                binding.etDriverName.text?.clear()
                binding.etDriverPhone.text?.clear()
                binding.etAssignedZone.text?.clear()
                Toast.makeText(this, "Truck $vehicle added to Room fleet", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setupConfigSection() {
        binding.layoutMinWeightsContainer.removeAllViews()
        weightConfigRows.clear()

        for (rule in viewModel.allWasteRules.filter { it.isPickupEligible }) {
            val rowBinding = ItemConfigWeightBinding.inflate(
                layoutInflater,
                binding.layoutMinWeightsContainer,
                false
            )
            rowBinding.tvConfigCategoryName.text = rule.shortLabel
            val dotColor = try {
                Color.parseColor(rule.colorHex)
            } catch (_: Exception) {
                Color.parseColor("#40916C")
            }
            rowBinding.viewConfigDot.backgroundTintList = ColorStateList.valueOf(dotColor)
            binding.layoutMinWeightsContainer.addView(rowBinding.root)
            weightConfigRows.add(rule.id to rowBinding)
        }

        binding.btnSaveConfig.setOnClickListener {
            val threshold = binding.etDemandThreshold.text?.toString()?.toIntOrNull()
                ?: AdminConfigEntity.DEFAULT_DEMAND_THRESHOLD
            val deadlineDays = binding.etDispatchDeadlineDays.text?.toString()?.toIntOrNull()
                ?: AdminConfigEntity.DEFAULT_DISPATCH_DEADLINE_DAYS

            val overrides = LinkedHashMap<String, Float>()
            for ((ruleId, rowBinding) in weightConfigRows) {
                val parsed = rowBinding.etConfigMinWeight.text?.toString()?.toFloatOrNull()
                if (parsed != null && parsed > 0f) {
                    overrides[ruleId] = parsed
                }
            }
            viewModel.saveConfiguration(threshold, deadlineDays, overrides)
            Toast.makeText(
                this,
                "Configuration saved — user ticket rules updated immediately",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    latestTrucks = state.trucks
                    latestDispatchDays = state.config.dispatchDeadlineDays

                    // KPI Cards
                    val kpis = state.kpis
                    binding.tvKpiTotalTickets.text = kpis.totalTickets.toString()
                    binding.tvKpiPending.text = kpis.pendingTickets.toString()
                    binding.tvKpiScheduled.text = kpis.scheduledOrApproved.toString()
                    binding.tvKpiResolved.text = kpis.resolvedOrCompleted.toString()
                    binding.tvKpiTotalWeight.text = if (kpis.totalWeightKg % 1.0f == 0f) {
                        "${kpis.totalWeightKg.toInt()} kg"
                    } else {
                        String.format(Locale.US, "%.1f kg", kpis.totalWeightKg)
                    }
                    binding.tvKpiTrucks.text = kpis.availableTrucks.toString()
                    binding.tvKpiHotspots.text = kpis.highDemandZones.toString()

                    // Tickets Tab
                    ticketsAdapter.submitList(state.filteredTickets)
                    binding.tvEmptyAdminTickets.visibility =
                        if (state.filteredTickets.isEmpty()) View.VISIBLE else View.GONE

                    // Zones Tab
                    zoneClustersAdapter.submitList(state.zoneClusters)
                    binding.tvEmptyZones.visibility =
                        if (state.zoneClusters.isEmpty()) View.VISIBLE else View.GONE

                    // Fleet Tab
                    fleetAdapter.submitList(state.trucks)
                    binding.tvEmptyFleet.visibility =
                        if (state.trucks.isEmpty()) View.VISIBLE else View.GONE

                    // Config Tab (sync fields when Room config changes)
                    val cfgHash = state.config.hashCode()
                    if (configFieldsPopulatedForHash != cfgHash) {
                        configFieldsPopulatedForHash = cfgHash
                        binding.etDemandThreshold.setText(state.config.demandTicketThreshold.toString())
                        binding.etDispatchDeadlineDays.setText(state.config.dispatchDeadlineDays.toString())

                        for ((ruleId, rowBinding) in weightConfigRows) {
                            val effective = viewModel.ruleRegistry.getEffectiveMinWeightKg(
                                categoryOrId = ruleId,
                                overridesJson = state.config.minWeightOverridesJson
                            )
                            val formatted = if (effective % 1.0f == 0f) {
                                effective.toInt().toString()
                            } else {
                                effective.toString()
                            }
                            rowBinding.etConfigMinWeight.setText(formatted)
                        }
                    }
                }
            }
        }
    }
}
