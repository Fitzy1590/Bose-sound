package com.fitzy.beampresets

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Phone side: talks to the helper running on the Shield. Every call blocks, so run it off the main thread. */
class ShieldApi(private val host: String) {

    private fun request(method: String, path: String, body: String? = null): String {
        val conn = URL("http://$host:${AutoService.PORT}$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 3000
            conn.readTimeout = 10000
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            } else if (method == "POST") {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(0)
                conn.outputStream.close()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).optString("error") }.getOrNull()
                throw IOException(if (msg.isNullOrBlank()) "The Shield returned HTTP $code" else msg)
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    fun status(): JSONObject = JSONObject(request("GET", "/status"))
    fun setAuto(on: Boolean): JSONObject = JSONObject(request("POST", "/auto?on=" + if (on) "1" else "0"))
    fun apply(presetId: String): JSONObject = JSONObject(request("POST", "/apply?preset=$presetId"))
    fun forgetLearned(): JSONObject = JSONObject(request("DELETE", "/learned"))
    fun presets(): List<Preset> = Preset.listFromJson(request("GET", "/presets"))
    fun savePresets(list: List<Preset>): List<Preset> =
        Preset.listFromJson(request("POST", "/presets", Preset.listToJson(list)))

    companion object {
        /** Looks for the Shield on the home network. Blocks for up to [timeoutMs]. Returns its address or null. */
        @Suppress("DEPRECATION")
        fun discover(context: Context, timeoutMs: Long = 6000): String? {
            val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return scanForShield(context)
            val done = CountDownLatch(1)
            val found = AtomicReference<String?>(null)
            val resolving = AtomicBoolean(false)

            val discovery = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { done.countDown() }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onServiceLost(info: NsdServiceInfo) {}
                override fun onServiceFound(info: NsdServiceInfo) {
                    if (!resolving.compareAndSet(false, true)) return
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            resolving.set(false)
                        }
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            found.set(info.host?.hostAddress)
                            done.countDown()
                        }
                    })
                }
            }
            val viaNsd = try {
                nsd.discoverServices(AutoService.NSD_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
                done.await(timeoutMs, TimeUnit.MILLISECONDS)
                found.get()
            } catch (e: Exception) {
                null
            } finally {
                runCatching { nsd.stopServiceDiscovery(discovery) }
            }
            return viaNsd ?: scanForShield(context) // mDNS blocked or missed: probe the Wi-Fi /24 directly
        }

        private fun scanForShield(context: Context): String? = LanScan.scan(context) { host, net ->
            val conn = net.openConnection(URL("http://$host:${AutoService.PORT}/status")) as HttpURLConnection
            try {
                conn.connectTimeout = 400
                conn.readTimeout = 1500
                host.takeIf {
                    conn.responseCode in 200..299 && conn.inputStream.bufferedReader().use { r -> r.readText() }.contains("\"playing\"")
                }
            } finally {
                conn.disconnect()
            }
        }.firstOrNull()
    }
}
