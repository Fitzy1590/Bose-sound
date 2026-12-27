package com.fitzy.beampresets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassifierTest {
    private val settings = AutoSettings(emptyMap(), emptyMap(), false, 22, 7)

    @Test fun nightWindowWrapsMidnight() {
        assertTrue(Classifier.inNightWindow(23, 22, 7))
        assertTrue(Classifier.inNightWindow(3, 22, 7))
        assertFalse(Classifier.inNightWindow(12, 22, 7))
        assertFalse(Classifier.inNightWindow(5, 5, 5))
        assertTrue(Classifier.inNightWindow(9, 8, 17))
        assertFalse(Classifier.inNightWindow(17, 8, 17))
    }

    @Test fun titleMatchesWholeWordsOnly() {
        assertNull(Classifier.fromTitle("canvas"))
        assertEquals(Preset.SPORT, Classifier.fromTitle("Collingwood vs Carlton")?.first)
        assertNull(Classifier.fromTitle("   "))
        assertNull(Classifier.fromTitle(null))
    }

    @Test fun learnKeyNeedsArtistOrAlbum() {
        assertNull(Classifier.learnKey(Playing(pkg = "a")))
        assertNull(Classifier.learnKey(Playing(pkg = null, artist = "x")))
        assertEquals("a|chan", Classifier.learnKey(Playing("a", artist = " Chan ")))
    }

    @Test fun smartNeedsEnoughEvidence() {
        val none = Classifier.smart(Playing("a"))
        assertNull(none.presetId)
        assertEquals(0, none.confidence)
        assertNull(Classifier.smart(Playing("a", appCategory = AppCategory.VIDEO)).presetId)
    }

    @Test fun smartPicksGamingForGameApp() {
        assertEquals(Preset.GAMING, Classifier.smart(Playing("g", appCategory = AppCategory.GAME)).presetId)
    }

    @Test fun nightScheduleBeatsEverything() {
        val s = settings.copy(nightEnabled = true)
        assertEquals(Preset.LATE, Classifier.decide(s, Playing("a", appCategory = AppCategory.GAME), 23).presetId)
    }

    @Test fun nothingPlayingLeavesBeamAlone() {
        assertNull(Classifier.decide(settings, Playing(null), 12).presetId)
    }

    @Test fun learnedChoiceWinsOverRule() {
        val s = settings.copy(rules = mapOf("a" to Preset.MOVIE), learned = mapOf("a|chan" to Preset.MUSIC))
        assertEquals(Preset.MUSIC, Classifier.decide(s, Playing("a", artist = "Chan"), 12).presetId)
    }

    @Test fun ignoreAndFixedRules() {
        val s = settings.copy(rules = mapOf("i" to Rule.IGNORE, "f" to Preset.NEWS))
        assertNull(Classifier.decide(s, Playing("i"), 12).presetId)
        assertEquals(Preset.NEWS, Classifier.decide(s, Playing("f"), 12).presetId)
    }
}
