package com.anyvideodownloader

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator

class DownloadsAdapter(
    private val onOpenClick: (DownloadItem) -> Unit,
    private val onShareClick: (DownloadItem) -> Unit,
    private val onDeleteClick: (DownloadItem) -> Unit
) : ListAdapter<DownloadItem, DownloadsAdapter.ViewHolder>(DiffCallback) {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val ivFileType: ImageView = view.findViewById(R.id.ivFileType)
        val tvDownloadTitle: TextView = view.findViewById(R.id.tvDownloadTitle)
        val tvDownloadUrl: TextView = view.findViewById(R.id.tvDownloadUrl)
        val tvSpeedBadge: TextView = view.findViewById(R.id.tvSpeedBadge)
        val layoutProgressInfo: LinearLayout = view.findViewById(R.id.layoutProgressInfo)
        val tvProgressPercent: TextView = view.findViewById(R.id.tvProgressPercent)
        val tvEta: TextView = view.findViewById(R.id.tvEta)
        val progressBar: LinearProgressIndicator = view.findViewById(R.id.progressBar)
        val layoutActions: LinearLayout = view.findViewById(R.id.layoutActions)
        val btnOpen: MaterialButton = view.findViewById(R.id.btnOpen)
        val btnShare: MaterialButton = view.findViewById(R.id.btnShare)
        val btnDelete: MaterialButton = view.findViewById(R.id.btnDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_download, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)

        holder.tvDownloadTitle.text = if (item.title.isNotBlank()) item.title else item.url
        holder.tvDownloadUrl.text = if (item.status == DownloadItem.Status.FAILED && !item.errorMsg.isNullOrBlank()) {
            item.errorMsg
        } else {
            item.url
        }

        if (item.isAudio) {
            holder.ivFileType.setImageResource(R.drawable.ic_audio)
        } else {
            holder.ivFileType.setImageResource(R.drawable.ic_video)
        }

        when (item.status) {
            DownloadItem.Status.DOWNLOADING, DownloadItem.Status.QUEUED -> {
                holder.tvSpeedBadge.text = "⚡ ${item.speed}"
                holder.tvSpeedBadge.setBackgroundColor(ContextCompat.getColor(holder.itemView.context, R.color.speed_badge_bg))
                holder.tvSpeedBadge.setTextColor(ContextCompat.getColor(holder.itemView.context, R.color.speed_badge_text))

                holder.layoutProgressInfo.visibility = View.VISIBLE
                holder.progressBar.visibility = View.VISIBLE
                holder.layoutActions.visibility = View.GONE

                holder.tvProgressPercent.text = "${item.progress}%"
                holder.tvEta.text = "ETA: ${item.eta}"
                holder.progressBar.progress = item.progress
            }

            DownloadItem.Status.COMPLETED -> {
                holder.tvSpeedBadge.text = "✔ Completed"
                holder.tvSpeedBadge.setBackgroundColor(ContextCompat.getColor(holder.itemView.context, R.color.speed_badge_bg))
                holder.tvSpeedBadge.setTextColor(ContextCompat.getColor(holder.itemView.context, R.color.speed_badge_text))

                holder.layoutProgressInfo.visibility = View.GONE
                holder.progressBar.visibility = View.GONE
                holder.layoutActions.visibility = View.VISIBLE
                holder.btnOpen.visibility = View.VISIBLE
                holder.btnShare.visibility = View.VISIBLE

                holder.btnOpen.setOnClickListener { onOpenClick(item) }
                holder.btnShare.setOnClickListener { onShareClick(item) }
                holder.btnDelete.setOnClickListener { onDeleteClick(item) }
            }

            DownloadItem.Status.FAILED -> {
                holder.tvSpeedBadge.text = "❌ Failed"
                holder.tvSpeedBadge.setBackgroundColor(0xFFFEE2E2.toInt())
                holder.tvSpeedBadge.setTextColor(0xFFDC2626.toInt())

                holder.layoutProgressInfo.visibility = View.GONE
                holder.progressBar.visibility = View.GONE
                holder.layoutActions.visibility = View.VISIBLE

                holder.btnOpen.visibility = View.GONE
                holder.btnShare.visibility = View.GONE
                holder.btnDelete.setOnClickListener { onDeleteClick(item) }
            }
        }
    }

    object DiffCallback : DiffUtil.ItemCallback<DownloadItem>() {
        override fun areItemsTheSame(oldItem: DownloadItem, newItem: DownloadItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: DownloadItem, newItem: DownloadItem): Boolean {
            return oldItem == newItem
        }
    }
}
