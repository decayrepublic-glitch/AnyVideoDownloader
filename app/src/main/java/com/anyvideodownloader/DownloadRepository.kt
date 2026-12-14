package com.anyvideodownloader

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import org.json.JSONArray
import org.json.JSONObject

object DownloadRepository {

    private const val PREF_NAME = "AVD_DOWNLOADS_STORE"
    private const val KEY_COMPLETED_DOWNLOADS = "completed_downloads"

    private val activeDownloadsMap = LinkedHashMap<String, DownloadItem>()
    private val completedDownloadsList = ArrayList<DownloadItem>()

    private val _activeDownloadsLiveData = MutableLiveData<List<DownloadItem>>(emptyList())
    val activeDownloadsLiveData: LiveData<List<DownloadItem>> = _activeDownloadsLiveData

    private val _completedDownloadsLiveData = MutableLiveData<List<DownloadItem>>(emptyList())
    val completedDownloadsLiveData: LiveData<List<DownloadItem>> = _completedDownloadsLiveData

    private val listeners = mutableListOf<() -> Unit>()
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        loadCompletedFromPrefs()
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyChanges() {
        _activeDownloadsLiveData.postValue(activeDownloadsMap.values.map { it.copy() })
        _completedDownloadsLiveData.postValue(completedDownloadsList.map { it.copy() })
        listeners.forEach { it.invoke() }
    }

    @Synchronized
    fun addDownload(item: DownloadItem) {
        activeDownloadsMap[item.id] = item.copy()
        notifyChanges()
    }

    @Synchronized
    fun updateProgress(id: String, progress: Int, speed: String, eta: String, title: String? = null) {
        val current = activeDownloadsMap[id] ?: return
        activeDownloadsMap[id] = current.copy(
            progress = progress,
            speed = if (speed.isNotBlank()) speed else current.speed,
            eta = if (eta.isNotBlank()) eta else current.eta,
            title = if (!title.isNullOrBlank()) title else current.title,
            status = DownloadItem.Status.DOWNLOADING
        )
        notifyChanges()
    }

    @Synchronized
    fun markCompleted(id: String, filePath: String?, title: String? = null) {
        val current = activeDownloadsMap.remove(id) ?: return
        val completed = current.copy(
            progress = 100,
            status = DownloadItem.Status.COMPLETED,
            speed = "Completed",
            eta = "0s",
            filePath = filePath,
            title = if (!title.isNullOrBlank()) title else current.title,
            errorMsg = null
        )
        completedDownloadsList.add(0, completed)
        saveCompletedToPrefs()
        notifyChanges()
    }

    @Synchronized
    fun markFailed(id: String, errorMsg: String?) {
        val current = activeDownloadsMap.remove(id) ?: return
        val failed = current.copy(
            status = DownloadItem.Status.FAILED,
            errorMsg = errorMsg
        )
        completedDownloadsList.add(0, failed)
        saveCompletedToPrefs()
        notifyChanges()
    }

    @Synchronized
    fun deleteDownload(item: DownloadItem) {
        activeDownloadsMap.remove(item.id)
        completedDownloadsList.removeAll { it.id == item.id }
        saveCompletedToPrefs()
        notifyChanges()
    }

    @Synchronized
    fun clearCompleted() {
        completedDownloadsList.clear()
        saveCompletedToPrefs()
        notifyChanges()
    }

    private fun saveCompletedToPrefs() {
        val jsonArr = JSONArray()
        completedDownloadsList.take(50).forEach { item ->
            val obj = JSONObject().apply {
                put("id", item.id)
                put("url", item.url)
                put("title", item.title)
                put("isAudio", item.isAudio)
                put("quality", item.quality)
                put("filePath", item.filePath ?: "")
                put("errorMsg", item.errorMsg ?: "")
                put("status", item.status.name)
                put("timestamp", item.timestamp)
            }
            jsonArr.put(obj)
        }
        prefs?.edit()?.putString(KEY_COMPLETED_DOWNLOADS, jsonArr.toString())?.apply()
    }

    private fun loadCompletedFromPrefs() {
        val jsonStr = prefs?.getString(KEY_COMPLETED_DOWNLOADS, null) ?: return
        try {
            val jsonArr = JSONArray(jsonStr)
            completedDownloadsList.clear()
            for (i in 0 until jsonArr.length()) {
                val obj = jsonArr.getJSONObject(i)
                val status = try {
                    DownloadItem.Status.valueOf(obj.optString("status", "COMPLETED"))
                } catch (_: Exception) {
                    DownloadItem.Status.COMPLETED
                }
                val filePath = obj.optString("filePath", "").ifEmpty { null }
                val errorMsg = obj.optString("errorMsg", "").ifEmpty { null }
                val item = DownloadItem(
                    id = obj.optString("id", System.currentTimeMillis().toString()),
                    url = obj.optString("url", ""),
                    title = obj.optString("title", ""),
                    isAudio = obj.optBoolean("isAudio", false),
                    quality = obj.optString("quality", "Best"),
                    progress = if (status == DownloadItem.Status.COMPLETED) 100 else 0,
                    status = status,
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                    filePath = filePath,
                    errorMsg = errorMsg
                )
                completedDownloadsList.add(item)
            }
            _completedDownloadsLiveData.postValue(completedDownloadsList.map { it.copy() })
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
