package org.cinito.online.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SizeNormalizationAndSortTest {

    @Test fun parseSizeToBytesHandlesAllScalesAndDecimalFormats() {
        assertEquals(512L, SearchUtils.parseSizeToBytes("512 B"))
        assertEquals(1_500L, SearchUtils.parseSizeToBytes("1.5 KB"))
        assertEquals(1_536L, SearchUtils.parseSizeToBytes("1.5 KiB"))
        assertEquals(700_000_000L, SearchUtils.parseSizeToBytes("700 MB"))
        assertEquals(734_003_200L, SearchUtils.parseSizeToBytes("700 MiB"))
        assertEquals(1_500_000_000L, SearchUtils.parseSizeToBytes("1.5 GB"))
        assertEquals(1_500_000_000L, SearchUtils.parseSizeToBytes("1,5 GB"))
        assertEquals(1_610_612_736L, SearchUtils.parseSizeToBytes("1.5 GiB"))
        assertEquals(1_610_612_736L, SearchUtils.parseSizeToBytes("1,5 GiB"))
        assertEquals(2_000_000_000_000L, SearchUtils.parseSizeToBytes("2 TB"))
        assertEquals(2_199_023_255_552L, SearchUtils.parseSizeToBytes("2 TiB"))
        // French octet notation
        assertEquals(1_500_000_000L, SearchUtils.parseSizeToBytes("1,5 Go"))
        assertEquals(700_000_000L, SearchUtils.parseSizeToBytes("700 Mo"))
        // Mixed thousands + decimal separators
        assertEquals(1_024_500_000L, SearchUtils.parseSizeToBytes("1,024.5 MB"))
        assertEquals(1_024_500_000L, SearchUtils.parseSizeToBytes("1.024,5 MB"))
        // Zero / invalid
        assertNull(SearchUtils.parseSizeToBytes("0 B"))
        assertNull(SearchUtils.parseSizeToBytes(""))
        assertNull(SearchUtils.parseSizeToBytes(null))
    }

    @Test fun makeResultTreatsZeroSizeBytesAsUnknownOrFallsBackToText() {
        val fromText = SearchUtils.makeResult(
            providerId = "p",
            providerName = "P",
            title = "Movie.2024.1080p",
            magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            sizeText = "2,5 GB",
            sizeBytes = 0L,
        )
        assertEquals(2_500_000_000L, fromText.sizeBytes)

        val unknown = SearchUtils.makeResult(
            providerId = "p",
            providerName = "P",
            title = "Movie.2024.1080p",
            magnetUri = "magnet:?xt=urn:btih:abcdef0123456789abcdef0123456789abcdef01",
            sizeText = null,
            sizeBytes = 0L,
        )
        assertNull(unknown.sizeBytes)
    }

    @Test fun sortBySizeOrdersAcrossMixedUnitsAndPutsUnknownLast() {
        fun item(id: String, sizeText: String?, seeders: Int = 5) = SearchUtils.makeResult(
            providerId = "p",
            providerName = "P",
            title = "Movie.$id.1080p",
            magnetUri = "magnet:?xt=urn:btih:${id.padEnd(40, '0')}",
            sizeText = sizeText,
            seeders = seeders,
        )

        val items = listOf(
            item("a", "700 MB"),         // 700,000,000
            item("b", "1,5 GB"),         // 1,500,000,000 (used to become 15 GB!)
            item("c", "950 MiB"),        // 996,147,200
            item("d", "2.1 GiB"),        // ~2.25B
            item("e", "500 KB"),         // 500,000
            item("f", null),             // unknown
            item("g", "0 B"),            // unknown
        )

        val desc = SearchService.sortResults(items, SearchSortOrder.SizeDesc).map { it.title }
        assertEquals(
            listOf(
                "Movie.d.1080p",
                "Movie.b.1080p",
                "Movie.c.1080p",
                "Movie.a.1080p",
                "Movie.e.1080p",
                "Movie.f.1080p",
                "Movie.g.1080p",
            ),
            desc,
        )

        val asc = SearchService.sortResults(items, SearchSortOrder.SizeAsc).map { it.title }
        assertEquals(
            listOf(
                "Movie.e.1080p",
                "Movie.a.1080p",
                "Movie.c.1080p",
                "Movie.b.1080p",
                "Movie.d.1080p",
                "Movie.f.1080p",
                "Movie.g.1080p",
            ),
            asc,
        )
    }
}
