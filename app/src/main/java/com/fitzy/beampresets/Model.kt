package com.fitzy.beampresets

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Every setting a Sonos Beam (Gen 2) accepts over the network, as used by SoCo.
 * Optional fields are null when a preset should leave that setting alone, or
 * when the hardware isn't there (sub and surround settings need a Sub / rears).
 */
data class Sound(
    val bass: Int,                       // -10..10
    val treble: Int,                     // -10..10
    val loudness: Boolean,
    val speech: Boolean,                 // Speech Enhancement (DialogLevel)
    val night: Boolean,                  // Night Sound (NightMode)
    val sub: Int? = null,                // Sub level, -15..15
    val surroundTv: Int? = null,         // Rear level for TV audio, -15..15
    val surroundMusic: Int? = null,      // Rear level for music, -15..15
    val musicFull: Boolean? = null,      // Rears play music at full volume (true) or ambient (false)
    val lipSync: Int? = null,            // TV dialogue sync delay, 0..5
    val trueplay: Boolean? = null,       // Use the Trueplay room tuning, if the Beam has one
    val maxVolume: Int? = null,          // Volume cap while this preset is on, 1..100
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("bass", bass); put("treble", treble)
        put("loudness", loudness); put("speech", speech); put("night", night)
        sub?.let { put("sub", it) }
        surroundTv?.let { put("surroundTv", it) }
        surroundMusic?.let { put("surroundMusic", it) }
        musicFull?.let { put("musicFull", it) }
        lipSync?.let { put("lipSync", it) }
        trueplay?.let { put("trueplay", it) }
        maxVolume?.let { put("maxVolume", it) }
    }

    fun describe(): String {
        fun signed(v: Int) = if (v > 0) "+$v" else "$v"
        val parts = mutableListOf("Bass ${signed(bass)}", "Treble ${signed(treble)}")
        if (loudness) parts += "Loudness"
        if (speech) parts += "Speech"
        if (night) parts += "Night"
        sub?.let { parts += "Sub ${signed(it)}" }
        surroundTv?.let { parts += "Rears ${signed(it)}" }
        musicFull?.let { parts += if (it) "Music rears full" else "Music rears ambient" }
        lipSync?.let { parts += "Lip sync $it" }
        trueplay?.let { parts += if (it) "Trueplay on" else "Trueplay off" }
        maxVolume?.let { parts += "Max vol $it" }
        return parts.joinToString(" · ")
    }

    companion object {
        private fun JSONObject.intOrNull(k: String, lo: Int, hi: Int) =
            if (has(k) && !isNull(k)) optInt(k).coerceIn(lo, hi) else null
        private fun JSONObject.boolOrNull(k: String) = if (has(k) && !isNull(k)) optBoolean(k) else null

        fun fromJson(o: JSONObject) = Sound(
            bass = o.optInt("bass", 0).coerceIn(-10, 10),
            treble = o.optInt("treble", 0).coerceIn(-10, 10),
            loudness = o.optBoolean("loudness", true),
            speech = o.optBoolean("speech", false),
            night = o.optBoolean("night", false),
            sub = o.intOrNull("sub", -15, 15),
            surroundTv = o.intOrNull("surroundTv", -15, 15),
            surroundMusic = o.intOrNull("surroundMusic", -15, 15),
            musicFull = o.boolOrNull("musicFull"),
            lipSync = o.intOrNull("lipSync", 0, 5),
            trueplay = o.boolOrNull("trueplay"),
            maxVolume = o.intOrNull("maxVolume", 1, 100),
        )
    }
}

data class Preset(val id: String, val name: String, val sound: Sound) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("sound", sound.toJson())

    companion object {
        const val MOVIE = "movie"
        const val SPORT = "sport"
        const val MUSIC = "music"
        const val VOICE = "voice"
        const val NEWS = "news"
        const val GAMING = "gaming"
        const val LATE = "late"

        /**
         * Starting points tuned for a Beam Gen 2. Sub and rear values only take
         * effect if those speakers are paired. All of them can be re-saved in the app.
         */
        val DEFAULTS = listOf(
            Preset(MOVIE, "Movie", Sound(bass = 2, treble = 0, loudness = true, speech = false, night = false,
                sub = 2, surroundTv = 2, trueplay = true)),
            Preset(SPORT, "Live sport", Sound(bass = 1, treble = 2, loudness = true, speech = true, night = false,
                sub = 0, surroundTv = 4, trueplay = true)),
            Preset(MUSIC, "Music", Sound(bass = 3, treble = 1, loudness = true, speech = false, night = false,
                sub = 1, surroundMusic = 0, musicFull = true, trueplay = true)),
            Preset(VOICE, "Podcast / voice", Sound(bass = -2, treble = 2, loudness = false, speech = true, night = false,
                sub = -4, surroundTv = -4, trueplay = true)),
            Preset(NEWS, "News / talk TV", Sound(bass = -3, treble = 3, loudness = false, speech = true, night = true,
                sub = -6, surroundTv = -6, trueplay = true)),
            Preset(GAMING, "Gaming", Sound(bass = 2, treble = 1, loudness = true, speech = false, night = false,
                sub = 2, surroundTv = 3, lipSync = 0, trueplay = true)),
            Preset(LATE, "Late night", Sound(bass = -3, treble = 1, loudness = false, speech = true, night = true,
                sub = -8, surroundTv = -6, maxVolume = 30, trueplay = true)),
        )

        fun fromJson(o: JSONObject) = Preset(
            id = o.getString("id"),
            name = o.optString("name", o.getString("id")),
            sound = Sound.fromJson(o.optJSONObject("sound") ?: JSONObject()),
        )

        fun listToJson(list: List<Preset>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        fun listFromJson(text: String): List<Preset> {
            val arr = JSONArray(text)
            return (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
        }

        /** Adds any built-in presets a saved list is missing (e.g. after an update adds new ones). */
        fun withDefaults(saved: List<Preset>): List<Preset> =
            saved + DEFAULTS.filter { d -> saved.none { it.id == d.id } }
    }
}

/**
 * What to do with an app: a preset id, [SMART] (score what's playing), or
 * [IGNORE] (leave the Beam alone). [TITLE] is kept for older saved rules and
 * behaves like [SMART].
 */
object Rule {
    const val SMART = "smart"
    const val TITLE = "title"
    const val IGNORE = "ignore"

    val DEFAULTS = mapOf(
        "com.google.android.youtube.tv" to SMART,
        "com.google.android.youtube.tvmusic" to Preset.MUSIC,
        "com.spotify.tv.android" to Preset.MUSIC,
        "com.netflix.ninja" to Preset.MOVIE,
        "com.disney.disneyplus" to Preset.MOVIE,
        "com.amazon.amazonvideo.livingroom" to Preset.MOVIE,
        "com.plexapp.android" to SMART,
        "org.xbmc.kodi" to SMART,
        "com.dazn" to Preset.SPORT,
        "com.nvidia.geforcenow" to Preset.GAMING,
        "com.nvidia.ota" to IGNORE,
    )
}

/** Settings the classifier needs, separated from Android storage so it can be tested. */
data class AutoSettings(
    val rules: Map<String, String>,
    val learned: Map<String, String>,
    val nightEnabled: Boolean,
    val nightStart: Int,
    val nightEnd: Int,
)

/** Rear/sub/Trueplay support found on the Beam. Unsupported settings are hidden and never sent. */
data class Capabilities(val sub: Boolean = false, val surrounds: Boolean = false, val trueplay: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("sub", sub).put("surrounds", surrounds).put("trueplay", trueplay)

    companion object {
        fun fromJson(o: JSONObject) = Capabilities(o.optBoolean("sub"), o.optBoolean("surrounds"), o.optBoolean("trueplay"))
    }
}

class Store(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("beam_presets", Context.MODE_PRIVATE)

    var beamIp: String?
        get() = prefs.getString("beamIp", null)
        set(v) = prefs.edit().putString("beamIp", v).apply()

    var beamName: String?
        get() = prefs.getString("beamName", null)
        set(v) = prefs.edit().putString("beamName", v).apply()

    var capabilities: Capabilities
        get() = prefs.getString("caps", null)?.let { runCatching { Capabilities.fromJson(JSONObject(it)) }.getOrNull() }
            ?: Capabilities()
        set(v) = prefs.edit().putString("caps", v.toJson().toString()).apply()

    /** Phone only: where the Shield helper is listening. */
    var shieldHost: String?
        get() = prefs.getString("shieldHost", null)
        set(v) = prefs.edit().putString("shieldHost", v).apply()

    var autoEnabled: Boolean
        get() = prefs.getBoolean("auto", true)
        set(v) = prefs.edit().putBoolean("auto", v).apply()

    var showOnScreen: Boolean
        get() = prefs.getBoolean("onScreen", true)
        set(v) = prefs.edit().putBoolean("onScreen", v).apply()

    var learnFromChoices: Boolean
        get() = prefs.getBoolean("learn", true)
        set(v) = prefs.edit().putBoolean("learn", v).apply()

    var checkUpdatesOnLaunch: Boolean
        get() = prefs.getBoolean("checkUpdates", true)
        set(v) = prefs.edit().putBoolean("checkUpdates", v).apply()

    var nightEnabled: Boolean
        get() = prefs.getBoolean("night", true)
        set(v) = prefs.edit().putBoolean("night", v).apply()

    var nightStart: Int
        get() = prefs.getInt("nightStart", 22)
        set(v) = prefs.edit().putInt("nightStart", ((v % 24) + 24) % 24).apply()

    var nightEnd: Int
        get() = prefs.getInt("nightEnd", 7)
        set(v) = prefs.edit().putInt("nightEnd", ((v % 24) + 24) % 24).apply()

    var presets: List<Preset>
        get() = prefs.getString("presets", null)
            ?.let { runCatching { Preset.listFromJson(it) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }
            ?.let { Preset.withDefaults(it) }
            ?: Preset.DEFAULTS
        set(v) = prefs.edit().putString("presets", Preset.listToJson(v)).apply()

    fun preset(id: String): Preset? = presets.firstOrNull { it.id == id }

    private fun readMap(key: String, fallback: Map<String, String>): Map<String, String> {
        val text = prefs.getString(key, null) ?: return fallback
        return runCatching {
            val o = JSONObject(text)
            o.keys().asSequence().associateWith { o.getString(it) }
        }.getOrDefault(fallback)
    }

    private fun writeMap(key: String, map: Map<String, String>) =
        prefs.edit().putString(key, JSONObject(map as Map<*, *>).toString()).apply()

    var rules: Map<String, String>
        get() = Rule.DEFAULTS + readMap("rules", emptyMap())
        set(v) = writeMap("rules", v)

    fun setRule(pkg: String, value: String?) {
        val next = readMap("rules", emptyMap()).toMutableMap()
        if (value == null) next.remove(pkg) else next[pkg] = value
        // Removing a built-in rule falls back to Smart Auto rather than the default.
        if (value == null && Rule.DEFAULTS.containsKey(pkg)) next[pkg] = Rule.SMART
        rules = next
    }

    /** Presets you picked by hand, keyed by app + channel/artist. Smart Auto prefers these. */
    var learned: Map<String, String>
        get() = readMap("learned", emptyMap())
        set(v) = writeMap("learned", v)

    fun learn(key: String, presetId: String) {
        val next = LinkedHashMap(learned)
        next.remove(key)
        next[key] = presetId
        while (next.size > 400) next.remove(next.keys.first())
        learned = next
    }

    fun autoSettings() = AutoSettings(rules, learned, nightEnabled, nightStart, nightEnd)
}
