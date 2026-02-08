package com.tunneltrackerfirebase.firebase

import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tunneltrackerfirebase.data.HistoryItem
import com.tunneltrackerfirebase.data.TunnelData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class FirebaseRepository(private val databaseUrl: String) {

    companion object {
        private const val TAG = "FirebaseRepository"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val gson = Gson()

    // Sealed class for results
    sealed class Result<out T> {
        data class Success<T>(val data: T) : Result<T>()
        data class Error(val message: String) : Result<Nothing>()
    }

    private fun buildUrl(path: String): String {
        return "${databaseUrl.trimEnd('/')}/$path.json"
    }

    suspend fun getTunnelData(): Result<TunnelData> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("tunnel")
            Log.d(TAG, "Fetching: $url")

            val request = Request.Builder()
                .url(url)
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string()

                    if (body.isNullOrBlank() || body == "null") {
                        return@withContext Result.Error("No tunnel data found")
                    }

                    val data = gson.fromJson(body, TunnelData::class.java)
                    Log.d(TAG, "Got tunnel: ${data.url}")
                    return@withContext Result.Success(data)
                } else {
                    return@withContext Result.Error("HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error: ${e.message}", e)
            return@withContext Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getHistory(): Result<List<HistoryItem>> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("tunnel_history")
            Log.d(TAG, "Fetching history: $url")

            val request = Request.Builder()
                .url(url)
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string()

                    if (body.isNullOrBlank() || body == "null") {
                        return@withContext Result.Success(emptyList())
                    }

                    val type = object : TypeToken<Map<String, HistoryItem>>() {}.type
                    val map: Map<String, HistoryItem> = gson.fromJson(body, type)

                    val list = map.values.toList().sortedByDescending { it.created_at }
                    return@withContext Result.Success(list)
                } else {
                    return@withContext Result.Error("HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "History error: ${e.message}", e)
            return@withContext Result.Success(emptyList())
        }
    }

    suspend fun testConnection(): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("test")
            Log.d(TAG, "Testing: $url")

            val request = Request.Builder()
                .url(url)
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                return@withContext if (response.isSuccessful) {
                    Result.Success(true)
                } else {
                    Result.Error("HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Test error: ${e.message}", e)
            return@withContext Result.Error(e.message ?: "Connection failed")
        }
    }
}