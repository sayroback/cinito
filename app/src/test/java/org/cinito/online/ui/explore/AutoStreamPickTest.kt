package org.cinito.online.ui.explore

import org.cinito.online.metadata.MediaMetadata
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchUtils
import org.cinito.online.search.TorrentSearchResult
import org.cinito.online.search.core.AutoPickMiss
import org.cinito.online.search.core.AutoPickOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoStreamPickTest {

    private fun torrent(
        title: String,
        seeders: Int,
        hashDigit: Char,
        latinoField: Boolean = true,
    ): TorrentSearchResult = SearchUtils.makeResult(
        providerId = "knaben",
        providerName = "Knaben",
        title = title,
        magnetUri = SearchUtils.buildMagnet(hashDigit.toString().repeat(40), "Test"),
        seeders = seeders,
        providerLanguageField = if (latinoField) "🇲🇽" else null,
    )

    private fun missOf(outcome: AutoPickOutcome): AutoPickMiss? =
        (outcome as? AutoPickOutcome.Missed)?.reason

    @Test
    fun episodeMismatchWhenOnlyAnotherEpisodeIsAvailable() {
        val other = torrent("Show S01E01 1080p WEB-DL Latino", seeders = 40, hashDigit = '1')

        val outcome = pickAutoStream(
            results = listOf(other),
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            requestedSeason = 1,
            requestedEpisode = 2,
        )

        assertEquals(AutoPickMiss.EpisodeMismatch, missOf(outcome))
    }

    @Test
    fun seasonPackIsNeverPickedForAnExactEpisode() {
        val pack = torrent("Show S01 1080p WEB-DL Latino", seeders = 300, hashDigit = '2')
        val episode = torrent("Show S01E02 1080p WEB-DL Latino", seeders = 20, hashDigit = '3')

        val outcome = pickAutoStream(
            results = listOf(pack, episode),
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            requestedSeason = 1,
            requestedEpisode = 2,
        )

        assertEquals(episode.id, (outcome as? AutoPickOutcome.Picked)?.result?.id)
    }

    @Test
    fun onlySeasonPackForExactEpisodeIsEpisodeMismatch() {
        val pack = torrent("Show S01 1080p WEB-DL Latino", seeders = 300, hashDigit = '4')

        val outcome = pickAutoStream(
            results = listOf(pack),
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            requestedSeason = 1,
            requestedEpisode = 2,
        )

        assertEquals(AutoPickMiss.EpisodeMismatch, missOf(outcome))
    }

    @Test
    fun onlyDeadCandidatesReturnOnlyDead() {
        val deadA = torrent("Show S01E02 1080p WEB-DL Latino", seeders = 0, hashDigit = '5')
        val deadB = torrent("Show S01E02 720p WEB-DL Latino", seeders = 0, hashDigit = '6')

        val outcome = pickAutoStream(
            results = listOf(deadA, deadB),
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            requestedSeason = 1,
            requestedEpisode = 2,
        )

        assertEquals(AutoPickMiss.OnlyDead, missOf(outcome))
    }

    @Test
    fun onlyCamCandidatesReturnOnlyCam() {
        val cam = torrent("Movie 2026 1080p HDCAM Latino", seeders = 30, hashDigit = '7')

        val outcome = pickAutoStream(
            results = listOf(cam),
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
        )

        assertEquals(AutoPickMiss.OnlyCam, missOf(outcome))
    }

    @Test
    fun onlyLatinoWithoutLatinoSourceReturnsNoLatinoSource() {
        val english = torrent(
            "Show S01E02 1080p WEB-DL",
            seeders = 80,
            hashDigit = '8',
            latinoField = false,
        )

        val outcome = pickAutoStream(
            results = listOf(english),
            languageFilter = SearchLanguageFilter.OnlyLatino,
            requestedSeason = 1,
            requestedEpisode = 2,
        )

        assertEquals(AutoPickMiss.NoLatinoSource, missOf(outcome))
    }

    @Test
    fun onlyLatinoPicksTheLatinoSourceWhenPresent() {
        val english = torrent("Show S01E02 1080p WEB-DL", seeders = 500, hashDigit = '9', latinoField = false)
        val latino = torrent("Show S01E02 1080p WEB-DL Latino", seeders = 25, hashDigit = 'a')

        val outcome = pickAutoStream(
            results = listOf(english, latino),
            languageFilter = SearchLanguageFilter.OnlyLatino,
            requestedSeason = 1,
            requestedEpisode = 2,
        )

        assertEquals(latino.id, (outcome as? AutoPickOutcome.Picked)?.result?.id)
    }

    @Test
    fun titleUnrelatedToCatalogMediaReturnsNotRelevantToTitle() {
        val breakingBad = MediaMetadata(
            id = "tt0903747",
            type = "series",
            title = "Breaking Bad",
            year = 2008,
        )
        val unrelated = torrent("Otra Serie S01E02 1080p Latino", seeders = 60, hashDigit = 'b')

        val outcome = pickAutoStream(
            results = listOf(unrelated),
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            media = breakingBad,
            requestedSeason = 1,
            requestedEpisode = 2,
        )

        assertEquals(AutoPickMiss.NotRelevantToTitle, missOf(outcome))
    }
}
