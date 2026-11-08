package com.fitzy.beampresets

import android.content.Context
import android.net.wifi.WifiManager
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Talks to a Sonos speaker over the home network using the same local UPnP
 * commands the open-source SoCo project uses. No Sonos account or cloud needed.
 */
class SonosClient(private val ip: String) {

    private fun soap(action: String, vararg args: Pair<String, Any>): String {
        val service = "urn:schemas-upnp-org:service:RenderingControl:1"
        val body = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" ")
            append("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>")
            append("<u:$action xmlns:u=\"$service\">")
            append("<InstanceID>0</InstanceID>")
            args.forEach { (k, v) -> append("<$k>$v</$k>") }
            append("</u:$action></s:Body></s:Envelope>")
        }
        val conn = URL("http://$ip:1400/MediaRenderer/RenderingControl/Control").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 3000
            conn.readTimeout = 4000
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPACTION", "\"$service#$action\"")
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("The Beam refused $action (HTTP $code)")
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun tag(xml: String, name: String): String? =
        Regex("<$name>([^<]*)</$name>").find(xml)?.groupValues?.get(1)

    fun read(): Sound {
        val bass = tag(soap("GetBass"), "CurrentBass")?.toIntOrNull() ?: 0
        val treble = tag(soap("GetTreble"), "CurrentTreble")?.toIntOrNull() ?: 0
        val loud = tag(soap("GetLoudness", "Channel" to "Master"), "CurrentLoudness") == "1"
        val speech = tag(soap("GetEQ", "EQType" to "DialogLevel"), "CurrentValue") == "1"
        val night = tag(soap("GetEQ", "EQType" to "NightMode"), "CurrentValue") == "1"
        return Sound(bass, treble, loud, speech, night)
    }

    fun apply(s: Sound) {
        soap("SetBass", "DesiredBass" to s.bass.coerceIn(-10, 10))
        soap("SetTreble", "DesiredTreble" to s.treble.coerceIn(-10, 10))
        soap("SetLoudness", "Channel" to "Master", "DesiredLoudness" to if (s.loudness) 1 else 0)
        soap("SetEQ", "EQType" to "DialogLevel", "DesiredValue" to if (s.speech) 1 else 0)
        soap("SetEQ", "EQType" to "NightMode", "DesiredValue" to if (s.night) 1 else 0)
    }

    /** "Living Room (Sonos Beam)" or null if this isn't a Sonos speaker. */
    fun describe(): String? {
        val conn = URL("http://$ip:1400/xml/device_description.xml").openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 2000
            conn.readTimeout = 3000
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
        /** Finds Sonos speakers on the local network. Blocks for about 3 seconds. */
        fun discover(context: Context): List<Pair<String, String>> {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifi?.createMulticastLock("beam-presets")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            val ips = LinkedHashSet<String>()
            try {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 700
                    val msg = ("M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 1\r\n" +
                        "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n").toByteArray()
                    val group = InetAddress.getByName("239.255.255.250")
                    repeat(2) { socket.send(DatagramPacket(msg, msg.size, group, 1900)) }
                    val buf = ByteArray(2048)
                    val end = System.currentTimeMillis() + 3000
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
            return ips.mapNotNull { ip -> SonosClient(ip).describe()?.let { ip to it } }
                .sortedByDescending { (_, name) -> isSoundbar(name) }
        }

        fun isSoundbar(name: String): Boolean =
            listOf("Beam", "Arc", "Ray", "Playbar", "Playbase").any { name.contains(it, ignoreCase = true) }
    }
}
