package com.tunneltrackerfirebase.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class UrlHealthChecker {

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    sealed class HealthResult {
        data class Healthy(val responseTime: Long) : HealthResult()
        data class Unhealthy(val reason: String) : HealthResult()
    }

    suspend fun checkHealth(url: String): HealthResult = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()

        try {
            val request = Request.Builder()
                .url(url)
                .head()
                .build()

            client.newCall(request).execute().use { response ->
                val time = System.currentTimeMillis() - startTime

                if (response.code < 502) {
                    HealthResult.Healthy(time)
                } else {
                    HealthResult.Unhealthy("HTTP ${response.code}")
                }
            }
        } catch (e: java.net.SocketTimeoutException) {
            HealthResult.Unhealthy("Timeout")
        } catch (e: java.net.UnknownHostException) {
            HealthResult.Unhealthy("DNS failed")
        } catch (e: Exception) {
            HealthResult.Unhealthy(e.message ?: "Error")
        }
    }
}