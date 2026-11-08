package com.fitzy.beampresets

/** The preset to use and a plain-English reason, shown in the app. */
data class Decision(val presetId: String?, val reason: String)

object Classifier {

    private val SPORT = listOf(
        "vs", "vs.", "v", "highlights", "live:", "match", "grand final", "kick-off", "kickoff",
        "premier league", "champions league", "world cup", "afl", "nrl", "nba", "nfl", "nhl", "mlb",
        "f1", "formula 1", "motogp", "ufc", "boxing", "cricket", "rugby", "tennis", "golf", "goals",
    )
    private val MUSIC = listOf(
        "official video", "official music video", "music video", "official audio", "(audio)", "lyrics",
        "lyric video", "full album", "remix", "ft.", "feat.", "live at", "live from", "concert",
        "playlist", "dj set",
    )
    private val TALK = listOf(
        "podcast", "interview", "episode", "ep", "ep.", "explained", "news", "documentary", "review",
        "reaction", "q&a", "lecture", "talk", "debate", "commentary", "analysis", "audiobook",
    )

    private fun matches(text: String, keyword: String): Boolean =
        Regex("(?<![a-z0-9])" + Regex.escape(keyword.trim()) + "(?![a-z0-9])").containsMatchIn(text)

    /** Guesses a preset from a video title, or null if nothing matches. Whole words only. */
    fun fromTitle(title: String?): Pair<String, String>? {
        if (title.isNullOrBlank()) return null
        val t = title.lowercase()
        SPORT.firstOrNull { matches(t, it) }?.let { return Preset.SPORT to it.trim() }
        MUSIC.firstOrNull { matches(t, it) }?.let { return Preset.MUSIC to it.trim() }
        TALK.firstOrNull { matches(t, it) }?.let { return Preset.VOICE to it.trim() }
        return null
    }

    fun inNightWindow(hour: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> hour in start until end
        else -> hour >= start || hour < end
    }

    fun decide(store: Store, pkg: String?, title: String?, hour: Int): Decision {
        if (store.nightEnabled && inNightWindow(hour, store.nightStart, store.nightEnd)) {
            return Decision(Preset.LATE, "Night schedule (%02d:00 to %02d:00)".format(store.nightStart, store.nightEnd))
        }
        if (pkg == null) return Decision(null, "Nothing playing, so the Beam is left as it is")

        val rule = store.rules[pkg]
            ?: return Decision(null, "No rule for $pkg yet. Assign one on the Shield.")
        return when (rule) {
            Rule.IGNORE -> Decision(null, "$pkg is set to leave the Beam alone")
            Rule.TITLE -> {
                val hit = fromTitle(title)
                if (hit != null) Decision(hit.first, "Title mentions \"${hit.second}\"")
                else Decision(Preset.VOICE, "No keyword in the title, so using Podcast / voice")
            }
            else -> Decision(rule, "Rule for $pkg")
        }
    }
}
