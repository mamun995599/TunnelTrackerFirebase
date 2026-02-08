package com.tunneltrackerfirebase.data

data class TunnelData(
    val url: String? = null,
    val created_at: String? = null,
    val updated_at: String? = null,
    val status: String = "unknown",
    val local_port: Int = 8080,
    val health_check_count: Int = 0,
    val is_healthy: Boolean = false,
    val failure_reason: String? = null
) {
    fun getDisplayTime(): String {
        return created_at ?: "Unknown"
    }

    fun isOnline(): Boolean {
        return status == "running" && is_healthy
    }
}

data class HistoryItem(
    val url: String? = null,
    val created_at: String? = null,
    val local_port: Int = 8080
)