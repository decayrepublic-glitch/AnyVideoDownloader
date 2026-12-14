package com.anyvideodownloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DownloadService : Service() {

    companion object {
        private const val CHANNEL_ID = "avd_channel"
        private const val FOREGROUND_NOTIFICATION_ID = 1
        private const val TAG = "DownloadService"
        private const val MAX_DIRECT_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB safety cap
    }

    private val activeTasks = AtomicInteger(0)
    private val completionNotificationId = AtomicInteger(100)
    private val downloadExecutor = Executors.newFixedThreadPool(2)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY

        createNotificationChannel()
        val notification = buildNotification("Preparing download...")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification)
        }

        val rawUrl = intent.getStringExtra("url") ?: ""
        val isAudio = intent.getBooleanExtra("is_audio", false)
        val quality = intent.getStringExtra("quality") ?: "Best Quality"
        val downloadId = intent.getStringExtra("download_id") ?: System.currentTimeMillis().toString()

        DownloadRepository.init(applicationContext)
        activeTasks.incrementAndGet()

        downloadExecutor.execute {
            try {
                executeDownload(downloadId, rawUrl, isAudio, quality)
            } finally {
                if (activeTasks.decrementAndGet() <= 0) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        downloadExecutor.shutdown()
    }

    private fun executeDownload(downloadId: String, rawUrl: String, isAudio: Boolean, quality: String) {
        val url = UrlValidator.extractAndValidateUrl(rawUrl)
        if (url == null) {
            val failedItem = DownloadItem(
                id = downloadId,
                url = rawUrl.take(200),
                title = "Invalid URL",
                isAudio = isAudio,
                quality = quality,
                status = DownloadItem.Status.FAILED,
                errorMsg = "Only valid public http:// or https:// links are supported."
            )
            DownloadRepository.addDownload(failedItem)
            DownloadRepository.markFailed(downloadId, failedItem.errorMsg)
            showCompletionNotification("Download Failed", failedItem.errorMsg ?: "Invalid URL")
            return
        }

        val initialTitle = UrlValidator.extractTitleFromUrl(url)
        val downloadItem = DownloadItem(
            id = downloadId,
            url = url,
            title = initialTitle,
            isAudio = isAudio,
            quality = quality,
            progress = 0,
            speed = "Starting...",
            eta = "--",
            status = DownloadItem.Status.DOWNLOADING
        )
        DownloadRepository.addDownload(downloadItem)

        val workDir = createWorkDir(downloadId)
        try {
            // Fast path: direct media file links (only when path ends in a media extension
            // and the server does not return an HTML page).
            if (UrlValidator.isDirectMediaUrl(url)) {
                try {
                    val savedRef = performDirectHttpDownload(downloadId, url, isAudio, initialTitle, workDir)
                    if (savedRef != null) {
                        DownloadRepository.markCompleted(downloadId, savedRef.uriOrPath, savedRef.displayName)
                        showCompletionNotification("Download Complete!", "Saved ${savedRef.displayName} to Downloads")
                        return
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Direct HTTP download skipped/failed, falling back to yt-dlp: ${e.message}")
                }
            }

            // Primary engine: on-device yt-dlp + FFmpeg
            updateNotification("Initializing downloader engine...")
            App.ensureEngineReady(applicationContext)

            val request = buildYtDlpRequest(url, workDir, isAudio, quality)
            updateNotification("Downloading media...")

            val speedRegex = Regex("""(\d+(?:\.\d+)?\s*[KMGkmg]i?[Bb]/s)""")
            val etaRegex = Regex("""ETA\s+([0-9:]+)""")
            var lastProgress = -1

            val response = YoutubeDL.getInstance().execute(request) { progress, etaInSeconds, line ->
                val currentProgress = progress.toInt().coerceIn(0, 100)
                val speedMatch = speedRegex.find(line)?.value ?: ""
                val etaText = if (etaInSeconds > 0) {
                    val minutes = etaInSeconds / 60
                    val seconds = etaInSeconds % 60
                    if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
                } else {
                    etaRegex.find(line)?.groupValues?.getOrNull(1) ?: "--"
                }

                DownloadRepository.updateProgress(
                    id = downloadId,
                    progress = currentProgress,
                    speed = speedMatch.ifEmpty { "Downloading" },
                    eta = etaText
                )

                if (currentProgress > lastProgress || speedMatch.isNotEmpty()) {
                    lastProgress = currentProgress
                    val subText = if (speedMatch.isNotEmpty()) {
                        "$currentProgress% ($speedMatch • ETA $etaText)"
                    } else {
                        "$currentProgress%"
                    }
                    updateNotificationProgress(subText, currentProgress)
                }
            }

            if (BuildConfig.DEBUG) {
                Log.d(TAG, "yt-dlp finished with exitCode=${response.exitCode}")
            }

            val outputFile = findCompletedOutputFile(workDir)
                ?: throw IllegalStateException("Downloader finished but no media file was produced.")

            updateNotification("Saving to Downloads...")
            val savedRef = saveToPublicDownloads(outputFile, isAudio)

            DownloadRepository.markCompleted(downloadId, savedRef.uriOrPath, savedRef.displayName)
            showCompletionNotification("Download Complete!", "Saved ${savedRef.displayName} to Downloads")

        } catch (e: Exception) {
            val cleanError = formatUserError(e)
            Log.e(TAG, "Download failed: $cleanError", e)
            DownloadRepository.markFailed(downloadId, cleanError)
            showCompletionNotification("Download Failed", cleanError)
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun buildYtDlpRequest(
        url: String,
        workDir: File,
        isAudio: Boolean,
        quality: String
    ): YoutubeDLRequest {
        // Defense-in-depth: guarantee URL cannot be interpreted as a yt-dlp CLI flag.
        // Note: Do NOT add "--" here because youtubedl-android appends internal options
        // (--no-cache-dir, --js-runtimes, --ffmpeg-location) after user options.
        require(url.startsWith("https://") || url.startsWith("http://")) {
            "Invalid URL scheme"
        }

        val request = YoutubeDLRequest(url)
        val outputPattern = "${workDir.absolutePath}/%(title).80s.%(ext)s"

        request.addOption("-o", outputPattern)
        request.addOption("--restrict-filenames")
        request.addOption("--no-mtime")
        request.addOption("--no-playlist")
        request.addOption("--retries", "3")
        request.addOption("--fragment-retries", "3")

        if (isAudio) {
            request.addOption("-x")
            request.addOption("--audio-format", "mp3")
            val audioQuality = when {
                quality.contains("320") || quality.contains("Best", ignoreCase = true) -> "0"
                quality.contains("192") -> "2"
                quality.contains("128") -> "5"
                else -> "0"
            }
            request.addOption("--audio-quality", audioQuality)
        } else {
            val formatSelector = when {
                quality.contains("1080") ->
                    "bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"
                quality.contains("720") ->
                    "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=720]+bestaudio/best[height<=720]/best"
                quality.contains("480") ->
                    "bestvideo[height<=480][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=480]+bestaudio/best[height<=480]/best"
                quality.contains("360") ->
                    "bestvideo[height<=360][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=360]+bestaudio/best[height<=360]/best"
                else ->
                    "bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best"
            }
            request.addOption("-f", formatSelector)
            request.addOption("--merge-output-format", "mp4")
        }

        return request
    }

    private fun performDirectHttpDownload(
        downloadId: String,
        urlString: String,
        isAudio: Boolean,
        title: String,
        workDir: File
    ): SavedFileRef? {
        val req = Request.Builder()
            .url(urlString)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
            .header("Accept", "*/*")
            .build()

        httpClient.newCall(req).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}")
            }

            val contentType = response.header("Content-Type")?.lowercase(Locale.ROOT) ?: ""
            if (contentType.startsWith("text/html") || contentType.startsWith("text/plain")) {
                // Not a direct media binary; let yt-dlp extract the real stream.
                return null
            }

            val body = response.body ?: throw IllegalStateException("Empty response body")
            val contentLength = body.contentLength()
            if (contentLength > MAX_DIRECT_DOWNLOAD_BYTES) {
                throw IllegalStateException("File exceeds maximum allowed download size.")
            }

            val ext = inferExtension(urlString, contentType, isAudio)
            val safeStem = UrlValidator.sanitizeFilename(title)
            val tempFile = File(workDir, "${safeStem}_${System.currentTimeMillis() % 10000}.$ext")
            require(tempFile.canonicalPath.startsWith(workDir.canonicalPath + File.separator)) {
                "Invalid target path"
            }

            body.byteStream().use { input ->
                tempFile.outputStream().use { output ->
                    val buffer = ByteArray(16384)
                    var bytesRead: Int
                    var totalRead = 0L
                    var lastProgress = -1
                    val startTime = System.currentTimeMillis()

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        totalRead += bytesRead
                        if (totalRead > MAX_DIRECT_DOWNLOAD_BYTES) {
                            throw IllegalStateException("Download exceeded maximum allowed size.")
                        }
                        output.write(buffer, 0, bytesRead)

                        if (contentLength > 0) {
                            val progress = ((totalRead * 100) / contentLength).toInt().coerceIn(0, 100)
                            val elapsedSec = (System.currentTimeMillis() - startTime) / 1000.0
                            val speedStr = if (elapsedSec > 0.1) {
                                val speedMbps = (totalRead / (1024.0 * 1024.0)) / elapsedSec
                                String.format(Locale.US, "%.2f MB/s", speedMbps)
                            } else {
                                "Downloading"
                            }

                            if (progress > lastProgress) {
                                lastProgress = progress
                                DownloadRepository.updateProgress(downloadId, progress, speedStr, "--")
                                updateNotificationProgress("Downloading... $progress% ($speedStr)", progress)
                            }
                        }
                    }
                }
            }

            return saveToPublicDownloads(tempFile, isAudio)
        }
    }

    private data class SavedFileRef(val uriOrPath: String, val displayName: String)

    /**
     * Exports a completed file from the app-private working directory into the user's
     * public Downloads folder using MediaStore on Android 10+ (Scoped Storage) or
     * direct filesystem write + MediaScanner on Android 7-9.
     */
    private fun saveToPublicDownloads(sourceFile: File, isAudio: Boolean): SavedFileRef {
        val ext = sourceFile.extension.lowercase(Locale.ROOT).ifBlank { if (isAudio) "mp3" else "mp4" }
        val safeBase = UrlValidator.sanitizeFilename(sourceFile.nameWithoutExtension)
        val displayName = "$safeBase.$ext"
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (isAudio) "audio/mpeg" else "video/mp4"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = applicationContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AnyVideoDownloader")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create entry in MediaStore Downloads.")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: throw IllegalStateException("Could not open MediaStore output stream.")

                val completeValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, completeValues, null, null)
                return SavedFileRef(uri.toString(), displayName)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "AnyVideoDownloader"
            )
            publicDir.mkdirs()

            var destFile = File(publicDir, displayName)
            if (destFile.exists()) {
                destFile = File(publicDir, "${safeBase}_${System.currentTimeMillis() % 10000}.$ext")
            }
            require(destFile.canonicalPath.startsWith(publicDir.canonicalPath + File.separator)) {
                "Invalid destination path"
            }

            sourceFile.inputStream().use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            MediaScannerConnection.scanFile(
                applicationContext,
                arrayOf(destFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            return SavedFileRef(destFile.absolutePath, destFile.name)
        }
    }

    private fun createWorkDir(downloadId: String): File {
        val base = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: cacheDir
        val safeId = UrlValidator.sanitizeFilename(downloadId, fallback = System.currentTimeMillis().toString())
        val dir = File(base, "work_$safeId")
        dir.mkdirs()
        return dir
    }

    private fun findCompletedOutputFile(workDir: File): File? {
        val ignoredExtensions = setOf("part", "ytdl", "tmp", "temp", "webp", "jpg", "png", "json")
        val candidates = workDir.listFiles()
            ?.filter { it.isFile && it.length() > 0 && it.extension.lowercase(Locale.ROOT) !in ignoredExtensions }
            ?: emptyList()
        return candidates.maxByOrNull { it.length() }
    }

    private fun inferExtension(urlString: String, contentType: String, isAudio: Boolean): String {
        val pathExt = urlString.substringBefore("?").substringBefore("#")
            .substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
        if (pathExt.length in 2..5 && pathExt.all { it.isLetterOrDigit() }) {
            return pathExt
        }
        val mimeExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(contentType.substringBefore(";"))
        if (!mimeExt.isNullOrBlank()) return mimeExt
        return if (isAudio) "mp3" else "mp4"
    }

    private fun formatUserError(e: Exception): String {
        val raw = e.message.orEmpty()
        val errorLine = raw.lines()
            .lastOrNull { it.contains("ERROR:", ignoreCase = true) }
            ?.substringAfter("ERROR:", "")
            ?.trim()
        return when {
            !errorLine.isNullOrBlank() -> errorLine.take(160)
            raw.isNotBlank() -> raw.lines().first().trim().take(160)
            else -> "Download failed"
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Any Video Downloader")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(FOREGROUND_NOTIFICATION_ID, buildNotification(text))
    }

    private fun updateNotificationProgress(text: String, progress: Int) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Any Video Downloader")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, progress, false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
        nm.notify(FOREGROUND_NOTIFICATION_ID, n)
    }

    private fun showCompletionNotification(title: String, message: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        nm.notify(completionNotificationId.incrementAndGet(), n)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?) = null
}
