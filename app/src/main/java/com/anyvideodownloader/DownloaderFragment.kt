package com.anyvideodownloader

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText

class DownloaderFragment : Fragment() {

    private lateinit var tvProBadge: TextView
    private lateinit var tvProSubtext: TextView
    private lateinit var btnUpgradePro: MaterialButton
    private lateinit var btnActivateKey: MaterialButton
    private lateinit var etUrl: TextInputEditText
    private lateinit var btnPaste: MaterialButton
    private lateinit var rgFormat: RadioGroup
    private lateinit var rbVideo: RadioButton
    private lateinit var rbAudio: RadioButton
    private lateinit var spinnerQuality: Spinner
    private lateinit var btnDownload: MaterialButton

    private lateinit var cardLiveProgress: MaterialCardView
    private lateinit var tvLiveTitle: TextView
    private lateinit var tvLiveSpeed: TextView
    private lateinit var tvLivePercent: TextView
    private lateinit var tvLiveEta: TextView
    private lateinit var liveProgressBar: LinearProgressIndicator
    private lateinit var btnViewInDownloadsTab: MaterialButton

    private val freeVideoQualities = arrayOf("720p", "480p", "360p")
    private val proVideoQualities = arrayOf("Best Quality / 4K", "1080p", "720p", "480p", "360p")
    private val audioQualities = arrayOf("Best Quality (MP3)", "320kbps", "192kbps", "128kbps")

    private var isProUser = false
    private var pendingUrl: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_downloader, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        tvProBadge = view.findViewById(R.id.tvProBadge)
        tvProSubtext = view.findViewById(R.id.tvProSubtext)
        btnUpgradePro = view.findViewById(R.id.btnUpgradePro)
        btnActivateKey = view.findViewById(R.id.btnActivateKey)
        etUrl = view.findViewById(R.id.etUrl)
        btnPaste = view.findViewById(R.id.btnPaste)
        rgFormat = view.findViewById(R.id.rgFormat)
        rbVideo = view.findViewById(R.id.rbVideo)
        rbAudio = view.findViewById(R.id.rbAudio)
        spinnerQuality = view.findViewById(R.id.spinnerQuality)
        btnDownload = view.findViewById(R.id.btnDownload)

        cardLiveProgress = view.findViewById(R.id.cardLiveProgress)
        tvLiveTitle = view.findViewById(R.id.tvLiveTitle)
        tvLiveSpeed = view.findViewById(R.id.tvLiveSpeed)
        tvLivePercent = view.findViewById(R.id.tvLivePercent)
        tvLiveEta = view.findViewById(R.id.tvLiveEta)
        liveProgressBar = view.findViewById(R.id.liveProgressBar)
        btnViewInDownloadsTab = view.findViewById(R.id.btnViewInDownloadsTab)

        pendingUrl?.let {
            etUrl.setText(it)
            pendingUrl = null
        }

        val prefs = requireActivity().getSharedPreferences("AVD_PREFS", Context.MODE_PRIVATE)
        isProUser = prefs.getBoolean("is_pro", false)

        updateProStatusUI()

        btnUpgradePro.setOnClickListener { (activity as? MainActivity)?.openPaddleCheckout() }
        btnActivateKey.setOnClickListener { (activity as? MainActivity)?.showActivateKeyDialog() }
        btnPaste.setOnClickListener { pasteFromClipboard() }

        rgFormat.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId == R.id.rbVideo) {
                setupQualitySpinner(if (isProUser) proVideoQualities else freeVideoQualities)
            } else {
                setupQualitySpinner(audioQualities)
            }
        }

        btnDownload.setOnClickListener { startDownload() }

        btnViewInDownloadsTab.setOnClickListener {
            (activity as? MainActivity)?.switchToDownloadsTab()
        }

        DownloadRepository.activeDownloadsLiveData.observe(viewLifecycleOwner) { activeList ->
            if (activeList.isNotEmpty()) {
                val currentItem = activeList.last()
                cardLiveProgress.visibility = View.VISIBLE
                tvLiveTitle.text = if (currentItem.title.isNotBlank()) currentItem.title else currentItem.url
                tvLiveSpeed.text = "⚡ ${currentItem.speed}"
                tvLivePercent.text = "Progress: ${currentItem.progress}%"
                tvLiveEta.text = "ETA: ${currentItem.eta}"
                liveProgressBar.progress = currentItem.progress
            } else {
                cardLiveProgress.visibility = View.GONE
            }
        }
    }

    fun updateProStatusUI() {
        if (!isAdded || !::tvProBadge.isInitialized) return
        val prefs = requireActivity().getSharedPreferences("AVD_PREFS", Context.MODE_PRIVATE)
        isProUser = prefs.getBoolean("is_pro", false)

        if (isProUser) {
            tvProBadge.text = "PRO UNLOCKED ⭐"
            tvProBadge.setTextColor(Color.parseColor("#2E7D32"))
            tvProSubtext.text = "Enjoy unlimited 4K downloads & ultra-fast speeds"
            btnUpgradePro.visibility = View.GONE
            btnActivateKey.text = "Pro Settings"
            setupQualitySpinner(if (rbVideo.isChecked) proVideoQualities else audioQualities)
        } else {
            tvProBadge.text = "FREE VERSION"
            tvProBadge.setTextColor(Color.parseColor("#4F46E5"))
            tvProSubtext.text = "Unlock 4K quality & ad-free speed"
            btnUpgradePro.visibility = if (BuildConfig.PADDLE_CHECKOUT_URL.isNotBlank()) View.VISIBLE else View.GONE
            btnActivateKey.text = "Activate"
            setupQualitySpinner(if (rbVideo.isChecked) freeVideoQualities else audioQualities)
        }
    }

    fun setUrlText(url: String) {
        if (::etUrl.isInitialized) {
            etUrl.setText(url)
        } else {
            pendingUrl = url
        }
    }

    private fun setupQualitySpinner(qualities: Array<String>) {
        if (!isAdded) return
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, qualities)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerQuality.adapter = adapter
    }

    private fun pasteFromClipboard() {
        try {
            val clipboardManager = requireActivity().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            if (clipboardManager.hasPrimaryClip()) {
                val clipData = clipboardManager.primaryClip
                if (clipData != null && clipData.itemCount > 0) {
                    val text = clipData.getItemAt(0).text?.toString() ?: ""
                    val url = UrlValidator.extractAndValidateUrl(text)
                    if (url != null) {
                        etUrl.setText(url)
                        Toast.makeText(requireContext(), "URL pasted!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(requireContext(), "No valid http(s) URL found in clipboard", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                Toast.makeText(requireContext(), "Clipboard is empty", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Log.e("DownloaderFragment", "Paste error", e)
        }
    }

    private fun startDownload() {
        val rawInput = etUrl.text?.toString()?.trim().orEmpty()
        val isAudio = rbAudio.isChecked
        val quality = spinnerQuality.selectedItem?.toString() ?: "Best"

        if (rawInput.isEmpty()) {
            Toast.makeText(requireContext(), "Please paste a video or audio URL", Toast.LENGTH_SHORT).show()
            return
        }

        val validatedUrl = UrlValidator.extractAndValidateUrl(rawInput)
        if (validatedUrl == null) {
            Toast.makeText(requireContext(), "Please enter a valid public http:// or https:// link", Toast.LENGTH_SHORT).show()
            return
        }

        val hostActivity = activity ?: return
        AdManager.showInterstitialAd(hostActivity, isProUser) {
            if (isAdded) {
                performDownload(validatedUrl, isAudio, quality)
            }
        }
    }

    private fun performDownload(url: String, isAudio: Boolean, quality: String) {
        val ctx = context ?: return
        val downloadId = System.currentTimeMillis().toString()
        val serviceIntent = Intent(ctx, DownloadService::class.java).apply {
            putExtra("download_id", downloadId)
            putExtra("url", url)
            putExtra("is_audio", isAudio)
            putExtra("quality", quality)
        }
        ContextCompat.startForegroundService(ctx, serviceIntent)

        etUrl.setText("")
        Toast.makeText(ctx, "Download started! Check progress below or in Downloads tab.", Toast.LENGTH_LONG).show()
    }
}
