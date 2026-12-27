package com.fitzy.beampresets

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: each tap applies the next preset to the Beam. One short call, no wake lock. */
class BeamTileService : TileService() {

    private val prefs get() = getSharedPreferences("beam_tile", MODE_PRIVATE)

    override fun onStartListening() = render(prefs.getString("last", null)?.let { Store(this).preset(it)?.name })

    override fun onClick() {
        val store = Store(this)
        val list = store.presets
        val ip = store.beamIp
        if (list.isEmpty() || ip == null) return render("Open app to pick a Beam")
        val next = list[(list.indexOfFirst { it.id == prefs.getString("last", null) } + 1) % list.size]
        render(next.name + "…")
        Thread {
            val ok = try {
                SonosClient(ip).apply(next.sound, store.capabilities)
                true
            } catch (e: Exception) {
                val moved = SonosClient.relocate(applicationContext, store)
                moved != null && runCatching { SonosClient(moved).apply(next.sound, store.capabilities) }.isSuccess
            }
            if (ok) prefs.edit().putString("last", next.id).apply()
            qsTile?.let { render(if (ok) next.name else "Beam not reachable") }
        }.start()
    }

    private fun render(label: String?) {
        val tile = qsTile ?: return
        tile.label = "Beam sound"
        if (android.os.Build.VERSION.SDK_INT >= 29) tile.subtitle = label ?: "Tap to switch preset"
        tile.state = Tile.STATE_ACTIVE
        tile.updateTile()
    }
}
