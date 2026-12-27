package com.fitzy.beampresets

/** What the Shield knows about what's playing. Every field except [pkg] may be missing. */
data class Playing(
    val pkg: String?,
    val appCategory: AppCategory = AppCategory.OTHER,
    val title: String? = null,
    val artist: String? = null,     // YouTube puts the channel name here
    val album: String? = null,
    val genre: String? = null,
    val durationMs: Long? = null,
    val format: String? = null,     // the Beam's HDMI input format, e.g. "Dolby Atmos (DD+)"
)

/** Android's app category (ApplicationInfo.category), mapped to what matters here. */
enum class AppCategory { GAME, AUDIO, VIDEO, NEWS, OTHER }

/** The preset to use, a plain-English reason, and how sure Smart Auto is (0 to 100). */
data class Decision(val presetId: String?, val reason: String, val confidence: Int = 100)

object Classifier {

    private val SPORT = listOf(
        "vs", "vs.", "v", "highlights", "live:", "match", "grand final", "kick-off", "kickoff", "full game",
        "premier league", "champions league", "world cup", "afl", "nrl", "nba", "nfl", "nhl", "mlb", "a-league",
        "f1", "formula 1", "grand prix", "motogp", "supercars", "ufc", "boxing", "cricket", "the ashes", "rugby",
        "state of origin", "tennis", "open final", "golf", "goals", "race", "qualifying",
    )
    private val MUSIC = listOf(
        "official video", "official music video", "music video", "official audio", "audio", "lyrics",
        "lyric video", "visualizer", "visualiser", "full album", "album", "remix", "ft.", "feat.", "live at",
        "live from", "concert", "tour", "playlist", "dj set", "mix", "acoustic", "cover", "karaoke",
    )
    private val TALK = listOf(
        "podcast", "interview", "episode", "explained", "documentary", "review", "reaction", "q&a",
        "lecture", "talk", "debate", "commentary", "analysis", "audiobook", "ted", "essay", "story",
        "unboxing", "tutorial", "how to", "vlog",
    )
    private val NEWS = listOf(
        "news", "breaking", "live coverage", "press conference", "headlines", "bulletin", "update",
        "election", "parliament", "senate", "weather", "abc news", "sky news", "bbc news", "cnn",
    )
    private val GAMING = listOf(
        "gameplay", "walkthrough", "let's play", "lets play", "speedrun", "playthrough", "minecraft",
        "fortnite", "call of duty",
    )
    private val MOVIE = listOf(
        "trailer", "movie", "film", "full movie", "season", "s01", "s02", "s03", "official trailer", "4k hdr",
    )

    private fun matches(text: String, keyword: String): Boolean =
        Regex("(?<![a-z0-9])" + Regex.escape(keyword.trim()) + "(?![a-z0-9])").containsMatchIn(text)

    /** Kept for the simple keyword check (and tests): first title match by priority. */
    fun fromTitle(title: String?): Pair<String, String>? {
        if (title.isNullOrBlank()) return null
        val t = title.lowercase()
        val ordered = listOf(Preset.SPORT to SPORT, Preset.NEWS to NEWS, Preset.MUSIC to MUSIC,
            Preset.GAMING to GAMING, Preset.VOICE to TALK, Preset.MOVIE to MOVIE)
        for ((id, words) in ordered) words.firstOrNull { matches(t, it) }?.let { return id to it.trim() }
        return null
    }

    fun inNightWindow(hour: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> hour in start until end
        else -> hour >= start || hour < end
    }

    /** Learned-choice key: app + channel/artist. Null when the channel isn't known. */
    fun learnKey(p: Playing): String? {
        val pkg = p.pkg ?: return null
        val who = (p.artist ?: p.album)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return "$pkg|$who"
    }

    private class Scores {
        val points = linkedMapOf<String, Int>()
        val why = linkedMapOf<String, MutableList<String>>()
        fun add(id: String, pts: Int, reason: String) {
            points[id] = (points[id] ?: 0) + pts
            why.getOrPut(id) { mutableListOf() }.add(reason)
        }
    }

    /**
     * Smart Auto: scores each preset from everything known about what's playing.
     * Weights: your past choice for this channel 10, title keyword 4 each (max 2),
     * genre 5, app category 3, audio format 2-3, length 2, artist+album 2.
     */
    fun smart(p: Playing): Decision {
        val s = Scores()
        val title = p.title?.lowercase().orEmpty()
        val genre = p.genre?.lowercase().orEmpty()

        // Title keywords (each category counts at most twice).
        if (title.isNotEmpty()) {
            listOf(Preset.SPORT to SPORT, Preset.NEWS to NEWS, Preset.MUSIC to MUSIC, Preset.GAMING to GAMING,
                Preset.VOICE to TALK, Preset.MOVIE to MOVIE).forEach { (id, words) ->
                words.filter { matches(title, it) }.take(2).forEach { s.add(id, 4, "title says \"${it.trim()}\"") }
            }
        }
        // Genre metadata (Plex, Kodi, music apps).
        if (genre.isNotEmpty()) {
            when {
                listOf("sport", "football", "soccer").any { genre.contains(it) } -> s.add(Preset.SPORT, 5, "genre $genre")
                listOf("news").any { genre.contains(it) } -> s.add(Preset.NEWS, 5, "genre $genre")
                listOf("podcast", "talk", "documentary", "spoken", "audiobook", "comedy").any { genre.contains(it) } ->
                    s.add(Preset.VOICE, 5, "genre $genre")
                listOf("action", "adventure", "sci-fi", "science fiction", "thriller", "horror", "war", "drama",
                    "animation", "fantasy", "crime", "mystery", "family").any { genre.contains(it) } ->
                    s.add(Preset.MOVIE, 5, "genre $genre")
                else -> s.add(Preset.MUSIC, 3, "genre $genre")
            }
        }
        // What kind of app it is.
        when (p.appCategory) {
            AppCategory.GAME -> s.add(Preset.GAMING, 6, "it's a game")
            AppCategory.AUDIO -> s.add(Preset.MUSIC, 3, "music app")
            AppCategory.NEWS -> s.add(Preset.NEWS, 3, "news app")
            AppCategory.VIDEO -> s.add(Preset.MOVIE, 1, "video app")
            AppCategory.OTHER -> {}
        }
        // Music tracks carry artist + album.
        if (!p.artist.isNullOrBlank() && !p.album.isNullOrBlank()) s.add(Preset.MUSIC, 2, "has artist and album")
        // Audio format arriving at the Beam.
        val fmt = p.format?.lowercase().orEmpty()
        when {
            fmt.contains("atmos") -> s.add(Preset.MOVIE, 3, "Dolby Atmos audio")
            fmt.contains("5.1") -> { s.add(Preset.MOVIE, 2, "5.1 surround audio"); s.add(Preset.SPORT, 1, "5.1 surround audio") }
            fmt.contains("2.0") || fmt.contains("stereo") -> {
                s.add(Preset.MUSIC, 1, "stereo audio"); s.add(Preset.VOICE, 1, "stereo audio")
            }
        }
        // Length: songs are short, films are long.
        p.durationMs?.takeIf { it > 0 }?.let { ms ->
            val min = ms / 60000
            when {
                min in 1..7 -> s.add(Preset.MUSIC, 2, "$min min long")
                min >= 75 -> { s.add(Preset.MOVIE, 2, "$min min long"); s.add(Preset.SPORT, 1, "$min min long") }
                min in 20..74 -> s.add(Preset.VOICE, 1, "$min min long")
            }
        }

        if (s.points.isEmpty()) return Decision(null, "Not enough information to choose, so nothing changed", 0)
        val ranked = s.points.entries.sortedByDescending { it.value }
        val best = ranked[0]
        val second = ranked.getOrNull(1)?.value ?: 0
        val confidence = ((best.value - second) * 100 / best.value.coerceAtLeast(1)).coerceIn(0, 100)
        val reasons = s.why[best.key].orEmpty().distinct().take(3).joinToString(", ")
        // A single weak hint isn't enough to change the sound.
        if (best.value < 3) return Decision(null, "Only a weak hint ($reasons), so nothing changed", confidence)
        return Decision(best.key, "Smart Auto: $reasons", confidence)
    }

    fun decide(settings: AutoSettings, p: Playing, hour: Int): Decision {
        if (settings.nightEnabled && inNightWindow(hour, settings.nightStart, settings.nightEnd)) {
            return Decision(Preset.LATE, "Night schedule (%02d:00 to %02d:00)".format(settings.nightStart, settings.nightEnd))
        }
        val pkg = p.pkg ?: return Decision(null, "Nothing playing, so the Beam is left as it is")

        // Your own corrections for this channel or artist come first.
        learnKey(p)?.let { key ->
            settings.learned[key]?.let { return Decision(it, "You chose this before for ${p.artist ?: p.album}") }
        }

        return when (val rule = settings.rules[pkg] ?: Rule.SMART) {
            Rule.IGNORE -> Decision(null, "This app is set to leave the Beam alone")
            Rule.SMART, Rule.TITLE -> smart(p)
            else -> Decision(rule, "Rule for this app")
        }
    }
}
