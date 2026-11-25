package org.cinito.online.search

import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.metadata.MediaLanguageClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUtilsAdultAndLanguageTest {
    private val magnet = SearchUtils.buildMagnet("1111111111111111111111111111111111111111", "Test")

    @Test
    fun xxxFranchiseIsNotAdultButPornTitleIs() {
        assertFalse(SearchUtils.isAdultContent("xXx (2002)"))
        assertFalse(SearchUtils.isAdultContent("xXx: Reactivated"))
        assertFalse(SearchUtils.isAdultContent("xXx.Return.of.Xander.Cage.2017.1080p"))
        assertFalse(SearchUtils.isAdultContent("xXx.State.of.the.Union.2005.1080p"))
        assertTrue(SearchUtils.isAdultContent("Hot Scene XXX 1080p"))
    }

    @Test
    fun genericTitleWordsAreNotAdultAndDescriptionOnlyUsesStrongTerms() {
        assertFalse(SearchUtils.isAdultContent("Vixen.S01E01.1080p.WEB-DL"))
        assertFalse(SearchUtils.isAdultContent("Fetish.Erotica.Film.2019.1080p"))
        assertFalse(SearchUtils.isAdultContent("Clip 1080p", "fetish erotica vixen"))
        assertTrue(SearchUtils.isAdultContent("Clip 1080p", "Fuente: pornhub"))
    }

    @Test
    fun espSoloIsUnknownWithGatedConfidence() {
        // "ESP" explícito es audio español sin región: SpanishGeneric (0,98). Solo "Dual"/"MULTi" sin idioma son Unknown.
        val result = MediaLanguageClassifier.classify("Movie.2024.1080p.ESP.mkv")
        assertEquals(AudioLanguageTag.SpanishGeneric, result.tag)
        assertEquals(0.98, result.confidence, 0.001)
    }

    @Test
    fun dualAudioWithoutSpanishIsUnknownNotOther() {
        val result = MediaLanguageClassifier.classify("Movie.2024.1080p.Dual.Audio.WEB-DL.x264")
        assertEquals(AudioLanguageTag.Unknown, result.tag)
        assertEquals(0.5, result.confidence, 0.001)
        assertFalse(result.tag == AudioLanguageTag.Other)
    }

    @Test
    fun latinoSubIsSubtitleNotAudio() {
        val result = MediaLanguageClassifier.classify("Movie 2024 1080p Latino SUB")
        assertEquals(AudioLanguageTag.SubSpanish, result.tag)
    }

    @Test
    fun platinumIsNotLatinoInTrackMetadata() {
        assertFalse(MediaLanguageClassifier.classifyTrackMetadata("spa", null, "Platinum") == AudioLanguageTag.Latino)
        assertEquals(AudioLanguageTag.Other, MediaLanguageClassifier.classifyTrackMetadata(null, null, "Platinum"))
    }

    @Test
    fun makeResultKeepsLanguageConfidence() {
        val generic = SearchUtils.makeResult(
            providerId = "test",
            providerName = "Test",
            title = "Movie.2024.1080p.ESP",
            magnetUri = magnet,
        )
        assertEquals(AudioLanguageTag.SpanishGeneric, generic.languageTag)
        assertEquals(0.98, generic.languageConfidence, 0.001)

        val latino = SearchUtils.makeResult(
            providerId = "test",
            providerName = "Test",
            title = "Movie.2024.1080p.LATINO",
            magnetUri = magnet,
        )
        assertEquals(AudioLanguageTag.Latino, latino.languageTag)
        assertEquals(0.98, latino.languageConfidence, 0.001)
    }
}
