package com.example.ecosnap.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.example.ecosnap.R
import com.example.ecosnap.data.local.ChatMessageEntity
import com.example.ecosnap.data.model.WasteRule
import com.example.ecosnap.databinding.ItemChatAiBinding
import com.example.ecosnap.databinding.ItemChatUserBinding
import com.google.android.material.chip.Chip
import java.io.File

class ChatAdapter(
    private val allRules: List<WasteRule>,
    private val onRaiseTicketClick: (ChatMessageEntity) -> Unit,
    private val onManualCategoryClick: (WasteRule) -> Unit
) : ListAdapter<ChatMessageEntity, RecyclerView.ViewHolder>(DiffCallback) {

    override fun getItemViewType(position: Int): Int {
        return if (getItem(position).sender == "USER") VIEW_TYPE_USER else VIEW_TYPE_AI
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_USER) {
            UserViewHolder(ItemChatUserBinding.inflate(inflater, parent, false))
        } else {
            AiViewHolder(ItemChatAiBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val message = getItem(position)
        when (holder) {
            is UserViewHolder -> holder.bind(message)
            is AiViewHolder -> holder.bind(message)
        }
    }

    class UserViewHolder(
        private val binding: ItemChatUserBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(message: ChatMessageEntity) {
            binding.tvUserMessage.text = message.textContent

            val path = message.imagePath
            if (!path.isNullOrBlank()) {
                val imgFile = File(path)
                if (imgFile.exists()) {
                    binding.ivUserPhoto.visibility = View.VISIBLE
                    Glide.with(binding.ivUserPhoto)
                        .load(imgFile)
                        .centerCrop()
                        .into(binding.ivUserPhoto)
                } else {
                    binding.ivUserPhoto.visibility = View.GONE
                }
            } else {
                binding.ivUserPhoto.visibility = View.GONE
            }
        }
    }

    inner class AiViewHolder(
        private val binding: ItemChatAiBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(message: ChatMessageEntity) {
            // Confidence or Tier-1 Fast-Rule badge
            val badgeText = when {
                message.isTier1Verified -> "Verified via Fast-Rule JSON"
                message.isLowConfidence && (message.confidence ?: 0f) > 0f ->
                    "Low Confidence (${((message.confidence ?: 0f) * 100).toInt()}%)"
                message.confidence != null && message.confidence > 0f ->
                    "Confidence: ${(message.confidence * 100).toInt()}%"
                else -> "EcoSnap Guidance"
            }
            binding.tvConfidenceBadge.text = badgeText

            // Category header & color dot
            val category = message.detectedCategory
            if (!category.isNullOrBlank()) {
                binding.layoutCategoryBadge.visibility = View.VISIBLE
                binding.tvCategoryName.text = category
                val parsedColor = try {
                    Color.parseColor(message.categoryColorHex ?: "#40916C")
                } catch (_: Exception) {
                    Color.parseColor("#40916C")
                }
                binding.viewCategoryColorDot.backgroundTintList = ColorStateList.valueOf(parsedColor)
            } else {
                binding.layoutCategoryBadge.visibility = View.GONE
            }

            binding.tvAiBody.text = message.textContent

            // Low-confidence manual category chips
            if (message.isLowConfidence) {
                binding.chipGroupManualCategories.visibility = View.VISIBLE
                binding.chipGroupManualCategories.removeAllViews()
                val ctx = binding.root.context
                for (rule in allRules) {
                    val chip = Chip(ctx).apply {
                        text = rule.shortLabel
                        isCheckable = false
                        setTextColor(ctx.getColor(R.color.primary_forest))
                        chipBackgroundColor = ColorStateList.valueOf(ctx.getColor(R.color.bg_mint_cream))
                        chipStrokeColor = ColorStateList.valueOf(ctx.getColor(R.color.border_soft))
                        chipStrokeWidth = 2f
                        setOnClickListener { onManualCategoryClick(rule) }
                    }
                    binding.chipGroupManualCategories.addView(chip)
                }
            } else {
                binding.chipGroupManualCategories.visibility = View.GONE
                binding.chipGroupManualCategories.removeAllViews()
            }

            // Interactive Raise Collection Ticket button
            if (message.isEligible && !message.isLowConfidence) {
                binding.btnRaiseTicket.visibility = View.VISIBLE
                binding.btnRaiseTicket.setOnClickListener {
                    onRaiseTicketClick(message)
                }
            } else {
                binding.btnRaiseTicket.visibility = View.GONE
                binding.btnRaiseTicket.setOnClickListener(null)
            }
        }
    }

    companion object {
        private const val VIEW_TYPE_USER = 1
        private const val VIEW_TYPE_AI = 2

        private val DiffCallback = object : DiffUtil.ItemCallback<ChatMessageEntity>() {
            override fun areItemsTheSame(oldItem: ChatMessageEntity, newItem: ChatMessageEntity): Boolean =
                oldItem.messageId == newItem.messageId

            override fun areContentsTheSame(oldItem: ChatMessageEntity, newItem: ChatMessageEntity): Boolean =
                oldItem == newItem
        }
    }
}
