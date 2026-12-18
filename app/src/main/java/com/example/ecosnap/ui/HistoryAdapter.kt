package com.example.ecosnap.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.ecosnap.R
import com.example.ecosnap.data.local.ChatSessionEntity
import com.example.ecosnap.databinding.ItemDrawerSessionBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(
    private val onSessionClick: (ChatSessionEntity) -> Unit,
    private val onDeleteClick: (ChatSessionEntity) -> Unit
) : ListAdapter<ChatSessionEntity, HistoryAdapter.SessionViewHolder>(DiffCallback) {

    var activeSessionId: Long? = null
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SessionViewHolder {
        val binding = ItemDrawerSessionBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return SessionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SessionViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class SessionViewHolder(
        private val binding: ItemDrawerSessionBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private val timeFormatter = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())

        fun bind(session: ChatSessionEntity) {
            binding.tvSessionTitle.text = session.title
            binding.tvSessionTime.text = timeFormatter.format(Date(session.updatedAt))

            val isSelected = session.sessionId == activeSessionId
            val bgColor = if (isSelected) {
                ContextCompat.getColor(binding.root.context, R.color.sage_tint)
            } else {
                android.graphics.Color.TRANSPARENT
            }
            binding.sessionRowRoot.setBackgroundColor(bgColor)

            binding.sessionRowRoot.setOnClickListener { onSessionClick(session) }
            binding.btnDeleteSession.setOnClickListener { onDeleteClick(session) }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<ChatSessionEntity>() {
            override fun areItemsTheSame(oldItem: ChatSessionEntity, newItem: ChatSessionEntity): Boolean =
                oldItem.sessionId == newItem.sessionId

            override fun areContentsTheSame(oldItem: ChatSessionEntity, newItem: ChatSessionEntity): Boolean =
                oldItem == newItem
        }
    }
}
