package com.example.ecosnap.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.example.ecosnap.R
import com.example.ecosnap.data.local.CollectionTicketEntity
import com.example.ecosnap.data.local.TruckEntity
import com.example.ecosnap.databinding.ItemAdminTicketBinding
import com.example.ecosnap.databinding.ItemTruckBinding
import com.example.ecosnap.databinding.ItemZoneClusterBinding
import com.example.ecosnap.domain.ZoneClusterEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdminTicketsAdapter(
    private val onCycleStatusClick: (CollectionTicketEntity) -> Unit,
    private val onResolveClick: (CollectionTicketEntity) -> Unit
) : ListAdapter<CollectionTicketEntity, AdminTicketsAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAdminTicketBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemAdminTicketBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(ticket: CollectionTicketEntity) {
            binding.tvAdminTicketId.text = ticket.ticketId
            binding.tvAdminTicketStatus.text = ticket.status
            binding.tvAdminTicketCategory.text = ticket.category

            val weightStr = if (ticket.estimatedWeightKg % 1.0f == 0f) {
                "${ticket.estimatedWeightKg.toInt()} kg"
            } else {
                "${ticket.estimatedWeightKg} kg"
            }
            val truckSuffix = ticket.assignedTruckId?.let { " • Truck: $it" } ?: ""
            binding.tvAdminTicketWeight.text = "$weightStr$truckSuffix"

            val dotColor = try {
                Color.parseColor(ticket.categoryColorHex)
            } catch (_: Exception) {
                Color.parseColor("#40916C")
            }
            binding.viewAdminTicketDot.backgroundTintList = ColorStateList.valueOf(dotColor)

            binding.tvAdminTicketContact.text =
                "${ticket.userName} (${ticket.phoneNumber.ifBlank { "No phone" }})"
            binding.tvAdminTicketAddress.text = String.format(
                Locale.US,
                "%s (%.4f, %.4f)",
                ticket.address,
                ticket.latitude,
                ticket.longitude
            )

            val imgFile = ticket.imagePath?.let { File(it) }
            if (imgFile != null && imgFile.exists()) {
                binding.ivAdminTicketThumb.visibility = View.VISIBLE
                Glide.with(binding.ivAdminTicketThumb)
                    .load(imgFile)
                    .centerCrop()
                    .into(binding.ivAdminTicketThumb)
            } else {
                binding.ivAdminTicketThumb.visibility = View.GONE
            }

            val isClosed = ticket.status == CollectionTicketEntity.STATUS_RESOLVED ||
                ticket.status == CollectionTicketEntity.STATUS_COMPLETED
            binding.btnAdminTicketResolve.isEnabled = !isClosed
            binding.btnAdminTicketResolve.text = if (isClosed) "Resolved" else "Resolve"

            binding.btnAdminTicketCycleStatus.setOnClickListener { onCycleStatusClick(ticket) }
            binding.btnAdminTicketResolve.setOnClickListener { onResolveClick(ticket) }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<CollectionTicketEntity>() {
            override fun areItemsTheSame(a: CollectionTicketEntity, b: CollectionTicketEntity) =
                a.ticketId == b.ticketId

            override fun areContentsTheSame(a: CollectionTicketEntity, b: CollectionTicketEntity) =
                a == b
        }
    }
}

class ZoneClustersAdapter(
    private val dispatchDeadlineDaysProvider: () -> Int,
    private val onScheduleZoneClick: (ZoneClusterEngine.WasteZoneCluster) -> Unit
) : ListAdapter<ZoneClusterEngine.WasteZoneCluster, ZoneClustersAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemZoneClusterBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemZoneClusterBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private val dateFmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())

        fun bind(cluster: ZoneClusterEngine.WasteZoneCluster) {
            val ctx = binding.root.context
            binding.tvZoneTitle.text =
                "${cluster.clusterId} • ${cluster.tickets.size} Ticket(s)"

            if (cluster.isHighDemand) {
                binding.tvZoneDemandBadge.text = "HIGH-DEMAND ZONE"
                binding.tvZoneDemandBadge.backgroundTintList =
                    ColorStateList.valueOf(Color.parseColor("#FEE2E2"))
                binding.tvZoneDemandBadge.setTextColor(
                    ContextCompat.getColor(ctx, R.color.danger_crimson)
                )
            } else {
                binding.tvZoneDemandBadge.text = "Active Cluster"
                binding.tvZoneDemandBadge.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.sage_tint))
                binding.tvZoneDemandBadge.setTextColor(
                    ContextCompat.getColor(ctx, R.color.primary_forest)
                )
            }

            val weightStr = if (cluster.totalWeightKg % 1.0f == 0f) {
                "${cluster.totalWeightKg.toInt()} kg"
            } else {
                String.format(Locale.US, "%.1f kg", cluster.totalWeightKg)
            }
            binding.tvZoneMetrics.text =
                "Combined Weight: $weightStr • Created ${dateFmt.format(Date(cluster.oldestTicketCreatedAt))}"
            binding.tvZoneCategories.text = "Categories: ${cluster.categoryBreakdown}"

            val countdownText = ZoneClusterEngine.formatDispatchCountdown(
                createdAt = cluster.oldestTicketCreatedAt,
                dispatchDeadlineDays = dispatchDeadlineDaysProvider()
            )
            binding.tvZoneTiming.text = countdownText
            val timingColor = if (cluster.isUrgent) R.color.danger_crimson else R.color.status_offline
            binding.tvZoneTiming.setTextColor(ContextCompat.getColor(ctx, timingColor))

            binding.btnScheduleZoneTruck.setOnClickListener {
                onScheduleZoneClick(cluster)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<ZoneClusterEngine.WasteZoneCluster>() {
            override fun areItemsTheSame(
                a: ZoneClusterEngine.WasteZoneCluster,
                b: ZoneClusterEngine.WasteZoneCluster
            ) = a.clusterId == b.clusterId

            override fun areContentsTheSame(
                a: ZoneClusterEngine.WasteZoneCluster,
                b: ZoneClusterEngine.WasteZoneCluster
            ) = a == b
        }
    }
}

class FleetTrucksAdapter(
    private val onCycleStatusClick: (TruckEntity) -> Unit
) : ListAdapter<TruckEntity, FleetTrucksAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemTruckBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemTruckBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(truck: TruckEntity) {
            binding.tvTruckVehicle.text = "${truck.truckId} • ${truck.vehicleNumber}"
            binding.tvTruckDriver.text = "Driver: ${truck.driverName} (${truck.driverPhone})"
            binding.tvTruckZone.text = "Assigned Zone: ${truck.assignedZone}"
            binding.btnCycleTruckStatus.text = truck.status
            binding.btnCycleTruckStatus.setOnClickListener { onCycleStatusClick(truck) }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<TruckEntity>() {
            override fun areItemsTheSame(a: TruckEntity, b: TruckEntity) = a.truckId == b.truckId
            override fun areContentsTheSame(a: TruckEntity, b: TruckEntity) = a == b
        }
    }
}
