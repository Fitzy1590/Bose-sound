package com.fitzy.beampresets

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Everything the Beam lets us change from the network. Bass and treble run from -10 to +10. */
data class Sound(
    val bass: Int,
    val treble: Int,
    val loudness: Boolean,
    val speech: Boolean,
    val night: Boolean,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("bass", bass).put("treble", treble)
        .put("loudness", loudness).put("speech", speech).put("night", night)

    fun describe(): String {
        fun signed(v: Int) = if (v > 0) "+$v" else "$v"
        val extras = listOfNotNull(
            if (loudness) "Loudness" else null,
            if (speech) "Speech" else null,
            if (night) "Night" else null,
        )
        return "Bass ${signed(bass)}, Treble ${signed(treble)}" +
            if (extras.isEmpty()) "" else " · " + extras.joinToString(", ")
    }

    companion object {
        fun fromJson(o: JSONObject) = Sound(
            bass = o.optInt("bass", 0).coerceIn(-10, 10),
            treble = o.optInt("treble", 0).coerceIn(-10, 10),
            loudness = o.optBoolean("loudness", true),
            speech = o.optBoolean("speech", false),
            night = o.optBoolean("night", false),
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
        const val LATE = "late"

        /** Starting points. Every one can be re-saved from the app. */
        val DEFAULTS = listOf(
            Preset(MOVIE, "Movie", Sound(bass = 2, treble = 0, loudness = true, speech = false, night = false)),
            Preset(SPORT, "Live sport", Sound(bass = 1, treble = 1, loudness = true, speech = true, night = false)),
            Preset(MUSIC, "Music", Sound(bass = 3, treble = 1, loudness = true, speech = false, night = false)),
            Preset(VOICE, "Podcast / voice", Sound(bass = -2, treble = 2, loudness = false, speech = true, night = false)),
            Preset(LATE, "Late night", Sound(bass = -3, treble = 1, loudness = false, speech = true, night = true)),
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
    }
}

/**
 * What to do with an app. A preset id, or [TITLE] to pick by the video title
 * (meant for YouTube), or [IGNORE] to leave the Beam alone.
 */
object Rule {
    const val TITLE = "title"
    const val IGNORE = "ignore"

    val DEFAULTS = mapOf(
        "com.google.android.youtube.tv" to TITLE,
        "com.google.android.youtube.tvmusic" to Preset.MUSIC,
        "com.spotify.tv.android" to Preset.MUSIC,
        "com.netflix.ninja" to Preset.MOVIE,
        "com.plexapp.android" to Preset.MOVIE,
        "com.disney.disneyplus" to Preset.MOVIE,
        "com.amazon.amazonvideo.livingroom" to Preset.MOVIE,
        "org.xbmc.kodi" to Preset.MOVIE,
        "com.dazn" to Preset.SPORT,
    )
}

class Store(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("beam_presets", Context.MODE_PRIVATE)

    var beamIp: String?
        get() = prefs.getString("beamIp", null)
        set(v) = prefs.edit().putString("beamIp", v).apply()

    var beamName: String?
        get() = prefs.getString("beamName", null)
        set(v) = prefs.edit().putString("beamName", v).apply()

    /** Phone only: where the Shield helper is listening. */
    var shieldHost: String?
        get() = prefs.getString("shieldHost", null)
        set(v) = prefs.edit().putString("shieldHost", v).apply()

    var autoEnabled: Boolean
        get() = prefs.getBoolean("auto", true)
        set(v) = prefs.edit().putBoolean("auto", v).apply()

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
            ?: Preset.DEFAULTS
        set(v) = prefs.edit().putString("presets", Preset.listToJson(v)).apply()

    fun preset(id: String): Preset? = presets.firstOrNull { it.id == id }

    fun savePresetSound(id: String, sound: Sound) {
        presets = presets.map { if (it.id == id) it.copy(sound = sound) else it }
    }

    var rules: Map<String, String>
        get() {
            val text = prefs.getString("rules", null) ?: return Rule.DEFAULTS
            return runCatching {
                val o = JSONObject(text)
                o.keys().asSequence().associateWith { o.getString(it) }
            }.getOrDefault(Rule.DEFAULTS)
        }
        set(v) = prefs.edit().putString("rules", JSONObject(v as Map<*, *>).toString()).apply()

    fun setRule(pkg: String, value: String?) {
        val next = rules.toMutableMap()
        if (value == null) next.remove(pkg) else next[pkg] = value
        rules = next
    }
}
