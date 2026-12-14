package com.anyvideodownloader

import android.app.Application
import android.content.Context
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.util.concurrent.Executors

class App : Application() {

    companion object {
        private const val TAG = "App"
        private const val PREF_ENGINE = "AVD_ENGINE_PREFS"
        private const val KEY_LAST_YTDLP_UPDATE = "last_ytdlp_update_ms"
        private const val UPDATE_INTERVAL_MS = 24L * 60L * 60L * 1000L // 24 hours

        private val engineLock = Any()
        private val initExecutor = Executors.newSingleThreadExecutor()

        @Volatile
        private var engineInitialized = false

        /**
         * Ensures YoutubeDL and FFmpeg are initialized and not mid-update before execution.
         * Safe to call from any background thread (such as DownloadService).
         */
        fun ensureEngineReady(context: Context) {
            synchronized(engineLock) {
                if (engineInitialized) return
                val appContext = context.applicationContext
                YoutubeDL.getInstance().init(appContext)
                FFmpeg.getInstance().init(appContext)
                engineInitialized = true
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "YoutubeDL and FFmpeg initialized successfully")
                }
            }
        }

        /**
         * Updates yt-dlp via the library's official updater at most once every 24 hours.
         * Synchronized with engineLock so it never races with initialization.
         */
        fun maybeUpdateYtDlp(context: Context) {
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences(PREF_ENGINE, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val lastUpdate = prefs.getLong(KEY_LAST_YTDLP_UPDATE, 0L)
            if (now - lastUpdate < UPDATE_INTERVAL_MS) return

            initExecutor.execute {
                try {
                    ensureEngineReady(appContext)
                    synchronized(engineLock) {
                        val status = YoutubeDL.getInstance()
                            .updateYoutubeDL(appContext, YoutubeDL.UpdateChannel.STABLE)
                        prefs.edit().putLong(KEY_LAST_YTDLP_UPDATE, System.currentTimeMillis()).apply()
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "yt-dlp update check completed: $status")
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "yt-dlp background update skipped: ${e.message}")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        initExecutor.execute {
            try {
                ensureEngineReady(this)
                maybeUpdateYtDlp(this)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize YoutubeDL / FFmpeg", e)
            }
        }

        try {
            AdManager.init(this)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AdManager", e)
        }
    }
}
