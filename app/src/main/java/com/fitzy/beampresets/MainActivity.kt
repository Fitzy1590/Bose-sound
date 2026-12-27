package com.fitzy.beampresets

import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * One app for both devices. On the Shield it sets up and shows the automation.
 * On a phone it is a remote: preset buttons, sound controls and the Auto switch.
 */
class MainActivity : Activity() {

    private val bg = 0xFF0B0E14.toInt()
    private val ink = 0xFFE7EAF1.toInt()
    private val muted = 0xFF98A1B3.toInt()
    private val accent = 0xFF00F2FE.toInt()

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newCachedThreadPool()
    private lateinit var store: Store
    private val isTv by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }

    private lateinit var content: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var beamView: TextView
    private lateinit var beamList: LinearLayout
    private lateinit var autoSwitch: Switch
    private lateinit var presetGrid: LinearLayout
    private lateinit var saveGrid: LinearLayout
    private lateinit var bass: Knob
    private lateinit var treble: Knob
    private lateinit var sub: Knob
    private lateinit var rearsTv: Knob
    private lateinit var rearsMusic: Knob
    private lateinit var lipSync: Knob
    private lateinit var maxVol: Knob
    private lateinit var loudSwitch: Switch
    private lateinit var speechSwitch: Switch
    private lateinit var nightSwitch: Switch
    private lateinit var musicFullSwitch: Switch
    private lateinit var trueplaySwitch: Switch
    private lateinit var learnedView: TextView

    // Shield only
    private var permsView: TextView? = null
    private var assignBox: LinearLayout? = null
    private var rulesView: TextView? = null
    private var assignedFor: String? = null

    // Phone only
    private var shieldView: TextView? = null

    private lateinit var updateView: TextView
    private var updateBusy = false
    private var resumedBefore = false

    private var presets: List<Preset> = emptyList()
    private var suppressEvents = false
    private val sendSound = Runnable { sendCurrentSound() }

    private val refresher = object : Runnable {
        override fun run() {
            refreshStatus()
            ui.postDelayed(this, 3000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        presets = store.presets

        val scroll = ScrollView(this).apply { setBackgroundColor(bg) }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(if (isTv) 40 else 18)
            setPadding(pad, dp(20), pad, dp(40))
        }
        scroll.addView(content)
        setContentView(scroll)

        heading("Beam Presets", 26f)
        note(
            if (isTv) "Switches your Sonos Beam's sound to fit what's playing on this Shield."
            else "Remote for your Sonos Beam and the Beam Presets helper on your Shield."
        )
        statusView = note("…").apply { setTextColor(ink); textSize = 16f }

        if (isTv) buildShieldSetup() else buildPhoneConnection()
        buildBeamSection()
        buildAutoSection()
        buildPresetSection()
        buildSoundSection()
        buildSaveSection()
        if (isTv) buildAssignSection()
        buildSettings()
        buildHelp()

        rebuildPresetGrids()
        if (store.beamIp != null) readFromBeam(quiet = true)
        if (!isTv && store.shieldHost != null) loadPresetsFromShield()
        if (savedInstanceState == null && store.checkUpdatesOnLaunch) checkForUpdates(silent = true)
    }

    override fun onResume() {
        super.onResume()
        updatePermissions()
        ui.post(refresher)
        // Pick up changes made in the Sonos app or on the speaker while this screen was away.
        if (resumedBefore && store.beamIp != null) readFromBeam(quiet = true)
        resumedBefore = true
    }

    override fun onPause() {
        ui.removeCallbacks(refresher)
        super.onPause()
    }

    // ---- Building the screen --------------------------------------------------------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun heading(text: String, size: Float = 19f): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (size > 20f) accent else ink)
        setPadding(0, dp(if (size > 20f) 0 else 22), 0, dp(6))
        content.addView(this)
    }

    private fun note(text: String, parent: LinearLayout = content): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(muted)
        setPadding(0, dp(2), 0, dp(6))
        parent.addView(this)
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        minHeight = dp(48) // 44dp+ touch target on the 8dp grid
        setOnClickListener { onClick() }
        // Remote focus: scale only (hardware-accelerated, no relayout).
        setOnFocusChangeListener { v, focused -> v.animate().scaleX(if (focused) 1.05f else 1f).scaleY(if (focused) 1.05f else 1f).setDuration(120).start() }
    }

    private fun grid(items: List<Pair<String, () -> Unit>>, columns: Int): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.chunked(columns).forEach { rowItems ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowItems.forEach { (label, action) ->
                row.addView(button(label, action), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            repeat(columns - rowItems.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            box.addView(row)
        }
        return box
    }

    private fun switch(label: String, checked: Boolean, onChange: (Boolean) -> Unit): Switch = Switch(this).apply {
        text = label
        textSize = 16f
        setTextColor(ink)
        isChecked = checked
        setPadding(0, dp(8), 0, dp(8))
        setOnCheckedChangeListener { _, on -> if (!suppressEvents) onChange(on) }
        content.addView(this)
    }

    private fun toast(msg: String) = ui.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }

    private fun buildShieldSetup() {
        heading("Set up this Shield")
        permsView = note("")
        content.addView(grid(listOf(
            "Notification access" to {
                openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                    "adb shell cmd notification allow_listener $packageName/$packageName.AutoService")
            },
            "Usage access" to {
                openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS,
                    "adb shell appops set $packageName GET_USAGE_STATS allow")
            },
        ), 2))
    }

    private fun buildPhoneConnection() {
        heading("Your Shield")
        shieldView = note(store.shieldHost?.let { "Connecting to $it…" } ?: "Not connected yet.")
        val address = EditText(this).apply {
            hint = "Shield address, e.g. 192.168.1.20"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(store.shieldHost ?: "")
            setTextColor(ink)
            setHintTextColor(muted)
        }
        content.addView(address)
        content.addView(grid(listOf(
            "Find my Shield" to {
                shieldView?.text = "Looking for the Shield on your Wi-Fi…"
                io.execute {
                    val host = ShieldApi.discover(this)
                    ui.post {
                        if (host == null) {
                            shieldView?.text = "Couldn't find it. Open Beam Presets on the Shield once, " +
                                "check both are on the same Wi-Fi, or type its address above."
                        } else {
                            address.setText(host)
                            connectShield(host)
                        }
                    }
                }
            },
            "Connect" to {
                val host = address.text.toString().trim()
                if (host.isNotEmpty()) connectShield(host)
            },
        ), 2))
    }

    private fun buildBeamSection() {
        heading("Your Beam")
        beamView = note(store.beamName?.let { "$it at ${store.beamIp}" } ?: "Not picked yet.")
        content.addView(button("Find my Beam") { findBeam() })
        beamList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(beamList)
    }

    private fun buildAutoSection() {
        heading("Automatic switching")
        autoSwitch = switch("Change presets to fit what's playing", store.autoEnabled) { on ->
            if (isTv) {
                store.autoEnabled = on
                AutoService.instance?.reevaluate()
            } else {
                val host = store.shieldHost
                if (host == null) {
                    toast("Connect to your Shield first")
                } else io.execute {
                    try {
                        ShieldApi(host).setAuto(on)
                        toast(if (on) "Auto switching on" else "Auto switching off")
                    } catch (e: Exception) {
                        toast("Couldn't reach the Shield: ${e.message}")
                    }
                }
            }
        }
        if (isTv) {
            switch("Late-night preset on a schedule", store.nightEnabled) { on ->
                store.nightEnabled = on
                AutoService.instance?.reevaluate()
            }
            val hours = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            content.addView(hours)
            fun drawHours() {
                hours.removeAllViews()
                hours.addView(grid(listOf(
                    "Starts %02d:00".format(store.nightStart) to {
                        store.nightStart = store.nightStart + 1
                        AutoService.instance?.reevaluate()
                        drawHours()
                    },
                    "Ends %02d:00".format(store.nightEnd) to {
                        store.nightEnd = store.nightEnd + 1
                        AutoService.instance?.reevaluate()
                        drawHours()
                    },
                ), 2))
            }
            drawHours()
            note("Press a time to move it forward an hour.")
        }
    }

    private fun buildPresetSection() {
        heading("Presets")
        note("Applying one by hand holds it until something different starts playing.")
        presetGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(presetGrid)
    }

    private fun signed(v: Int) = if (v > 0) "+$v" else "$v"

    /** A labelled slider from [min] to [max] that sends the sound when moved. */
    private inner class Knob(
        private val name: String,
        private val min: Int,
        max: Int,
        start: Int,
        private val fmt: (Int) -> String = { signed(it) },
    ) {
        private val box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        private val label = TextView(this@MainActivity).apply {
            textSize = 14f
            setTextColor(ink)
            setPadding(0, dp(6), 0, 0)
        }
        private val bar = SeekBar(this@MainActivity).apply {
            this.max = max - min
            progress = start - min
            setPadding(dp(8), dp(10), dp(8), dp(10))
        }

        init {
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) {
                    refresh()
                    if (fromUser && !suppressEvents) scheduleSend()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
            box.addView(label)
            box.addView(bar)
            content.addView(box)
            refresh()
        }

        var value: Int
            get() = bar.progress + min
            set(v) {
                bar.progress = v.coerceIn(min, min + bar.max) - min
                refresh()
            }

        var visible: Boolean
            get() = box.visibility == View.VISIBLE
            set(v) { box.visibility = if (v) View.VISIBLE else View.GONE }

        private fun refresh() { label.text = "$name   ${fmt(value)}" }
    }

    private fun buildSoundSection() {
        heading("Sound right now")
        note("Every setting the Beam accepts. Sub and rear settings appear when those speakers are paired.")
        bass = Knob("Bass", -10, 10, 0)
        treble = Knob("Treble", -10, 10, 0)
        loudSwitch = switch("Loudness (fuller sound at low volume)", true) { scheduleSend() }
        speechSwitch = switch("Speech Enhancement (clearer voices)", false) { scheduleSend() }
        nightSwitch = switch("Night Sound (quieter loud bits)", false) { scheduleSend() }
        sub = Knob("Sub level", -15, 15, 0)
        rearsTv = Knob("Rear speakers, TV", -15, 15, 0)
        rearsMusic = Knob("Rear speakers, music", -15, 15, 0)
        musicFullSwitch = switch("Rears play music at full volume (off = ambient)", false) { scheduleSend() }
        lipSync = Knob("Lip sync delay", 0, 5, 0, fmt = { "$it" })
        maxVol = Knob("Volume cap", 0, 100, 0, fmt = { if (it == 0) "off" else "$it" })
        trueplaySwitch = switch("Trueplay room tuning", true) { scheduleSend() }
        content.addView(button("Read from the Beam") { readFromBeam(quiet = false) })
        applyCaps()
    }

    /** Shows only the settings this Beam's setup supports. */
    private fun applyCaps() {
        val caps = store.capabilities
        sub.visible = caps.sub
        rearsTv.visible = caps.surrounds
        rearsMusic.visible = caps.surrounds
        musicFullSwitch.visibility = if (caps.surrounds) View.VISIBLE else View.GONE
        trueplaySwitch.visibility = if (caps.trueplay) View.VISIBLE else View.GONE
    }

    private fun buildSaveSection() {
        heading("Save the sound above as…")
        note("Pick a preset to overwrite it with the settings above.")
        saveGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(saveGrid)
    }

    private fun buildAssignSection() {
        heading("Rules for apps")
        note("Apps without a rule use Smart Auto. To pin an app to one preset, play something in it, then come back here.")
        assignBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(assignBox)
        rulesView = note("")
        drawAssign(null)
    }

    private fun buildSettings() {
        heading("Settings")
        val (_, name) = Updater.installedVersion(this)
        note("Beam Presets version $name").setTextColor(ink)
        switch("Check for updates when the app opens", store.checkUpdatesOnLaunch) { on ->
            store.checkUpdatesOnLaunch = on
        }
        content.addView(button("Check for updates now") { checkForUpdates(silent = false) })
        updateView = note("")
        if (isTv) {
            switch("Show a note on screen when the preset changes", store.showOnScreen) { on ->
                store.showOnScreen = on
            }
            switch("Learn from presets I pick by hand", store.learnFromChoices) { on ->
                store.learnFromChoices = on
            }
        }
        learnedView = note("")
        content.addView(button("Forget learned choices") { forgetLearned() })
        updateLearned(if (isTv) store.learned.size else null)
    }

    private fun updateLearned(count: Int?) {
        learnedView.text = when (count) {
            null -> "Smart Auto learns on the Shield when you pick a preset by hand."
            0 -> "Smart Auto hasn't learned any channels yet. Pick a preset by hand while something plays to teach it."
            else -> "Smart Auto remembers your choice for $count channels or artists."
        }
    }

    private fun forgetLearned() {
        if (isTv) {
            store.learned = emptyMap()
            AutoService.instance?.reevaluate()
            updateLearned(0)
            toast("Forgot learned choices")
            return
        }
        val host = store.shieldHost ?: run { toast("Connect to your Shield first"); return }
        io.execute {
            try {
                ShieldApi(host).forgetLearned()
                ui.post { updateLearned(0) }
                toast("Forgot learned choices")
            } catch (e: Exception) {
                toast("Couldn't reach the Shield: ${e.message}")
            }
        }
    }

    // ---- Updates --------------------------------------------------------------------------

    private fun checkForUpdates(silent: Boolean) {
        if (updateBusy) return
        updateBusy = true
        if (!silent) updateView.text = "Checking for updates…"
        io.execute {
            try {
                val info = Updater.check(this)
                ui.post {
                    updateBusy = false
                    if (info != null) {
                        updateView.text = "Version ${info.versionName} is available."
                        showUpdateDialog(info)
                    } else if (!silent) {
                        updateView.text = "You're on the latest version."
                    }
                }
            } catch (e: Exception) {
                ui.post {
                    updateBusy = false
                    if (!silent) updateView.text = "Couldn't check for updates: ${e.message}"
                }
            }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        if (isFinishing || isDestroyed) return
        val (_, current) = Updater.installedVersion(this)
        val notes = if (info.notes.isBlank()) "" else "\n\nWhat's new: ${info.notes}"
        AlertDialog.Builder(this)
            .setTitle("Update available")
            .setMessage("Version ${info.versionName} is ready. You have $current.$notes")
            .setPositiveButton("Install") { _, _ -> installUpdate(info) }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun installUpdate(info: UpdateInfo) {
        if (!Updater.canInstall(this)) {
            updateView.text = "Allow Beam Presets to install apps, come back, then press Check for updates now."
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (e: ActivityNotFoundException) {
                updateView.text = "This device has no screen for that permission. From a computer run:\n" +
                    "adb shell appops set $packageName REQUEST_INSTALL_PACKAGES allow"
            }
            return
        }
        if (updateBusy) return
        updateBusy = true
        updateView.text = "Downloading version ${info.versionName}…"
        io.execute {
            try {
                Updater.downloadAndInstall(this, info) { pct ->
                    ui.post { updateView.text = "Downloading version ${info.versionName}: $pct%" }
                }
                ui.post { updateView.text = "Downloaded. Confirm the install on screen." }
            } catch (e: Exception) {
                ui.post { updateView.text = "Update failed: ${e.message}" }
            } finally {
                ui.post { updateBusy = false }
            }
        }
    }

    private fun buildHelp() {
        heading("Good to know")
        note(
            if (isTv) "Install the same app on your Android phone to use it as a remote. " +
                "Your phone finds this Shield on your Wi-Fi."
            else "Open Beam Presets on the Shield once and turn on its notification access " +
                "so it can run in the background."
        )
    }

    // ---- Presets and sound ----------------------------------------------------------------

    private fun rebuildPresetGrids() {
        val cols = if (isTv) 4 else 2
        presetGrid.removeAllViews()
        presetGrid.addView(grid(presets.map { p -> p.name to { applyPreset(p) } }, cols))
        presets.forEach { note(it.name + ": " + it.sound.describe(), presetGrid) }
        saveGrid.removeAllViews()
        saveGrid.addView(grid(presets.map { p -> p.name to { savePreset(p) } }, cols))
    }

    private fun currentSound(): Sound {
        val caps = store.capabilities
        return Sound(
            bass = bass.value,
            treble = treble.value,
            loudness = loudSwitch.isChecked,
            speech = speechSwitch.isChecked,
            night = nightSwitch.isChecked,
            sub = if (caps.sub) sub.value else null,
            surroundTv = if (caps.surrounds) rearsTv.value else null,
            surroundMusic = if (caps.surrounds) rearsMusic.value else null,
            musicFull = if (caps.surrounds) musicFullSwitch.isChecked else null,
            lipSync = lipSync.value,
            trueplay = if (caps.trueplay) trueplaySwitch.isChecked else null,
            maxVolume = maxVol.value.takeIf { it > 0 },
        )
    }

    private fun showSound(s: Sound) {
        suppressEvents = true
        bass.value = s.bass
        treble.value = s.treble
        loudSwitch.isChecked = s.loudness
        speechSwitch.isChecked = s.speech
        nightSwitch.isChecked = s.night
        s.sub?.let { sub.value = it }
        s.surroundTv?.let { rearsTv.value = it }
        s.surroundMusic?.let { rearsMusic.value = it }
        s.musicFull?.let { musicFullSwitch.isChecked = it }
        s.lipSync?.let { lipSync.value = it }
        s.trueplay?.let { trueplaySwitch.isChecked = it }
        maxVol.value = s.maxVolume ?: 0
        suppressEvents = false
    }

    private fun scheduleSend() {
        ui.removeCallbacks(sendSound)
        ui.postDelayed(sendSound, 450)
    }

    private fun sendCurrentSound() {
        val ip = store.beamIp ?: run { toast("Find your Beam first"); return }
        val sound = currentSound()
        io.execute {
            try {
                SonosClient(ip).apply(sound, store.capabilities)?.let { toast(it) }
            } catch (e: Exception) {
                toast("Couldn't reach the Beam: ${e.message}")
            }
        }
    }

    private fun readFromBeam(quiet: Boolean) {
        val ip = store.beamIp ?: run { if (!quiet) toast("Find your Beam first"); return }
        io.execute {
            try {
                val s = SonosClient(ip).read(store.capabilities)
                ui.post { showSound(s) }
            } catch (e: Exception) {
                if (SonosClient.relocate(this, store) != null) { readFromBeam(quiet); return@execute }
                if (!quiet) toast("Couldn't reach the Beam: ${e.message}")
            }
        }
    }

    private fun applyPreset(p: Preset) {
        showSound(p.sound)
        val service = AutoService.instance
        val host = store.shieldHost
        when {
            isTv && service != null -> service.applyManual(p.id) { err -> toast(err ?: "${p.name} applied") }
            !isTv && host != null -> io.execute {
                try {
                    ShieldApi(host).apply(p.id)
                    toast("${p.name} applied")
                } catch (e: Exception) {
                    applyDirect(p) // Shield unreachable: talk to the Beam ourselves
                }
            }
            else -> applyDirect(p)
        }
    }

    private fun applyDirect(p: Preset) {
        val ip = store.beamIp ?: run { toast("Find your Beam first"); return }
        io.execute {
            try {
                val note = SonosClient(ip).apply(p.sound, store.capabilities)
                toast("${p.name} applied" + (note?.let { ". $it" } ?: ""))
            } catch (e: Exception) {
                if (SonosClient.relocate(this, store) != null) { applyDirect(p); return@execute }
                toast("Couldn't reach the Beam: ${e.message}")
            }
        }
    }

    private fun savePreset(p: Preset) {
        val sound = currentSound()
        presets = presets.map { if (it.id == p.id) it.copy(sound = sound) else it }
        store.presets = presets
        rebuildPresetGrids()
        val host = store.shieldHost
        if (!isTv && host != null) io.execute {
            try {
                ShieldApi(host).savePresets(presets)
                toast("Saved ${p.name} on the Shield too")
            } catch (e: Exception) {
                toast("Saved on this phone. Couldn't update the Shield: ${e.message}")
            }
        } else toast("Saved ${p.name}")
    }

    // ---- Finding things -------------------------------------------------------------------

    private fun findBeam() {
        beamView.text = "Looking for Sonos speakers on your Wi-Fi…"
        beamList.removeAllViews()
        io.execute {
            val found = runCatching { SonosClient.discover(this) }.getOrDefault(emptyList())
            ui.post {
                if (found.isEmpty()) {
                    beamView.text = "No Sonos speakers found. Check this device is on the same Wi-Fi as the Beam."
                    return@post
                }
                beamView.text = "Pick your Beam:"
                found.forEach { (ip, name) ->
                    beamList.addView(button("$name  ·  $ip") {
                        store.beamIp = ip
                        store.beamName = name
                        beamView.text = "$name at $ip. Checking for a Sub and rear speakers…"
                        beamList.removeAllViews()
                        io.execute {
                            val caps = runCatching { SonosClient(ip).capabilities() }.getOrNull()
                            if (caps != null) store.capabilities = caps
                            ui.post {
                                beamView.text = "$name at $ip" + describeCaps(store.capabilities)
                                applyCaps()
                                readFromBeam(quiet = true)
                            }
                            AutoService.instance?.reevaluate()
                        }
                    })
                }
            }
        }
    }

    private fun connectShield(host: String) {
        shieldView?.text = "Connecting to $host…"
        io.execute {
            try {
                ShieldApi(host).status()
                store.shieldHost = host
                ui.post { shieldView?.text = "Connected to the Shield at $host" }
                loadPresetsFromShield()
            } catch (e: Exception) {
                ui.post { shieldView?.text = "Couldn't connect to $host: ${e.message}" }
            }
        }
    }

    private fun loadPresetsFromShield() {
        val host = store.shieldHost ?: return
        io.execute {
            try {
                val list = ShieldApi(host).presets()
                store.presets = list
                ui.post {
                    presets = list
                    rebuildPresetGrids()
                }
            } catch (e: Exception) {
                // Keep the presets saved on this phone.
            }
        }
    }

    // ---- Status ---------------------------------------------------------------------------

    private fun label(pkg: String?): String {
        if (pkg == null) return "nothing"
        return runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }

    private fun presetName(id: String?): String = when (id) {
        null -> "none"
        else -> presets.firstOrNull { it.id == id }?.name ?: id
    }

    private fun describeCaps(c: Capabilities): String {
        val extras = listOfNotNull(
            if (c.sub) "Sub" else null,
            if (c.surrounds) "rear speakers" else null,
            if (c.trueplay) "Trueplay tuning" else null,
        )
        return if (extras.isEmpty()) "" else " (with " + extras.joinToString(", ") + ")"
    }

    private fun describe(app: String?, title: String?, artist: String?, format: String?, wanted: String?,
                         reason: String, confidence: Int, applied: String?, manual: Boolean,
                         note: String?, error: String?): String = buildString {
        append("Playing: ").append(label(app))
        if (!title.isNullOrBlank()) append(" · \"").append(title).append("\"")
        if (!artist.isNullOrBlank()) append(" · ").append(artist)
        if (!format.isNullOrBlank()) append("\nBeam input: ").append(format)
        append("\nBest fit: ").append(presetName(wanted)).append(" (").append(reason)
        if (wanted != null && reason.startsWith("Smart Auto")) append(", ").append(confidence).append("% sure")
        append(")")
        append("\nLast applied: ").append(presetName(applied))
        if (manual) append(" (picked by hand, held until the content changes)")
        if (!note.isNullOrBlank()) append("\n").append(note)
        if (!error.isNullOrBlank()) append("\nProblem: ").append(error)
    }

    private fun refreshStatus() {
        if (isTv) {
            updatePermissions()
            val service = AutoService.instance
            if (service == null) {
                statusView.text = "The background helper isn't running. Turn on notification access above."
                return
            }
            val s = AutoService.status
            statusView.text = describe(s.app, s.title, s.artist, s.format, s.wanted, s.reason, s.confidence,
                s.applied, s.manual, s.note, s.error)
            if (s.recentApp != assignedFor) drawAssign(s.recentApp)
            return
        }
        val host = store.shieldHost ?: run {
            statusView.text = "Connect to your Shield to see what it's playing."
            return
        }
        io.execute {
            try {
                val o = ShieldApi(host).status()
                ui.post { showRemoteStatus(o) }
            } catch (e: Exception) {
                ui.post { statusView.text = "Can't reach the Shield at $host right now." }
            }
        }
    }

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)

    private fun showRemoteStatus(o: JSONObject) {
        statusView.text = describe(
            o.str("app"), o.str("title"), o.str("artist"), o.str("format"), o.str("wanted"),
            o.optString("reason"), o.optInt("confidence"), o.str("applied"), o.optBoolean("manual"),
            o.str("note"), o.str("error"),
        )
        updateLearned(o.optInt("learned"))
        o.optJSONObject("caps")?.let { Capabilities.fromJson(it) }?.let { caps ->
            if (caps != store.capabilities) {
                store.capabilities = caps
                applyCaps()
            }
        }
        suppressEvents = true
        autoSwitch.isChecked = o.optBoolean("auto", true)
        suppressEvents = false
        val ip = o.str("beamIp")
        if (ip != null && store.beamIp == null) {
            store.beamIp = ip
            store.beamName = o.str("beamName")
            beamView.text = "${store.beamName ?: "Beam"} at $ip (from the Shield)"
            readFromBeam(quiet = true)
        }
    }

    // ---- Shield permissions and app rules ------------------------------------------------

    private fun notificationAccess(): Boolean =
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true

    @Suppress("DEPRECATION")
    private fun usageAccess(): Boolean {
        val ops = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    private fun updatePermissions() {
        val view = permsView ?: return
        val n = notificationAccess()
        val u = usageAccess()
        view.text = buildString {
            append(if (n) "✓ Notification access is on (needed to see what's playing)."
                   else "✗ Notification access is off. Without it nothing switches automatically.")
            append("\n")
            append(if (u) "✓ Usage access is on (spots apps that don't report what's playing)."
                   else "• Usage access is off. Optional, but it helps with some apps.")
        }
    }

    private fun openSettings(action: String, adbCommand: String) {
        try {
            startActivity(Intent(action))
        } catch (e: ActivityNotFoundException) {
            permsView?.text = "This screen isn't available on the Shield. Run this from a computer instead:\n$adbCommand"
        }
    }

    private fun drawAssign(pkg: String?) {
        val box = assignBox ?: return
        assignedFor = pkg
        box.removeAllViews()
        if (pkg == null) {
            note("No app seen yet. Play something in another app, then come back.", box)
        } else {
            val current = store.rules[pkg]
            val currentText = when (current) {
                null -> "Smart Auto"
                Rule.SMART, Rule.TITLE -> "Smart Auto"
                Rule.IGNORE -> "leave the Beam alone"
                else -> presetName(current)
            }
            note("Last app used: ${label(pkg)}. Now: $currentText.", box).setTextColor(ink)
            val choices = presets.map { p -> p.name to { setRule(pkg, p.id) } } +
                listOf(
                    "Smart Auto" to { setRule(pkg, Rule.SMART) },
                    "Leave alone" to { setRule(pkg, Rule.IGNORE) },
                    "Reset to default" to { setRule(pkg, null) },
                )
            box.addView(grid(choices, 4))
        }
        rulesView?.text = "All rules:\n" + store.rules.entries.sortedBy { label(it.key) }.joinToString("\n") { (k, v) ->
            val what = when (v) {
                Rule.SMART, Rule.TITLE -> "Smart Auto"
                Rule.IGNORE -> "leave alone"
                else -> presetName(v)
            }
            "• ${label(k)} → $what"
        }
    }

    private fun setRule(pkg: String, value: String?) {
        store.setRule(pkg, value)
        AutoService.instance?.reevaluate()
        drawAssign(pkg)
        toast("Saved rule for ${label(pkg)}")
    }
}
