package com.fitzy.beampresets

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Runs on the Shield. Android keeps a notification listener running in the
 * background once you grant it access, and that same access lets us read
 * which app is playing media and the title of what's playing.
 */
class AutoService : NotificationListenerService() {

    data class Status(
        val app: String? = null,
        val title: String? = null,
        val playing: Boolean = false,
        /** The last app used other than the home screen and this app. Used to assign rules. */
        val recentApp: String? = null,
        val wanted: String? = null,
        val reason: String = "Starting up",
        val applied: String? = null,
        val manual: Boolean = false,
        val error: String? = null,
        val updatedAt: Long = 0L,
    )

    companion object {
        const val PORT = 8095
        const val NSD_TYPE = "_beampresets._tcp."
        const val TICK_MS = 4000L

        @Volatile var instance: AutoService? = null
            private set

        @Volatile var status = Status()
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var store: Store
    private var server: ServerSocket? = null
    private var nsd: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    private var pending: String? = null
    private var stableTicks = 0
    private var lastApplied: String? = null
    private var manualOverride = false
    private var lastContentKey: String? = null
    private var recentApp: String? = null

    private val tick = object : Runnable {
        override fun run() {
            worker.execute { runCatching { poll() }.onFailure { status = status.copy(error = it.message) } }
            main.postDelayed(this, TICK_MS)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        store = Store(this)
        instance = this
        main.removeCallbacks(tick)
        main.post(tick)
        startServer()
        registerNsd()
    }

    override fun onListenerDisconnected() {
        shutdown()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        main.removeCallbacks(tick)
        runCatching { server?.close() }
        server = null
        nsdListener?.let { l -> runCatching { nsd?.unregisterService(l) } }
        nsdListener = null
        if (instance === this) instance = null
    }

    // ---- Working out what's playing -------------------------------------------------------

    private data class NowPlaying(val pkg: String?, val title: String?, val playing: Boolean)

    private fun nowPlaying(): NowPlaying {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val controllers = try {
            msm.getActiveSessions(ComponentName(this, AutoService::class.java))
        } catch (e: SecurityException) {
            emptyList()
        }
        val active = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (active != null) {
            if (active.packageName != packageName) recentApp = active.packageName
            val md = active.metadata
            val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            return NowPlaying(active.packageName, title, true)
        }
        // Nothing reports playing (some apps don't). Fall back to the app on screen.
        return NowPlaying(foregroundApp(), null, false)
    }

    private fun homePackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet()
    }

    private fun foregroundApp(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - 6 * 60 * 60 * 1000L, now) ?: return null
        val homes = homePackages()
        val e = UsageEvents.Event()
        var last: String? = null
        var recent: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                last = e.packageName
                if (last != packageName && last !in homes) recent = last
            }
        }
        if (recent != null) recentApp = recent
        if (last == null || last == packageName || last in homes) return null
        return last
    }

    private fun poll() {
        val now = nowPlaying()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val decision = Classifier.decide(store, now.pkg, now.title, hour)

        val key = "${now.pkg}|${now.title}|${decision.presetId}"
        if (key != lastContentKey) {
            lastContentKey = key
            manualOverride = false // new content: automation takes over again
        }
        status = status.copy(
            app = now.pkg, title = now.title, playing = now.playing, recentApp = recentApp,
            wanted = decision.presetId, reason = decision.reason, manual = manualOverride,
            updatedAt = System.currentTimeMillis(),
        )

        val wanted = decision.presetId
        if (!store.autoEnabled || manualOverride || wanted == null) {
            pending = null
            stableTicks = 0
            return
        }
        // Wait for two readings in a row so skipping through apps doesn't flip the sound.
        if (wanted != pending) {
            pending = wanted
            stableTicks = 1
            return
        }
        stableTicks++
        if (stableTicks >= 2 && wanted != lastApplied) applyNow(wanted, manual = false)
    }

    /** Sends a preset to the Beam. Call on [worker]. */
    private fun applyNow(id: String, manual: Boolean): String? {
        val preset = store.preset(id) ?: return "Unknown preset $id"
        val ip = store.beamIp ?: return "Pick your Beam in the app first".also {
            status = status.copy(error = it)
        }
        return try {
            SonosClient(ip).apply(preset.sound)
            lastApplied = id
            if (manual) manualOverride = true
            status = status.copy(applied = id, manual = manualOverride, error = null, updatedAt = System.currentTimeMillis())
            null
        } catch (e: Exception) {
            val msg = "Couldn't reach the Beam at $ip: ${e.message}"
            status = status.copy(error = msg)
            msg
        }
    }

    /** From the Shield's own screen or the phone: apply now and pause automation until the content changes. */
    fun applyManual(id: String, done: (String?) -> Unit = {}) {
        worker.execute { done(applyNow(id, manual = true)) }
    }

    /** Re-run the rules straight away, e.g. after a setting changes. */
    fun reevaluate() {
        worker.execute {
            lastApplied = null
            manualOverride = false
            pending = null
            runCatching { poll() }
        }
    }

    // ---- Phone remote: a tiny HTTP server on the home network ------------------------------

    private fun registerNsd() {
        val manager = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "Beam Presets Shield"
            serviceType = NSD_TYPE
            port = PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            nsd = manager
            nsdListener = listener
        }
    }

    private fun startServer() {
        if (server != null) return
        val socket = try {
            ServerSocket(PORT).apply { reuseAddress = true }
        } catch (e: Exception) {
            status = status.copy(error = "Phone remote unavailable: ${e.message}")
            return
        }
        server = socket
        Thread({
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (e: Exception) { break }
                Thread({ handle(client) }, "beam-http-client").start()
            }
        }, "beam-http").start()
    }

    fun statusJson(): JSONObject {
        val s = status
        return JSONObject()
            .put("app", s.app ?: JSONObject.NULL)
            .put("title", s.title ?: JSONObject.NULL)
            .put("playing", s.playing)
            .put("wanted", s.wanted ?: JSONObject.NULL)
            .put("reason", s.reason)
            .put("applied", s.applied ?: JSONObject.NULL)
            .put("manual", s.manual)
            .put("error", s.error ?: JSONObject.NULL)
            .put("auto", store.autoEnabled)
            .put("beamIp", store.beamIp ?: JSONObject.NULL)
            .put("beamName", store.beamName ?: JSONObject.NULL)
    }

    private fun handle(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val requestLine = reader.readLine() ?: return
            var length = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    length = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }
            val body = if (length > 0) {
                val buf = CharArray(length)
                var read = 0
                while (read < length) {
                    val n = reader.read(buf, read, length - read)
                    if (n < 0) break
                    read += n
                }
                String(buf, 0, read)
            } else ""

            val parts = requestLine.split(" ")
            val method = parts.getOrElse(0) { "GET" }
            val target = parts.getOrElse(1) { "/" }
            val path = target.substringBefore("?")
            val query = target.substringAfter("?", "").split("&").filter { it.contains("=") }.associate {
                URLDecoder.decode(it.substringBefore("="), "UTF-8") to URLDecoder.decode(it.substringAfter("="), "UTF-8")
            }

            val (code, payload) = try {
                route(method, path, query, body)
            } catch (e: Exception) {
                400 to JSONObject().put("error", e.message ?: "Bad request").toString()
            }
            val bytes = payload.toByteArray()
            val reason = if (code == 200) "OK" else "Error"
            val out = sock.getOutputStream()
            out.write(("HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
            out.write(bytes)
            out.flush()
        }
    }

    private fun route(method: String, path: String, q: Map<String, String>, body: String): Pair<Int, String> {
        return when {
            path == "/status" -> 200 to statusJson().toString()
            path == "/presets" && method == "GET" -> 200 to Preset.listToJson(store.presets)
            path == "/presets" && method == "POST" -> {
                val list = Preset.listFromJson(body)
                require(list.isNotEmpty()) { "No presets sent" }
                store.presets = list
                200 to Preset.listToJson(store.presets)
            }
            path == "/auto" && method == "POST" -> {
                store.autoEnabled = q["on"] == "1"
                reevaluate()
                200 to statusJson().toString()
            }
            path == "/apply" && method == "POST" -> {
                val id = q["preset"] ?: throw IllegalArgumentException("Missing preset")
                val latch = CountDownLatch(1)
                var result: String? = "Timed out talking to the Beam"
                applyManual(id) { r -> result = r; latch.countDown() }
                latch.await(8, TimeUnit.SECONDS)
                if (result == null) 200 to statusJson().toString()
                else 502 to JSONObject().put("error", result).toString()
            }
            path == "/rules" && method == "GET" -> 200 to JSONObject(store.rules as Map<*, *>).toString()
            else -> 404 to JSONObject().put("error", "Not found").toString()
        }
    }
}
