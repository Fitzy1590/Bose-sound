package com.fitzy.beampresets

import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * UPnP event subscription to a Sonos RenderingControl service, so changes made in the
 * Sonos app or with the speaker's buttons arrive as NOTIFY requests instead of being polled.
 * HttpURLConnection can't send SUBSCRIBE, so this speaks raw HTTP. Call off the main thread.
 */
class SonosEvents(private val ip: String) {

    @Volatile private var sid: String? = null
    @Volatile var renewAt = 0L
        private set

    /** Sends one request and returns the status code and lower-cased response headers. */
    private fun send(method: String, headers: List<String>): Pair<Int, Map<String, String>> =
        Socket().use { s ->
            s.connect(InetSocketAddress(ip, 1400), 3000)
            s.soTimeout = 4000
            val req = "$method $PATH HTTP/1.1\r\nHOST: $ip:1400\r\n" +
                headers.joinToString("") { "$it\r\n" } + "Connection: close\r\n\r\n"
            s.getOutputStream().apply { write(req.toByteArray()); flush() }
            val lines = s.getInputStream().bufferedReader().readText().split("\r\n")
            val code = lines.firstOrNull()?.split(" ")?.getOrNull(1)?.toIntOrNull() ?: 0
            code to lines.drop(1).takeWhile { it.isNotEmpty() }.filter { it.contains(":") }
                .associate { it.substringBefore(":").trim().lowercase() to it.substringAfter(":").trim() }
        }

    private fun remember(h: Map<String, String>): Boolean {
        val id = h["sid"] ?: return false
        sid = id
        val secs = h["timeout"]?.substringAfter("Second-")?.toLongOrNull() ?: 300L
        renewAt = System.currentTimeMillis() + secs * 800 // renew at 80% of the lease
        return true
    }

    fun subscribe(callbackUrl: String): Boolean = runCatching {
        val (code, h) = send("SUBSCRIBE", listOf("CALLBACK: <$callbackUrl>", "NT: upnp:event", "TIMEOUT: Second-600"))
        code == 200 && remember(h)
    }.getOrDefault(false)

    fun renew(): Boolean = runCatching {
        val id = sid ?: return false
        val (code, h) = send("SUBSCRIBE", listOf("SID: $id", "TIMEOUT: Second-600"))
        code == 200 && remember(h)
    }.getOrDefault(false)

    fun unsubscribe() {
        val id = sid ?: return
        sid = null
        runCatching { send("UNSUBSCRIBE", listOf("SID: $id")) }
    }

    companion object {
        private const val PATH = "/MediaRenderer/RenderingControl/Event"
        const val CALLBACK_PATH = "/upnp/rc"

        /** The address of this device on the network that reaches [ip]. Sends no traffic. */
        fun localIp(ip: String): String? = runCatching {
            DatagramSocket().use { it.connect(InetAddress.getByName(ip), 1400); it.localAddress.hostAddress }
        }.getOrNull()?.takeIf { it != "0.0.0.0" }

        /**
         * Pulls the Master/unchannelled values out of a NOTIFY body. The LastChange property
         * holds XML-escaped XML like `<Bass val="2"/><Volume channel="Master" val="20"/>`.
         */
        fun parse(body: String): Map<String, String> {
            val last = Regex("<LastChange>(.*?)</LastChange>", RegexOption.DOT_MATCHES_ALL)
                .find(body)?.groupValues?.get(1) ?: return emptyMap()
            val xml = last.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
            return Regex("<(\\w+)\\s+(?:channel=\"(\\w+)\"\\s+)?val=\"([^\"]*)\"").findAll(xml)
                .filter { it.groupValues[1] != "InstanceID" && it.groupValues[2].let { c -> c.isEmpty() || c == "Master" } }
                .associate { it.groupValues[1] to it.groupValues[3] }
        }
    }
}
