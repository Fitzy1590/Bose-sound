package com.fitzy.beampresets

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.widget.Toast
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
        val artist: String? = null,
        val format: String? = null,
        val playing: Boolean = false,
        /** The last app used other than the home screen and this app. Used to assign rules. */
        val recentApp: String? = null,
        val wanted: String? = null,
        val reason: String = "Starting up",
        val confidence: Int = 0,
        val applied: String? = null,
        val manual: Boolean = false,
        val note: String? = null,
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
    // At most 8 requests at once and 8 waiting; the :8095 server has no auth.
    private val clients = java.util.concurrent.ThreadPoolExecutor(
        2, 8, 30, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.ArrayBlockingQueue(8),
    )
    private var nsd: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    private var pending: String? = null
    private var stableTicks = 0
    private var lastApplied: String? = null
    private var manualOverride = false
    private var lastContentKey: String? = null
    private var recentApp: String? = null
    private var lastPlaying: Playing? = null
    private var capsChecked = false
    private val polling = java.util.concurrent.atomic.AtomicBoolean(false)

    // UPnP event subscription: the Beam tells us when something changes it, instead of us polling.
    private var events: SonosEvents? = null
    @Volatile private var eventsIp: String? = null
    private var eventsRetryAt = 0L
    @Volatile private var ignoreEventsUntil = 0L // our own changes echo back; don't treat them as outside edits
    @Volatile private var live: Map<String, String> = emptyMap()

    private val tick = object : Runnable {
        override fun run() {
            // Skip if the last poll is still running (e.g. Beam offline, 3 s timeouts) so work can't pile up.
            if (polling.compareAndSet(false, true)) worker.execute {
                try {
                    runCatching { poll() }.onFailure { status = status.copy(error = it.message) }
                } finally {
                    polling.set(false)
                }
            }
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
        events?.let { e -> events = null; Thread { e.unsubscribe() }.start() }
        if (instance === this) instance = null
    }

    // ---- Beam change events ------------------------------------------------------------------

    /** Keeps one live RenderingControl subscription for the saved Beam. Call on [worker]. */
    private fun ensureEvents(ip: String) {
        val now = System.currentTimeMillis()
        val current = events
        if (current != null && eventsIp == ip) {
            if (now >= current.renewAt && !current.renew()) { events = null; eventsRetryAt = 0L }
            return
        }
        current?.unsubscribe()
        events = null
        if (now < eventsRetryAt) return
        val local = SonosEvents.localIp(ip)
        val fresh = SonosEvents(ip)
        eventsIp = ip // set first: the Beam sends its initial state right after the SUBSCRIBE reply
        if (local != null && fresh.subscribe("http://$local:$PORT${SonosEvents.CALLBACK_PATH}")) {
            events = fresh
        } else {
            eventsRetryAt = now + 30_000
        }
    }

    /** A NOTIFY from the Beam. If it disagrees with the preset we applied, someone changed it by hand: hold off. */
    private fun onBeamEvent(body: String) {
        val change = SonosEvents.parse(body)
        if (change.isEmpty()) return
        live = live + change
        val applied = lastApplied?.let { store.preset(it) }?.sound ?: return
        if (System.currentTimeMillis() < ignoreEventsUntil) return
        fun on(k: String) = change[k]?.let { it == "1" }
        val outside = change["Bass"]?.toIntOrNull()?.let { it != applied.bass } == true ||
            change["Treble"]?.toIntOrNull()?.let { it != applied.treble } == true ||
            on("Loudness")?.let { it != applied.loudness } == true ||
            on("DialogLevel")?.let { it != applied.speech } == true ||
            on("NightMode")?.let { it != applied.night } == true
        if (outside) {
            manualOverride = true
            status = status.copy(manual = true, note = "Changed outside the app", updatedAt = System.currentTimeMillis())
        }
    }

    // ---- Working out what's playing -------------------------------------------------------

    private fun category(pkg: String): AppCategory = runCatching {
        val info = packageManager.getApplicationInfo(pkg, 0)
        @Suppress("DEPRECATION")
        val isGameFlag = info.flags and ApplicationInfo.FLAG_IS_GAME != 0
        when {
            isGameFlag || info.category == ApplicationInfo.CATEGORY_GAME -> AppCategory.GAME
            info.category == ApplicationInfo.CATEGORY_AUDIO -> AppCategory.AUDIO
            info.category == ApplicationInfo.CATEGORY_VIDEO -> AppCategory.VIDEO
            info.category == ApplicationInfo.CATEGORY_NEWS -> AppCategory.NEWS
            else -> AppCategory.OTHER
        }
    }.getOrDefault(AppCategory.OTHER)

    /** Returns what's playing, and whether a media session says it is actually playing. */
    private fun nowPlaying(format: String?): Pair<Playing, Boolean> {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val controllers = try {
            msm.getActiveSessions(ComponentName(this, AutoService::class.java))
        } catch (e: SecurityException) {
            emptyList()
        }
        val active = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (active != null) {
            val pkg = active.packageName
            if (pkg != packageName) recentApp = pkg
            val md = active.metadata
            fun text(key: String) = md?.getString(key)?.takeIf { it.isNotBlank() }
            return Playing(
                pkg = pkg,
                appCategory = category(pkg),
                title = text(MediaMetadata.METADATA_KEY_TITLE) ?: text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                artist = text(MediaMetadata.METADATA_KEY_ARTIST) ?: text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                album = text(MediaMetadata.METADATA_KEY_ALBUM),
                genre = text(MediaMetadata.METADATA_KEY_GENRE),
                durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 },
                format = format,
            ) to true
        }
        // Nothing reports playing (some apps don't). Fall back to the app on screen.
        val fg = foregroundApp()
        return Playing(pkg = fg, appCategory = fg?.let { category(it) } ?: AppCategory.OTHER, format = format) to false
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
        val ip = store.beamIp
        if (ip != null && !capsChecked) {
            runCatching { store.capabilities = SonosClient(ip).capabilities() }
            capsChecked = true
        }
        if (ip != null) ensureEvents(ip)
        val format = ip?.let { SonosClient(it).inputFormat() }
        val (now, isPlaying) = nowPlaying(format)
        lastPlaying = now.takeIf { isPlaying }
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val decision = Classifier.decide(store.autoSettings(), now, hour)

        val key = "${now.pkg}|${now.title}|${decision.presetId}"
        if (key != lastContentKey) {
            lastContentKey = key
            manualOverride = false // new content: automation takes over again
        }
        status = status.copy(
            app = now.pkg, title = now.title, artist = now.artist, format = format, playing = isPlaying,
            recentApp = recentApp, wanted = decision.presetId, reason = decision.reason,
            confidence = decision.confidence, manual = manualOverride, updatedAt = System.currentTimeMillis(),
        )

        // Keep the volume under the active preset's cap (e.g. Late night).
        val cap = lastApplied?.let { store.preset(it) }?.sound?.maxVolume
        if (ip != null && cap != null) runCatching { SonosClient(ip).capVolume(cap) }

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
        if (stableTicks >= 2 && wanted != lastApplied) {
            if (applyNow(wanted, manual = false) == null) showOnScreen(wanted, decision.reason)
        }
    }

    private fun showOnScreen(id: String, reason: String) {
        if (!store.showOnScreen) return
        val name = store.preset(id)?.name ?: id
        main.post { Toast.makeText(this, "Beam: $name\n$reason", Toast.LENGTH_LONG).show() }
    }

    /** Sends a preset to the Beam. Call on [worker]. */
    private fun applyNow(id: String, manual: Boolean): String? {
        val preset = store.preset(id) ?: return "Unknown preset $id"
        val ip = store.beamIp ?: return "Pick your Beam in the app first".also {
            status = status.copy(error = it)
        }
        return try {
            ignoreEventsUntil = System.currentTimeMillis() + 15_000
            val note = SonosClient(ip).apply(preset.sound, store.capabilities)
            ignoreEventsUntil = System.currentTimeMillis() + 4_000
            lastApplied = id
            if (manual) manualOverride = true
            status = status.copy(applied = id, manual = manualOverride, note = note, error = null,
                updatedAt = System.currentTimeMillis())
            null
        } catch (e: Exception) {
            if (SonosClient.relocate(this, store) != null) return applyNow(id, manual)
            val msg = "Couldn't reach the Beam at $ip: ${e.message}"
            status = status.copy(error = msg)
            msg
        }
    }

    /**
     * From the Shield's own screen or the phone: apply now and hold it until the
     * content changes. With learning on, remembers the choice for this channel.
     */
    fun applyManual(id: String, done: (String?) -> Unit = {}) {
        worker.execute {
            val err = applyNow(id, manual = true)
            if (err == null && store.learnFromChoices) {
                lastPlaying?.let { p -> Classifier.learnKey(p)?.let { store.learn(it, id) } }
            }
            done(err)
        }
    }

    /** Re-run the rules straight away, e.g. after a setting changes. */
    fun reevaluate() {
        worker.execute {
            lastApplied = null
            manualOverride = false
            pending = null
            capsChecked = false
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
                try {
                    clients.execute { handle(client) }
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    runCatching { client.close() } // busy: drop extra connections instead of piling up threads
                }
            }
        }, "beam-http").start()
    }

    fun statusJson(): JSONObject {
        val s = status
        return JSONObject()
            .put("app", s.app ?: JSONObject.NULL)
            .put("title", s.title ?: JSONObject.NULL)
            .put("artist", s.artist ?: JSONObject.NULL)
            .put("format", s.format ?: JSONObject.NULL)
            .put("confidence", s.confidence)
            .put("note", s.note ?: JSONObject.NULL)
            .put("learned", store.learned.size)
            .put("caps", store.capabilities.toJson())
            .put("playing", s.playing)
            .put("wanted", s.wanted ?: JSONObject.NULL)
            .put("reason", s.reason)
            .put("applied", s.applied ?: JSONObject.NULL)
            .put("manual", s.manual)
            .put("error", s.error ?: JSONObject.NULL)
            .put("auto", store.autoEnabled)
            .put("beamIp", store.beamIp ?: JSONObject.NULL)
            .put("beamName", store.beamName ?: JSONObject.NULL)
            .put("live", JSONObject(live))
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
                    length = line.substringAfter(":").trim().toIntOrNull()?.coerceIn(0, 262_144) ?: 0 // cap body size: server is unauthenticated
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
                route(method, path, query, body, sock.inetAddress?.hostAddress)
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

    private fun route(method: String, path: String, q: Map<String, String>, body: String, remote: String?): Pair<Int, String> {
        return when {
            // Only the saved Beam may send events; anyone else on the LAN is ignored.
            method == "NOTIFY" && path == SonosEvents.CALLBACK_PATH -> {
                if (remote != null && remote == eventsIp) worker.execute { runCatching { onBeamEvent(body) } }
                200 to ""
            }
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
            path == "/learned" && method == "DELETE" -> {
                store.learned = emptyMap()
                200 to statusJson().toString()
            }
            path == "/rules" && method == "GET" -> 200 to JSONObject(store.rules as Map<*, *>).toString()
            else -> 404 to JSONObject().put("error", "Not found").toString()
        }
    }
}
