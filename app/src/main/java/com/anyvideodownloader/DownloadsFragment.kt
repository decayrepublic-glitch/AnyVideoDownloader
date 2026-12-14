package com.anyvideodownloader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.io.File

class DownloadsFragment : Fragment() {

    private lateinit var tvSummaryCount: TextView
    private lateinit var btnClearHistory: MaterialButton
    private lateinit var rvDownloads: RecyclerView
    private lateinit var layoutEmptyState: LinearLayout
    private lateinit var adapter: DownloadsAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_downloads, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        tvSummaryCount = view.findViewById(R.id.tvSummaryCount)
        btnClearHistory = view.findViewById(R.id.btnClearHistory)
        rvDownloads = view.findViewById(R.id.rvDownloads)
        layoutEmptyState = view.findViewById(R.id.layoutEmptyState)

        adapter = DownloadsAdapter(
            onOpenClick = { openFile(it) },
            onShareClick = { shareFile(it) },
            onDeleteClick = { deleteDownload(it) }
        )

        rvDownloads.layoutManager = LinearLayoutManager(requireContext())
        rvDownloads.adapter = adapter

        btnClearHistory.setOnClickListener {
            showClearHistoryDialog()
        }

        DownloadRepository.activeDownloadsLiveData.observe(viewLifecycleOwner) { active ->
            updateList(active, DownloadRepository.completedDownloadsLiveData.value ?: emptyList())
        }

        DownloadRepository.completedDownloadsLiveData.observe(viewLifecycleOwner) { completed ->
            updateList(DownloadRepository.activeDownloadsLiveData.value ?: emptyList(), completed)
        }
    }

    private fun updateList(activeList: List<DownloadItem>, completedList: List<DownloadItem>) {
        val combinedList = mutableListOf<DownloadItem>()
        combinedList.addAll(activeList)
        combinedList.addAll(completedList)

        adapter.submitList(combinedList)

        val activeCount = activeList.size
        val completedCount = completedList.size
        tvSummaryCount.text = "$activeCount active • $completedCount completed"

        if (combinedList.isEmpty()) {
            layoutEmptyState.visibility = View.VISIBLE
            rvDownloads.visibility = View.GONE
        } else {
            layoutEmptyState.visibility = View.GONE
            rvDownloads.visibility = View.VISIBLE
        }
    }

    private fun resolveReadableUri(pathOrUri: String?): Uri? {
        if (pathOrUri.isNullOrBlank()) return null

        if (pathOrUri.startsWith("content://")) {
            val uri = Uri.parse(pathOrUri)
            val exists = try {
                requireContext().contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
            } catch (_: Exception) {
                false
            }
            return if (exists) uri else null
        }

        val file = File(pathOrUri)
        if (!file.exists()) return null
        return FileProvider.getUriForFile(
            requireContext(),
            "${requireContext().packageName}.fileprovider",
            file
        )
    }

    private fun openFile(item: DownloadItem) {
        val uri = try {
            resolveReadableUri(item.filePath)
        } catch (_: Exception) {
            null
        }
        if (uri == null) {
            Toast.makeText(requireContext(), "Downloaded file not found on storage", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val mimeType = if (item.isAudio) "audio/*" else "video/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "No application found to open file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareFile(item: DownloadItem) {
        val uri = try {
            resolveReadableUri(item.filePath)
        } catch (_: Exception) {
            null
        }
        if (uri == null) {
            Toast.makeText(requireContext(), "Downloaded file not found on storage", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val mimeType = if (item.isAudio) "audio/*" else "video/*"
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share Downloaded File"))
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Failed to share file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun deleteDownload(item: DownloadItem) {
        DownloadRepository.deleteDownload(item)
        Toast.makeText(requireContext(), "Removed from download list", Toast.LENGTH_SHORT).show()
    }

    private fun showClearHistoryDialog() {
        AlertDialog.Builder(requireContext())
            .setTitle("Clear History")
            .setMessage("Are you sure you want to clear all completed download records?")
            .setPositiveButton("Clear") { _, _ ->
                DownloadRepository.clearCompleted()
                Toast.makeText(requireContext(), "History cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
