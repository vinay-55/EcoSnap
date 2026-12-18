package com.example.ecosnap.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.ecosnap.data.local.CollectionTicketEntity
import com.example.ecosnap.databinding.ItemCollectionTicketBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TicketsAdapter : ListAdapter<CollectionTicketEntity, TicketsAdapter.TicketViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TicketViewHolder {
        val binding = ItemCollectionTicketBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return TicketViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TicketViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class TicketViewHolder(
        private val binding: ItemCollectionTicketBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private val dateFormat = SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())

        fun bind(ticket: CollectionTicketEntity) {
            binding.tvTicketId.text = ticket.ticketId
            binding.tvTicketStatus.text = ticket.status
            binding.tvTicketCategory.text = ticket.category
            val weightText = if (ticket.estimatedWeightKg % 1.0f == 0f) {
                "${ticket.estimatedWeightKg.toInt()} kg"
            } else {
                "${ticket.estimatedWeightKg} kg"
            }
            binding.tvTicketWeightAndDate.text =
                "$weightText • ${dateFormat.format(Date(ticket.createdAt))}"

            // Privacy Guard: Never expose exact GPS coordinates or phone numbers in User Mode
            val dispatchNote = when {
                !ticket.assignedTruckId.isNullOrBlank() && ticket.scheduledDate != null -> {
                    val schedStr = SimpleDateFormat("MMM d", Locale.getDefault())
                        .format(Date(ticket.scheduledDate))
                    "Truck ${ticket.assignedTruckId} scheduled for $schedStr"
                }
                else -> "Pickup pinned privately for EcoSnap Dispatch"
            }
            binding.tvTicketAddress.text = dispatchNote
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<CollectionTicketEntity>() {
            override fun areItemsTheSame(oldItem: CollectionTicketEntity, newItem: CollectionTicketEntity): Boolean =
                oldItem.ticketId == newItem.ticketId

            override fun areContentsTheSame(oldItem: CollectionTicketEntity, newItem: CollectionTicketEntity): Boolean =
                oldItem == newItem
        }
    }
}
