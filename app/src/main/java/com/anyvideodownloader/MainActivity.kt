package com.anyvideodownloader

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var tvToolbarProBadge: TextView
    private lateinit var tabLayout: TabLayout
    private lateinit var viewPager: ViewPager2
    private lateinit var adContainer: FrameLayout
    private lateinit var prefs: SharedPreferences

    private var isProUser = false
    private var pendingSharedUrl: String? = null

    private val licenseHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("AVD_PREFS", MODE_PRIVATE)
        isProUser = prefs.getBoolean("is_pro", false)

        DownloadRepository.init(applicationContext)

        tvToolbarProBadge = findViewById(R.id.tvToolbarProBadge)
        tabLayout = findViewById(R.id.tabLayout)
        viewPager = findViewById(R.id.viewPager)
        adContainer = findViewById(R.id.adContainer)

        setupViewPager()
        AdManager.init(this)
        updateProStatusUI()

        handleSharedIntent(intent)
        requestStoragePermission()
    }

    override fun onDestroy() {
        if (::adContainer.isInitialized) {
            AdManager.destroyBanner(adContainer)
        }
        super.onDestroy()
    }

    private fun setupViewPager() {
        val adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount(): Int = 2
            override fun createFragment(position: Int): Fragment {
                return if (position == 0) {
                    DownloaderFragment().apply {
                        pendingSharedUrl?.let {
                            setUrlText(it)
                            pendingSharedUrl = null
                        }
                    }
                } else {
                    DownloadsFragment()
                }
            }
        }
        viewPager.adapter = adapter

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            if (position == 0) {
                tab.text = "Downloader"
                tab.setIcon(R.drawable.ic_download)
            } else {
                tab.text = "Downloads"
                tab.setIcon(R.drawable.ic_folder)
            }
        }.attach()
    }

    private fun findDownloaderFragment(): DownloaderFragment? {
        return supportFragmentManager.findFragmentByTag("f0") as? DownloaderFragment
    }

    fun switchToDownloadsTab() {
        viewPager.currentItem = 1
    }

    fun updateProStatusUI() {
        val isPro = prefs.getBoolean("is_pro", false)
        isProUser = isPro

        if (isPro) {
            tvToolbarProBadge.text = "PRO ⭐"
            tvToolbarProBadge.setBackgroundColor(0xFF2E7D32.toInt())
        } else {
            tvToolbarProBadge.text = "FREE"
            tvToolbarProBadge.setBackgroundColor(0xFF3730A3.toInt())
        }

        findDownloaderFragment()?.updateProStatusUI()
        AdManager.loadBanner(this, adContainer, isProUser)
    }

    fun openPaddleCheckout() {
        val checkoutUrl = BuildConfig.PADDLE_CHECKOUT_URL
        if (checkoutUrl.isBlank() || !checkoutUrl.startsWith("https://")) {
            Toast.makeText(this, "Checkout is not configured in this build.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(checkoutUrl))
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not open browser for checkout", Toast.LENGTH_SHORT).show()
        }
    }

    fun showActivateKeyDialog() {
        val builder = AlertDialog.Builder(this)
        builder.setTitle(if (isProUser) "Pro Account Active ⭐" else "Activate Pro License 🚀")

        if (isProUser) {
            builder.setMessage("Your Pro license is active! Enjoy 4K downloads and unlimited features.")
            builder.setPositiveButton("OK", null)
            builder.setNegativeButton("Deactivate") { _, _ ->
                prefs.edit().putBoolean("is_pro", false).apply()
                updateProStatusUI()
                Toast.makeText(this, "Deactivated Pro account", Toast.LENGTH_SHORT).show()
            }
        } else {
            builder.setMessage("Enter your Paddle Transaction ID from your \$4.99 lifetime Pro receipt:")
            val input = EditText(this).apply {
                hint = "e.g., txn_01..."
            }
            builder.setView(input)

            builder.setPositiveButton("Activate") { _, _ ->
                val key = input.text.toString().trim()
                verifyLicenseKeyServerSide(key)
            }
            if (BuildConfig.PADDLE_CHECKOUT_URL.isNotBlank()) {
                builder.setNegativeButton("Buy Lifetime Pro (\$4.99)") { _, _ ->
                    openPaddleCheckout()
                }
            }
        }
        builder.show()
    }

    /**
     * Validates license keys against an HTTPS backend verification endpoint rather than
     * trusting client-side checks (which can be bypassed trivially in open-source builds).
     */
    private fun verifyLicenseKeyServerSide(key: String) {
        if (key.length < 6) {
            Toast.makeText(this, "Please enter a valid license key", Toast.LENGTH_SHORT).show()
            return
        }

        val verifyUrl = BuildConfig.LICENSE_VERIFY_URL
        if (verifyUrl.isBlank() || !verifyUrl.startsWith("https://")) {
            Toast.makeText(
                this,
                "License verification server is not configured in this build.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        Thread {
            val isValid = try {
                val payload = JSONObject().put("license_key", key).toString()
                val req = Request.Builder()
                    .url(verifyUrl)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("Accept", "application/json")
                    .build()

                licenseHttpClient.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) {
                        false
                    } else {
                        val body = response.body?.string().orEmpty()
                        JSONObject(body).optBoolean("valid", false)
                    }
                }
            } catch (e: Exception) {
                Log.w("MainActivity", "License verification request failed", e)
                false
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (isValid) {
                    prefs.edit().putBoolean("is_pro", true).apply()
                    updateProStatusUI()
                    Toast.makeText(this, "Pro Unlocked Successfully!", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Invalid or unverifiable license key.", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.let { handleSharedIntent(it) }
    }

    private fun handleSharedIntent(intent: Intent) {
        if (Intent.ACTION_VIEW == intent.action) {
            val data = intent.data
            if (data != null && data.scheme == "anyvideodownloader" && data.host == "activate") {
                val txnId = data.getQueryParameter("txn")?.trim().orEmpty()
                if (txnId.isNotEmpty() && !isProUser) {
                    Toast.makeText(this, "Verifying your Pro Lifetime purchase...", Toast.LENGTH_SHORT).show()
                    verifyLicenseKeyServerSide(txnId)
                }
                return
            }
        }

        if (Intent.ACTION_SEND == intent.action) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            val validatedUrl = UrlValidator.extractAndValidateUrl(sharedText)
            if (validatedUrl != null) {
                val frag = findDownloaderFragment()
                if (frag != null) {
                    frag.setUrlText(validatedUrl)
                } else {
                    pendingSharedUrl = validatedUrl
                }
                viewPager.currentItem = 0
            }
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                    1
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    2
                )
            }
        }
    }
}
