package com.example.ecosnap

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.bumptech.glide.Glide
import com.example.ecosnap.data.local.AdminConfigEntity
import com.example.ecosnap.data.local.CollectionTicketEntity
import com.example.ecosnap.data.local.TruckEntity
import com.example.ecosnap.databinding.ActivityAdminMapBinding
import com.example.ecosnap.databinding.BottomSheetTicketDetailBinding
import com.example.ecosnap.domain.ZoneClusterEngine
import com.example.ecosnap.ui.AdminMapViewModel
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import androidx.preference.PreferenceManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdminMapActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminMapBinding

    private val viewModel: AdminMapViewModel by viewModels {
        val app = application as EcoSnapApplication
        AdminMapViewModel.Factory(app.repository, app.ruleRegistry)
    }

    private var hasPerformedInitialZoom = false
    private var tileSourceIndex = 0

    private val esriStreetTileSource = object : OnlineTileSourceBase(
        "EsriWorldStreet",
        0,
        19,
        256,
        ".png",
        arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/")
    ) {
        override fun getTileURLString(pMapTileIndex: Long): String {
            val zoom = MapTileIndex.getZoom(pMapTileIndex)
            val x = MapTileIndex.getX(pMapTileIndex)
            val y = MapTileIndex.getY(pMapTileIndex)
            return "$baseUrl$zoom/$y/$x"
        }
    }

    private val esriImageryTileSource = object : OnlineTileSourceBase(
        "EsriWorldImagery",
        0,
        19,
        256,
        ".jpg",
        arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/")
    ) {
        override fun getTileURLString(pMapTileIndex: Long): String {
            val zoom = MapTileIndex.getZoom(pMapTileIndex)
            val x = MapTileIndex.getX(pMapTileIndex)
            val y = MapTileIndex.getY(pMapTileIndex)
            return "$baseUrl$zoom/$y/$x"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Initialize osmdroid strictly BEFORE super.onCreate() and setContentView()
        val osmConfig = Configuration.getInstance()
        osmConfig.load(
            applicationContext,
            PreferenceManager.getDefaultSharedPreferences(applicationContext)
        )
        osmConfig.userAgentValue =
            "EcoSnapHackathonApp/1.0 (${applicationContext.packageName}; contact: toexploreall@gmail.com)"
        osmConfig.osmdroidBasePath = File(cacheDir, "osmdroid").apply { mkdirs() }
        osmConfig.osmdroidTileCache = File(osmConfig.osmdroidBasePath, "tiles").apply { mkdirs() }

        super.onCreate(savedInstanceState)

        // Strict Access Guard: Admin Mode only
        val app = application as EcoSnapApplication
        if (!app.sessionRoleManager.isAdmin()) {
            Toast.makeText(this, "Admin access required", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        enableEdgeToEdge()
        binding = ActivityAdminMapBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        binding.toolbarAdminMap.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbarAdminMap.setNavigationOnClickListener { finish() }

        setupMapView()
        setupCategoryChips()
        observeMapState()
    }

    override fun onResume() {
        super.onResume()
        val app = application as EcoSnapApplication
        if (!app.sessionRoleManager.isAdmin()) {
            finish()
            return
        }
        binding.mapView.onResume()
    }

    override fun onPause() {
        binding.mapView.onPause()
        super.onPause()
    }

    private fun setupMapView() {
        val tileSources = listOf(
            "Esri" to esriStreetTileSource,
            "Satellite" to esriImageryTileSource,
            "OSM" to TileSourceFactory.MAPNIK
        )
        binding.mapView.apply {
            setTileSource(tileSources[tileSourceIndex].second)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(14.0)
            controller.setCenter(GeoPoint(12.9716, 77.5946))
        }
        binding.btnSwitchTileSource.text = "Map: ${tileSources[tileSourceIndex].first}"
        binding.btnSwitchTileSource.setOnClickListener {
            tileSourceIndex = (tileSourceIndex + 1) % tileSources.size
            val (label, source) = tileSources[tileSourceIndex]
            binding.mapView.setTileSource(source)
            binding.mapView.invalidate()
            binding.btnSwitchTileSource.text = "Map: $label"
        }
    }

    private fun setupCategoryChips() {
        val chipGroup = binding.chipGroupMapCategories
        chipGroup.removeAllViews()

        val filterItems = mutableListOf(AdminMapViewModel.FILTER_ALL to AdminMapViewModel.FILTER_ALL)
        val priorityLabels = listOf(
            "Battery",
            "Cardboard",
            "E-waste",
            "Glass",
            "Metal",
            "Organic",
            "Paper",
            "Plastic"
        )
        val sortedRules = viewModel.wasteRules.sortedBy { rule ->
            val idx = priorityLabels.indexOf(rule.shortLabel)
            if (idx >= 0) idx else 100
        }
        sortedRules.forEach { rule ->
            filterItems.add(rule.shortLabel to rule.shortLabel)
        }

        filterItems.forEachIndexed { index, (label, filterValue) ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = label
                isCheckable = true
                isChecked = index == 0
                setTextColor(ContextCompat.getColor(this@AdminMapActivity, R.color.primary_forest))
                chipBackgroundColor = ColorStateList.valueOf(
                    ContextCompat.getColor(this@AdminMapActivity, R.color.bg_mint_cream)
                )
                chipStrokeColor = ColorStateList.valueOf(
                    ContextCompat.getColor(this@AdminMapActivity, R.color.border_soft)
                )
                chipStrokeWidth = 2f
                setOnClickListener {
                    hasPerformedInitialZoom = false
                    viewModel.setCategoryFilter(filterValue)
                }
            }
            chipGroup.addView(chip)
        }
    }

    private fun observeMapState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderMapOverlays(state)
                }
            }
        }
    }

    private fun renderMapOverlays(state: AdminMapViewModel.MapUiState) {
        binding.mapView.overlays.clear()

        val tickets = state.filteredTickets
        val highDemandClusters = state.highDemandClusters
        binding.tvMapStatsPill.text =
            "${tickets.size} active ticket(s) • ${highDemandClusters.size} high-demand zone(s)"
        binding.layoutMapEmptyBanner.visibility = if (tickets.isEmpty()) View.VISIBLE else View.GONE

        // 1. Draw translucent 2.0 km High-Demand Zone density circles
        for (cluster in highDemandClusters) {
            val baseColor = safeParseColor(cluster.dominantColorHex)
            val circle = Polygon(binding.mapView).apply {
                points = Polygon.pointsAsCircle(
                    GeoPoint(cluster.centerLat, cluster.centerLng),
                    ZoneClusterEngine.CLUSTER_RADIUS_METERS.toDouble()
                )
                fillPaint.color = ColorUtils.setAlphaComponent(baseColor, 55)
                outlinePaint.color = ColorUtils.setAlphaComponent(baseColor, 180)
                outlinePaint.strokeWidth = 3f
                title = "${cluster.clusterId} • High-Demand Zone (${cluster.tickets.size} tickets)"
                snippet = "${cluster.totalWeightKg} kg • ${cluster.categoryBreakdown}"
            }
            binding.mapView.overlays.add(circle)
        }

        // 2. Plot one color-coded Marker per active ticket
        val validPoints = mutableListOf<GeoPoint>()
        for (ticket in tickets) {
            if (ticket.latitude == 0.0 && ticket.longitude == 0.0) continue
            val point = GeoPoint(ticket.latitude, ticket.longitude)
            validPoints.add(point)

            val pinColor = safeParseColor(ticket.categoryColorHex)
            val baseDrawable = ContextCompat.getDrawable(this, R.drawable.ic_map_pin)?.mutate()
            val tintedDrawable = baseDrawable?.let { drawable ->
                val wrapped = DrawableCompat.wrap(drawable)
                DrawableCompat.setTint(wrapped, pinColor)
                wrapped
            }

            val marker = Marker(binding.mapView).apply {
                position = point
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                if (tintedDrawable != null) {
                    icon = tintedDrawable
                }
                title = "${ticket.ticketId} • ${ticket.category}"
                snippet = "${ticket.estimatedWeightKg} kg • ${ticket.status}"
                setOnMarkerClickListener { _, _ ->
                    showTicketDetailBottomSheet(ticket, state.trucks, state.config)
                    true
                }
            }
            binding.mapView.overlays.add(marker)
        }

        binding.mapView.invalidate()

        // 3. Auto-zoom/pan to bound active markers
        if (validPoints.isNotEmpty() && !hasPerformedInitialZoom) {
            hasPerformedInitialZoom = true
            binding.mapView.post {
                if (validPoints.size == 1) {
                    binding.mapView.controller.setZoom(14.5)
                    binding.mapView.controller.animateTo(validPoints.first())
                } else {
                    try {
                        val box = BoundingBox.fromGeoPointsSafe(validPoints)
                        binding.mapView.zoomToBoundingBox(box, true, 120)
                    } catch (_: Exception) {
                        binding.mapView.controller.setZoom(13.5)
                        binding.mapView.controller.animateTo(validPoints.first())
                    }
                }
            }
        }
    }

    private fun showTicketDetailBottomSheet(
        ticket: CollectionTicketEntity,
        trucks: List<TruckEntity>,
        config: AdminConfigEntity
    ) {
        val sheet = BottomSheetDialog(this)
        val sheetBinding = BottomSheetTicketDetailBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        val dateFmt = SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())
        sheetBinding.tvDetailTicketId.text = ticket.ticketId
        sheetBinding.tvDetailStatus.text = ticket.status
        sheetBinding.tvDetailCreatedAt.text = "Created: ${dateFmt.format(Date(ticket.createdAt))}"

        val catColor = safeParseColor(ticket.categoryColorHex)
        sheetBinding.viewDetailCategoryDot.backgroundTintList = ColorStateList.valueOf(catColor)
        sheetBinding.tvDetailCategory.text = ticket.category
        val weightText = if (ticket.estimatedWeightKg % 1.0f == 0f) {
            "${ticket.estimatedWeightKg.toInt()} kg"
        } else {
            "${ticket.estimatedWeightKg} kg"
        }
        sheetBinding.tvDetailWeight.text = weightText

        // Uploaded waste photo via Glide
        val imgFile = ticket.imagePath?.let { File(it) }
        if (imgFile != null && imgFile.exists()) {
            sheetBinding.ivDetailWastePhoto.visibility = View.VISIBLE
            Glide.with(this)
                .load(imgFile)
                .centerCrop()
                .into(sheetBinding.ivDetailWastePhoto)
        } else {
            sheetBinding.ivDetailWastePhoto.visibility = View.GONE
        }

        sheetBinding.tvDetailUserAndPhone.text =
            "${ticket.userName} • ${ticket.phoneNumber.ifBlank { "No phone" }}"
        sheetBinding.tvDetailAddress.text = "Address: ${ticket.address}"
        sheetBinding.tvDetailGps.text = String.format(
            Locale.US,
            "GPS: %.5f, %.5f",
            ticket.latitude,
            ticket.longitude
        )
        sheetBinding.tvDetailDispatchCountdown.text = ZoneClusterEngine.formatDispatchCountdown(
            createdAt = ticket.createdAt,
            dispatchDeadlineDays = config.dispatchDeadlineDays
        )

        // Status dropdown
        val adminStatuses = listOf(
            CollectionTicketEntity.STATUS_APPROVED,
            CollectionTicketEntity.STATUS_SCHEDULED,
            CollectionTicketEntity.STATUS_TRUCK_ASSIGNED,
            CollectionTicketEntity.STATUS_COLLECTED,
            CollectionTicketEntity.STATUS_REJECTED
        )
        sheetBinding.actvStatusSelect.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, adminStatuses)
        )
        sheetBinding.actvStatusSelect.setText(ticket.status, false)

        sheetBinding.btnUpdateStatus.setOnClickListener {
            val selectedStatus = sheetBinding.actvStatusSelect.text?.toString()?.trim().orEmpty()
            if (selectedStatus.isNotEmpty()) {
                viewModel.updateTicketStatus(ticket.ticketId, selectedStatus)
                Toast.makeText(this, "${ticket.ticketId} -> $selectedStatus", Toast.LENGTH_SHORT).show()
                sheet.dismiss()
            }
        }

        // Truck dropdown
        val availableTrucks = trucks.filter { it.status == TruckEntity.STATUS_AVAILABLE }
        val truckListForMenu = availableTrucks.ifEmpty { trucks }
        val truckLabels = truckListForMenu.map {
            "${it.truckId} • ${it.vehicleNumber} (${it.driverName}) [${it.status}]"
        }
        if (truckLabels.isNotEmpty()) {
            sheetBinding.actvTruckSelect.setAdapter(
                ArrayAdapter(this, android.R.layout.simple_list_item_1, truckLabels)
            )
            val preselectedIdx = truckListForMenu.indexOfFirst { it.truckId == ticket.assignedTruckId }
            if (preselectedIdx >= 0) {
                sheetBinding.actvTruckSelect.setText(truckLabels[preselectedIdx], false)
            }
        } else {
            sheetBinding.actvTruckSelect.setText("No trucks in fleet (add in Admin Dashboard)", false)
            sheetBinding.btnAssignTruck.isEnabled = false
        }

        sheetBinding.btnAssignTruck.setOnClickListener {
            val selectedText = sheetBinding.actvTruckSelect.text?.toString().orEmpty()
            val chosenTruck = truckListForMenu.firstOrNull {
                selectedText.startsWith(it.truckId)
            }
            if (chosenTruck == null) {
                Toast.makeText(this, "Select a valid truck first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val tomorrowMs = System.currentTimeMillis() + 24L * 60L * 60L * 1000L
            viewModel.assignTruck(ticket.ticketId, chosenTruck.truckId, tomorrowMs)
            Toast.makeText(
                this,
                "Assigned ${chosenTruck.vehicleNumber} to ${ticket.ticketId}",
                Toast.LENGTH_SHORT
            ).show()
            sheet.dismiss()
        }

        // Primary Bottom Button: MARK AS RESOLVED -> removes marker from active map immediately
        sheetBinding.btnMarkResolved.setOnClickListener {
            viewModel.resolveTicket(ticket.ticketId)
            Toast.makeText(
                this,
                "${ticket.ticketId} marked Resolved and removed from active map",
                Toast.LENGTH_SHORT
            ).show()
            sheet.dismiss()
        }

        sheet.show()
    }

    private fun safeParseColor(hex: String?): Int {
        return try {
            Color.parseColor(hex ?: "#40916C")
        } catch (_: Exception) {
            Color.parseColor("#40916C")
        }
    }
}
