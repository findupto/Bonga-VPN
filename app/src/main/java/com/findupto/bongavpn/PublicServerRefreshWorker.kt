package com.findupto.bongavpn

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Refreshes the built-in public relay catalogue periodically when network is available. */
class PublicServerRefreshWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        val servers = PublicVpnDirectory.fetch()
        if (servers.isEmpty()) return Result.retry()
        saveCached(applicationContext, servers)
        Result.success()
    } catch (_: Exception) {
        Result.retry()
    }

    companion object {
        private const val WORK_NAME = "bonga_public_server_refresh"
        private const val CACHE_FILE = "public_servers_v1.json"
        private const val MAX_CACHE_BYTES = 16 * 1024 * 1024

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<PublicServerRefreshWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }

        fun saveCached(context: Context, servers: List<PublicVpnServer>) {
            val array = JSONArray()
            servers.take(PublicVpnDirectory.MAX_SERVERS).forEach { server ->
                array.put(JSONObject()
                    .put("host", server.hostName)
                    .put("ip", server.ip)
                    .put("ping", server.pingMs)
                    .put("speed", server.speedBps)
                    .put("country", server.country)
                    .put("countryCode", server.countryCode)
                    .put("sessions", server.sessions)
                    .put("config", server.openVpnConfigBase64))
            }
            val bytes = array.toString().toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_CACHE_BYTES) { "Public server cache exceeds its size limit" }
            val target = File(context.filesDir, CACHE_FILE)
            val temporary = File(context.filesDir, "$CACHE_FILE.tmp")
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        }

        fun readCached(context: Context): List<PublicVpnServer> {
            val file = File(context.filesDir, CACHE_FILE)
            if (!file.isFile || file.length() > MAX_CACHE_BYTES) return emptyList()
            return runCatching {
                val array = JSONArray(file.readText(Charsets.UTF_8))
                (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val ip = item.optString("ip")
                    val config = item.optString("config")
                    if (ip.isBlank() || config.isBlank()) return@mapNotNull null
                    PublicVpnServer(
                        hostName = item.optString("host"),
                        ip = ip,
                        pingMs = item.optInt("ping"),
                        speedBps = item.optLong("speed"),
                        country = item.optString("country"),
                        countryCode = item.optString("countryCode"),
                        sessions = item.optInt("sessions"),
                        openVpnConfigBase64 = config
                    )
                }.take(PublicVpnDirectory.MAX_SERVERS)
            }.getOrDefault(emptyList())
        }
    }
}
