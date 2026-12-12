package org.pwsb.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import org.pwsb.app.R
import org.pwsb.app.databinding.ItemAlertCardBinding
import org.pwsb.app.model.AlertItem

class AlertAdapter(
    private val onClick: (AlertItem) -> Unit
) : RecyclerView.Adapter<AlertAdapter.AlertViewHolder>() {

    private val items = mutableListOf<AlertItem>()

    fun submitList(newItems: List<AlertItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlertViewHolder {
        val binding = ItemAlertCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return AlertViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AlertViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class AlertViewHolder(private val binding: ItemAlertCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: AlertItem) {
            binding.tvBadgeType.text = "${item.disasterType.uppercase()} • ${item.severity.uppercase()}"
            binding.tvAlertSource.text = item.source
            binding.tvAlertTitle.text = item.title
            binding.tvAlertDesc.text = item.description
            binding.tvAlertMeta.text = "${item.location}  •  ${item.timestamp}"

            val ctx = binding.root.context
            if (item.disasterType.equals("Earthquake", true) || item.severity.equals("Extreme", true)) {
                binding.tvBadgeType.setTextColor(ContextCompat.getColor(ctx, R.color.pwsb_red))
                binding.tvBadgeType.setBackgroundResource(R.drawable.bg_pill_red)
            } else {
                binding.tvBadgeType.setTextColor(ContextCompat.getColor(ctx, R.color.pwsb_text_primary))
                binding.tvBadgeType.setBackgroundResource(R.drawable.bg_pill_slate)
            }

            binding.root.setOnClickListener { onClick(item) }
        }
    }
}
