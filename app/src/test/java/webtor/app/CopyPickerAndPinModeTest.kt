package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import webtor.app.local.LocalItem

class CopyPickerAndPinModeTest {

    @Test
    fun buildDuplicateOptionsFormatsLocalAndDownloadCopiesAndDropsMissing() {
        val dl = DownloadEntry(
            key = "dl1",
            title = "Dune 2021",
            source = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            metadata = "",
            engineId = null,
            destination = "Downloads",
            files = listOf(
                SavedFile(
                    index = 0,
                    name = "Dune.2021.1080p.mkv",
                    path = "Dune.2021.1080p.mkv",
                    length = 2_000_000_000L,
                    playbackPositionMs = 50_000L,
                    playbackDurationMs = 100_000L,
                ),
            ),
            selected = setOf(0),
        )
        val localEntry = DownloadEntry(
            key = "lf:1111222233334444",
            title = "Dune",
            source = "content://com.android.externalstorage.documents/document/primary%3AMovies%2FDune.mkv",
            metadata = "",
            engineId = null,
            destination = "Movies",
            files = emptyList(),
            selected = emptySet(),
        )
        val local = LocalItem(
            key = "lf:1111222233334444",
            name = "Dune.mkv",
            title = "Dune",
            year = 2021,
            season = null,
            episode = null,
            folderName = "Movies",
            sizeBytes = 1_500_000_000L,
            positionMs = 0L,
            durationMs = 0L,
            watched = true,
            lastWatchedAt = 0L,
            firstSeenAt = 10L,
            hidden = false,
            isNew = false,
            availability = Availability.Available,
            entry = localEntry,
        )

        val tied = listOf(
            CopyCandidate("dl1", progressMs = 0L, isPinned = false, updatedAt = 10L),
            CopyCandidate(local.key, progressMs = 0L, isPinned = false, updatedAt = 10L),
            CopyCandidate("gone", progressMs = 0L, isPinned = false, updatedAt = 10L),
        )
        val options = buildDuplicateOptions(tied, listOf(dl), listOf(local))
        assertEquals(2, options.size)
        assertEquals(ItemStateText.ORIGIN_CINITO, options[0].origin)
        assertEquals(50, options[0].progressPercent)
        assertTrue(options[0].summary.contains("visto al 50 %"))
        assertTrue(options[1].origin.contains("Movies"))
        assertTrue(options[1].summary.contains("visto"))
    }

    @Test
    fun pinModePreferenceMatchesQualityAndLanguageAndFallsBackWithoutMetadata() {
        val hashA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val hashB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val pin = PinnedSource(
            titleKey = "tt1234567",
            season = null,
            episode = null,
            infohash = hashA,
            magnet = "magnet:?xt=urn:btih:$hashA",
            name = "Movie 1080p Latino",
            sizeBytes = 1_000L,
            quality = "1080p",
            languages = listOf("es-419"),
            fileIndices = null,
            providerId = "yts",
            pinnedAt = 1_000L,
            mode = PinMode.PREFERENCE,
        )
        val candidate = PinCandidate(
            infohash = hashB,
            magnet = "magnet:?xt=urn:btih:$hashB",
            name = "Movie 1080p Latino WEB-DL",
            sizeBytes = 1_200L,
            quality = "1080p",
            languages = listOf("es-419"),
            seeders = 42,
            providerId = "yts",
        )
        val res = resolvePinned(pin, listOf(candidate))
        assertTrue(res is PinResolution.Similar)

        val bare = pin.copy(quality = null, languages = emptyList(), mode = PinMode.EXACT)
        assertEquals(PinMode.EXACT, withPinMode(bare, PinMode.PREFERENCE).mode)
    }
}
