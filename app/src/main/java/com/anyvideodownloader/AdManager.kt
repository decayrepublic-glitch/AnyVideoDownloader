package com.anyvideodownloader

import android.app.Activity
import android.content.Context
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.yandex.mobile.ads.appopenad.AppOpenAd
import com.yandex.mobile.ads.appopenad.AppOpenAdEventListener
import com.yandex.mobile.ads.appopenad.AppOpenAdLoadListener
import com.yandex.mobile.ads.appopenad.AppOpenAdLoader
import com.yandex.mobile.ads.banner.BannerAdEventListener
import com.yandex.mobile.ads.banner.BannerAdSize
import com.yandex.mobile.ads.banner.BannerAdView
import com.yandex.mobile.ads.common.AdError
import com.yandex.mobile.ads.common.AdRequest
import com.yandex.mobile.ads.common.AdRequestError
import com.yandex.mobile.ads.common.ImpressionData
import com.yandex.mobile.ads.common.YandexAds
import com.yandex.mobile.ads.interstitial.InterstitialAd
import com.yandex.mobile.ads.interstitial.InterstitialAdEventListener
import com.yandex.mobile.ads.interstitial.InterstitialAdLoadListener
import com.yandex.mobile.ads.interstitial.InterstitialAdLoader
import com.yandex.mobile.ads.rewarded.Reward
import com.yandex.mobile.ads.rewarded.RewardedAd
import com.yandex.mobile.ads.rewarded.RewardedAdEventListener
import com.yandex.mobile.ads.rewarded.RewardedAdLoadListener
import com.yandex.mobile.ads.rewarded.RewardedAdLoader
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Single-SDK Yandex Mobile Ads manager (with Unity Ads mediated via Yandex waterfall).
 */
object AdManager {

    private const val TAG = "AdManager"

    // Injected at build time from local.properties / CI env vars (defaults to Yandex demo units in debug).
    private val bannerAdUnitId: String get() = BuildConfig.YANDEX_BANNER_AD_UNIT_ID
    private val interstitialAdUnitId: String get() = BuildConfig.YANDEX_INTERSTITIAL_AD_UNIT_ID
    private val rewardedAdUnitId: String get() = BuildConfig.YANDEX_REWARDED_AD_UNIT_ID
    private val appOpenAdUnitId: String get() = BuildConfig.YANDEX_APP_OPEN_AD_UNIT_ID

    private val isConfigured: Boolean
        get() = bannerAdUnitId.isNotBlank() ||
            interstitialAdUnitId.isNotBlank() ||
            rewardedAdUnitId.isNotBlank() ||
            appOpenAdUnitId.isNotBlank()

    private val initStarted = AtomicBoolean(false)
    private val sdkReady = AtomicBoolean(false)

    // Keep strong references to loaders so requests aren't garbage-collected mid-flight.
    private var interstitialLoader: InterstitialAdLoader? = null
    private var rewardedLoader: RewardedAdLoader? = null
    private var appOpenLoader: AppOpenAdLoader? = null

    // Preloaded Ad Instances
    private var interstitialAd: InterstitialAd? = null
    private var rewardedAd: RewardedAd? = null
    private var appOpenAd: AppOpenAd? = null

    private data class PendingBanner(
        val activityRef: WeakReference<Activity>,
        val containerRef: WeakReference<ViewGroup>,
        val isProUser: Boolean
    )

    @Volatile
    private var pendingBanner: PendingBanner? = null

    fun init(context: Context) {
        if (!initStarted.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context

        if (!isConfigured) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "No Yandex Ad Unit IDs configured — ads disabled.")
            }
            return
        }

        try {
            YandexAds.initialize(appContext) {
                sdkReady.set(true)
                if (BuildConfig.DEBUG) Log.d(TAG, "Yandex Mobile Ads SDK initialized")
                preloadFullScreenAds(appContext)
                retryPendingBanner()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Yandex SDK init error", e)
        }
    }

    private fun retryPendingBanner() {
        val pending = pendingBanner ?: return
        val activity = pending.activityRef.get() ?: return
        val container = pending.containerRef.get() ?: return
        if (activity.isFinishing || activity.isDestroyed) return

        activity.runOnUiThread {
            if (!activity.isFinishing && !activity.isDestroyed) {
                loadBanner(activity, container, pending.isProUser)
            }
        }
    }

    // =========================================================================
    // BANNER ADS
    // =========================================================================

    fun destroyBanner(container: ViewGroup) {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child is BannerAdView) {
                runCatching { child.destroy() }
            }
        }
        container.removeAllViews()
    }

    fun loadBanner(activity: Activity, container: ViewGroup, isProUser: Boolean) {
        if (isProUser || bannerAdUnitId.isBlank()) {
            pendingBanner = null
            destroyBanner(container)
            container.visibility = View.GONE
            return
        }

        if (!sdkReady.get()) {
            pendingBanner = PendingBanner(WeakReference(activity), WeakReference(container), isProUser)
            if (BuildConfig.DEBUG) Log.d(TAG, "Deferring Yandex banner until SDK finishes initializing")
            return
        }

        pendingBanner = null
        destroyBanner(container)
        container.visibility = View.VISIBLE

        try {
            val bannerView = BannerAdView(activity)
            val density = activity.resources.displayMetrics.density
            val widthPx = if (container.width > 0) {
                container.width
            } else {
                activity.resources.displayMetrics.widthPixels
            }
            val adWidthDp = (widthPx / density).roundToInt().coerceAtLeast(320)
            bannerView.setAdSize(BannerAdSize.sticky(activity, adWidthDp))

            bannerView.setBannerAdEventListener(object : BannerAdEventListener {
                override fun onAdLoaded() {
                    if (BuildConfig.DEBUG) Log.d(TAG, "Yandex Banner loaded ($bannerAdUnitId)")
                }

                override fun onAdFailedToLoad(error: AdRequestError) {
                    Log.w(TAG, "Yandex Banner failed (${error.code}): ${error.description}")
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            container.visibility = View.GONE
                        }
                    }
                }

                override fun onAdClicked() {}
                override fun onImpression(impressionData: ImpressionData?) {}
            })

            val params = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            container.addView(bannerView, params)
            bannerView.loadAd(AdRequest.Builder(bannerAdUnitId).build())
        } catch (e: Exception) {
            Log.e(TAG, "Error loading Yandex Banner", e)
            container.visibility = View.GONE
        }
    }

    // =========================================================================
    // PRELOADING FULL-SCREEN ADS
    // =========================================================================

    private fun preloadFullScreenAds(context: Context) {
        val appContext = context.applicationContext ?: context
        preloadInterstitial(appContext)
        preloadRewarded(appContext)
        preloadAppOpen(appContext)
    }

    private fun preloadInterstitial(appContext: Context) {
        if (interstitialAdUnitId.isBlank()) return
        try {
            val loader = interstitialLoader ?: InterstitialAdLoader(appContext).also {
                interstitialLoader = it
            }
            loader.loadAd(
                AdRequest.Builder(interstitialAdUnitId).build(),
                object : InterstitialAdLoadListener {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        interstitialAd = ad
                        if (BuildConfig.DEBUG) Log.d(TAG, "Yandex Interstitial preloaded ($interstitialAdUnitId)")
                    }

                    override fun onAdFailedToLoad(error: AdRequestError) {
                        Log.w(TAG, "Yandex Interstitial failed (${error.code}): ${error.description}")
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Yandex Interstitial preload error", e)
        }
    }

    private fun preloadRewarded(appContext: Context) {
        if (rewardedAdUnitId.isBlank()) return
        try {
            val loader = rewardedLoader ?: RewardedAdLoader(appContext).also {
                rewardedLoader = it
            }
            loader.loadAd(
                AdRequest.Builder(rewardedAdUnitId).build(),
                object : RewardedAdLoadListener {
                    override fun onAdLoaded(ad: RewardedAd) {
                        rewardedAd = ad
                        if (BuildConfig.DEBUG) Log.d(TAG, "Yandex Rewarded preloaded ($rewardedAdUnitId)")
                    }

                    override fun onAdFailedToLoad(error: AdRequestError) {
                        Log.w(TAG, "Yandex Rewarded failed (${error.code}): ${error.description}")
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Yandex Rewarded preload error", e)
        }
    }

    private fun preloadAppOpen(appContext: Context) {
        if (appOpenAdUnitId.isBlank()) return
        try {
            val loader = appOpenLoader ?: AppOpenAdLoader(appContext).also {
                appOpenLoader = it
            }
            loader.loadAd(
                AdRequest.Builder(appOpenAdUnitId).build(),
                object : AppOpenAdLoadListener {
                    override fun onAdLoaded(ad: AppOpenAd) {
                        appOpenAd = ad
                        if (BuildConfig.DEBUG) Log.d(TAG, "Yandex App Open preloaded ($appOpenAdUnitId)")
                    }

                    override fun onAdFailedToLoad(error: AdRequestError) {
                        Log.w(TAG, "Yandex App Open failed (${error.code}): ${error.description}")
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Yandex App Open preload error", e)
        }
    }

    // =========================================================================
    // SHOW INTERSTITIAL / APP OPEN ADS
    // =========================================================================

    fun showInterstitialAd(activity: Activity, isProUser: Boolean, onDismissed: () -> Unit = {}) {
        val finished = AtomicBoolean(false)
        val finishOnce = {
            if (finished.compareAndSet(false, true)) {
                activity.runOnUiThread { onDismissed() }
            }
        }

        if (isProUser || !isConfigured) {
            finishOnce()
            return
        }

        try {
            val interstitial = interstitialAd
            val appOpen = appOpenAd

            if (interstitial != null) {
                interstitialAd = null
                interstitial.setAdEventListener(object : InterstitialAdEventListener {
                    override fun onAdShown() {}
                    override fun onAdFailedToShow(adError: AdError) {
                        preloadInterstitial(activity.applicationContext)
                        finishOnce()
                    }

                    override fun onAdDismissed() {
                        preloadInterstitial(activity.applicationContext)
                        finishOnce()
                    }

                    override fun onAdClicked() {}
                    override fun onAdImpression(impressionData: ImpressionData?) {}
                })
                interstitial.show(activity)
            } else if (appOpen != null) {
                appOpenAd = null
                appOpen.setAdEventListener(object : AppOpenAdEventListener {
                    override fun onAdShown() {}
                    override fun onAdFailedToShow(adError: AdError) {
                        preloadAppOpen(activity.applicationContext)
                        finishOnce()
                    }

                    override fun onAdDismissed() {
                        preloadAppOpen(activity.applicationContext)
                        finishOnce()
                    }

                    override fun onAdClicked() {}
                    override fun onAdImpression(impressionData: ImpressionData?) {}
                })
                appOpen.show(activity)
            } else {
                if (BuildConfig.DEBUG) Log.d(TAG, "No interstitial ready yet — proceeding without blocking.")
                if (sdkReady.get()) {
                    preloadInterstitial(activity.applicationContext)
                }
                finishOnce()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error showing Yandex interstitial ad", e)
            finishOnce()
        }
    }

    // =========================================================================
    // SHOW REWARDED ADS
    // =========================================================================

    fun showRewardedAd(activity: Activity, isProUser: Boolean, onRewarded: () -> Unit) {
        if (isProUser || !isConfigured) {
            onRewarded()
            return
        }

        try {
            val ad = rewardedAd
            if (ad != null) {
                rewardedAd = null
                ad.setAdEventListener(object : RewardedAdEventListener {
                    override fun onAdShown() {}
                    override fun onAdFailedToShow(adError: AdError) {
                        preloadRewarded(activity.applicationContext)
                    }

                    override fun onAdDismissed() {
                        preloadRewarded(activity.applicationContext)
                    }

                    override fun onAdClicked() {}
                    override fun onAdImpression(impressionData: ImpressionData?) {}
                    override fun onRewarded(reward: Reward) {
                        activity.runOnUiThread { onRewarded() }
                    }
                })
                ad.show(activity)
            } else {
                if (BuildConfig.DEBUG) Log.d(TAG, "No rewarded ad ready yet.")
                if (sdkReady.get()) {
                    preloadRewarded(activity.applicationContext)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error showing Yandex rewarded ad", e)
        }
    }
}
