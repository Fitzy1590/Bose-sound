package com.fitzy.beampresets

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Fallback for networks that drop multicast (SSDP/mDNS): probe every address in the phone's
 * Wi-Fi /24 directly. Also finds the Wi-Fi [Network] so sockets avoid mobile data or a VPN.
 */
object LanScan {

    @Suppress("DEPRECATION")
    fun wifiNetwork(context: Context): Network? {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        return cm.allNetworks.firstOrNull {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    private fun hosts(context: Context, net: Network): List<String> {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val mine = cm.getLinkProperties(net)?.linkAddresses?.map { it.address }
            ?.filterIsInstance<Inet4Address>()?.firstOrNull()?.hostAddress ?: return emptyList()
        val prefix = mine.substringBeforeLast('.')
        val self = mine.substringAfterLast('.')
        return (1..254).map(Int::toString).filter { it != self }.map { "$prefix.$it" }
    }

    /** Runs [probe] on every address in the Wi-Fi /24 and returns the non-null results. Blocks up to about 6 seconds. */
    fun <T : Any> scan(context: Context, probe: (host: String, net: Network) -> T?): List<T> {
        val net = wifiNetwork(context) ?: return emptyList()
        val pool = Executors.newFixedThreadPool(48)
        return try {
            val jobs = hosts(context, net).map { h -> pool.submit(Callable { runCatching { probe(h, net) }.getOrNull() }) }
            val end = System.currentTimeMillis() + 6000
            jobs.mapNotNull { runCatching { it.get((end - System.currentTimeMillis()).coerceAtLeast(1), TimeUnit.MILLISECONDS) }.getOrNull() }
        } finally {
            pool.shutdownNow()
        }
    }
}
