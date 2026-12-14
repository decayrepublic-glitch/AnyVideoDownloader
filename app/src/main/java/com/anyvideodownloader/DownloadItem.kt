package com.anyvideodownloader

data class DownloadItem(
    val id: String,
    val url: String,
    var title: String = "",
    val isAudio: Boolean = false,
    val quality: String = "Best",
    var progress: Int = 0,
    var speed: String = "0 KB/s",
    var eta: String = "--",
    var status: Status = Status.DOWNLOADING,
    val timestamp: Long = System.currentTimeMillis(),
    var filePath: String? = null,
    var errorMsg: String? = null
) {
    enum class Status {
        QUEUED,
        DOWNLOADING,
        COMPLETED,
        FAILED
    }
}
