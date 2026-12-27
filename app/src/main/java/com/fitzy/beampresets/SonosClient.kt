package com.fitzy.beampresets

import android.content.Context
import android.net.Network
import android.net.wifi.WifiManager
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Talks to a Sonos speaker over the home network using the local UPnP commands
 * documented by the SoCo project. No Sonos account or cloud needed.
 */
class SonosClient(private val ip: String) {

    private val rendering = "RenderingControl" to "/MediaRenderer/RenderingControl/Control"
    private val device = "DeviceProperties" to "/DeviceProperties/Control"

    private fun soap(service: Pair<String, String>, action: String, vararg args: Pair<String, Any>): String {
        val urn = "urn:schemas-upnp-org:service:${service.first}:1"
        val body = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" ")
            append("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>")
            append("<u:$action xmlns:u=\"$urn\">")
            args.forEach { (k, v) -> append("<$k>$v</$k>") }
            append("</u:$action></s:Body></s:Envelope>")
        }
        val conn = URL("http://$ip:1400${service.second}").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 3000
            conn.readTimeout = 4000
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPACTION", "\"$urn#$action\"")
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("The Beam refused $action (HTTP $code)")
            return text
        } finally {
            // No disconnect(): fully read responses let the JVM keep the socket alive for the next SOAP call.
            if (conn.responseCode !in 200..299) conn.errorStream?.close()
        }
    }

    private fun rc(action: String, vararg args: Pair<String, Any>) =
        soap(rendering, action, "InstanceID" to 0, *args)

    private fun tag(xml: String, name: String): String? =
        Regex("<$name>([^<]*)</$name>").find(xml)?.groupValues?.get(1)

    private fun getEq(type: String): Int? =
        runCatching { tag(rc("GetEQ", "EQType" to type), "CurrentValue")?.toIntOrNull() }.getOrNull()

    private fun setEq(type: String, value: Int) = rc("SetEQ", "EQType" to type, "DesiredValue" to value)

    /** Works out which optional settings this Beam supports. */
    fun capabilities(): Capabilities {
        val sub = getEq("SubEnable") != null && getEq("SubGain") != null
        val rears = getEq("SurroundEnable") != null && getEq("SurroundLevel") != null
        val tp = runCatching {
            tag(rc("GetRoomCalibrationStatus"), "RoomCalibrationAvailable") == "1"
        }.getOrDefault(false)
        return Capabilities(sub = sub, surrounds = rears, trueplay = tp)
    }

    fun read(caps: Capabilities): Sound {
        val bass = tag(rc("GetBass"), "CurrentBass")?.toIntOrNull() ?: 0
        val treble = tag(rc("GetTreble"), "CurrentTreble")?.toIntOrNull() ?: 0
        val loud = tag(rc("GetLoudness", "Channel" to "Master"), "CurrentLoudness") == "1"
        return Sound(
            bass = bass,
            treble = treble,
            loudness = loud,
            speech = getEq("DialogLevel") == 1,
            night = getEq("NightMode") == 1,
            sub = if (caps.sub) getEq("SubGain") else null,
            surroundTv = if (caps.surrounds) getEq("SurroundLevel") else null,
            surroundMusic = if (caps.surrounds) getEq("MusicSurroundLevel") else null,
            musicFull = if (caps.surrounds) getEq("SurroundMode")?.let { it == 1 } else null,
            lipSync = getEq("AudioDelay"),
            trueplay = if (caps.trueplay) runCatching {
                tag(rc("GetRoomCalibrationStatus"), "RoomCalibrationEnabled") == "1"
            }.getOrNull() else null,
            maxVolume = null,
        )
    }

    /**
     * Applies a sound. The five core settings must succeed; optional ones are
     * skipped if unsupported. Returns a note about anything that was skipped.
     */
    fun apply(s: Sound, caps: Capabilities): String? {
        rc("SetBass", "DesiredBass" to s.bass.coerceIn(-10, 10))
        rc("SetTreble", "DesiredTreble" to s.treble.coerceIn(-10, 10))
        rc("SetLoudness", "Channel" to "Master", "DesiredLoudness" to if (s.loudness) 1 else 0)
        setEq("DialogLevel", if (s.speech) 1 else 0)
        setEq("NightMode", if (s.night) 1 else 0)

        val skipped = mutableListOf<String>()
        fun optional(name: String, block: () -> Unit) {
            try { block() } catch (e: Exception) { skipped += name }
        }
        if (caps.sub) s.sub?.let { v -> optional("sub level") { setEq("SubGain", v.coerceIn(-15, 15)) } }
        if (caps.surrounds) {
            s.surroundTv?.let { v -> optional("rear level") { setEq("SurroundLevel", v.coerceIn(-15, 15)) } }
            s.surroundMusic?.let { v -> optional("music rear level") { setEq("MusicSurroundLevel", v.coerceIn(-15, 15)) } }
            s.musicFull?.let { v -> optional("music rear mode") { setEq("SurroundMode", if (v) 1 else 0) } }
        }
        s.lipSync?.let { v -> optional("lip sync") { setEq("AudioDelay", v.coerceIn(0, 5)) } }
        if (caps.trueplay) s.trueplay?.let { v ->
            optional("Trueplay") { rc("SetRoomCalibrationStatus", "RoomCalibrationEnabled" to if (v) 1 else 0) }
        }
        s.maxVolume?.let { cap -> optional("volume cap") { capVolume(cap) } }
        return if (skipped.isEmpty()) null else "Skipped: " + skipped.joinToString(", ")
    }

    fun volume(): Int? =
        runCatching { tag(rc("GetVolume", "Channel" to "Master"), "CurrentVolume")?.toIntOrNull() }.getOrNull()

    /** Turns the volume down to [cap] if it's above it. Returns true if it changed. */
    fun capVolume(cap: Int): Boolean {
        val now = volume() ?: return false
        if (now <= cap) return false
        rc("SetVolume", "Channel" to "Master", "DesiredVolume" to cap.coerceIn(0, 100))
        return true
    }

    /** The format arriving over HDMI ARC, e.g. "Dolby Atmos (DD+)" or "PCM 2.0", or null. */
    fun inputFormat(): String? = runCatching {
        tag(soap(device, "GetZoneInfo"), "HTAudioIn")?.toLongOrNull()?.let { describeFormat(it) }
    }.getOrNull()

    /** "Living Room (Sonos Beam)" or null if this isn't a Sonos speaker. */
    fun describe(network: Network? = null, connectMs: Int = 2000, readMs: Int = 3000): String? {
        val url = URL("http://$ip:1400/xml/device_description.xml")
        val conn = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        return try {
            conn.connectTimeout = connectMs
            conn.readTimeout = readMs
            val xml = conn.inputStream.bufferedReader().use { it.readText() }
            val room = tag(xml, "roomName") ?: return null
            val model = tag(xml, "modelName")
            if (model.isNullOrBlank()) room else "$room ($model)"
        } catch (e: IOException) {
            null
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /** HTAudioIn codes, from SoCo's AUDIO_INPUT_FORMATS table. */
        private val FORMATS = mapOf(
            0L to "No input connected", 2L to "Stereo", 7L to "Dolby 2.0", 18L to "Dolby 5.1",
            21L to "No input", 22L to "No audio",
            59L to "Dolby Atmos (DD+)", 61L to "Dolby Atmos (TrueHD)", 63L to "Dolby Atmos (MAT 2.0)",
            33554434L to "PCM 2.0", 33554454L to "PCM 2.0 no audio", 33554488L to "Dolby 2.0",
            33554490L to "Dolby Digital Plus 2.0", 33554492L to "Dolby TrueHD 2.0",
            33554494L to "Dolby Multichannel PCM 2.0", 84934658L to "Multichannel PCM 5.1",
            84934713L to "Dolby 5.1", 84934714L to "Dolby Digital Plus 5.1",
            84934716L to "Dolby TrueHD 5.1", 84934718L to "Dolby Multichannel PCM 5.1",
        )

        fun describeFormat(code: Long): String = FORMATS[code] ?: "Unknown format ($code)"

        /** Finds Sonos speakers on the local network. Blocks for about 2 seconds. */
        fun discover(context: Context): List<Pair<String, String>> {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifi?.createMulticastLock("beam-presets")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            val ips = LinkedHashSet<String>()
            try {
                DatagramSocket().use { socket ->
                    LanScan.wifiNetwork(context)?.let { runCatching { it.bindSocket(socket) } }
                    socket.soTimeout = 700
                    val msg = ("M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 1\r\n" +
                        "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n").toByteArray()
                    val group = InetAddress.getByName("239.255.255.250")
                    repeat(2) { socket.send(DatagramPacket(msg, msg.size, group, 1900)) }
                    val buf = ByteArray(2048)
                    val end = System.currentTimeMillis() + 2000
                    while (System.currentTimeMillis() < end) {
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(packet)
                        } catch (e: SocketTimeoutException) {
                            continue
                        }
                        packet.address?.hostAddress?.let { ips.add(it) }
                    }
                }
            } finally {
                lock?.release()
            }
            val pool = java.util.concurrent.Executors.newFixedThreadPool(ips.size.coerceIn(1, 8))
            val found = try {
                ips.map { ip -> pool.submit<Pair<String, String>?> { SonosClient(ip).describe()?.let { ip to it } } }
                    .mapNotNull { runCatching { it.get() }.getOrNull() }
            } finally {
                pool.shutdown()
            }
            if (found.isNotEmpty()) return found.sortedByDescending { (_, name) -> isSoundbar(name) }
            // Multicast got nothing (router filtering, AP isolation, wrong interface): ask every address directly.
            return LanScan.scan(context) { host, net -> SonosClient(host).describe(net, 400, 1500)?.let { host to it } }
                .sortedByDescending { (_, name) -> isSoundbar(name) }
        }

        @Volatile private var lastRelocate = 0L

        /**
         * After a failed call: looks for the saved Beam by name and saves its new IP (DHCP change).
         * Returns the new IP, or null if nothing changed, not found, or tried in the last 30 s.
         * Blocks about 2 seconds, so call off the main thread.
         */
        fun relocate(context: Context, store: Store): String? {
            val now = System.currentTimeMillis()
            if (now - lastRelocate < 30_000) return null
            lastRelocate = now
            val name = store.beamName ?: return null
            val ip = runCatching { discover(context) }.getOrDefault(emptyList())
                .firstOrNull { it.second == name }?.first ?: return null
            if (ip == store.beamIp) return null
            store.beamIp = ip
            return ip
        }

        fun isSoundbar(name: String): Boolean =
            listOf("Beam", "Arc", "Ray", "Playbar", "Playbase").any { name.contains(it, ignoreCase = true) }
    }
}
