package org.cinito.online.search.core

import org.cinito.online.search.SearchLanguageFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderLanguageProfilesTest {
    @Test
    fun onlyLatinoUsesLatinoThenLatForSolid() {
        assertEquals(
            listOf("Super Mario Bros Movie Latino", "Super Mario Bros Movie lat", "Super Mario Bros Movie dual lat"),
            ProviderLanguageProfiles.queries("solidtorrents", SearchLanguageFilter.OnlyLatino, "Super Mario Bros Movie"),
        )
    }

    @Test
    fun spanishAllAddsCastellanoForTorrentsCsvButNotLatinoAlone() {
        assertEquals(
            listOf("X", "X Castellano"),
            ProviderLanguageProfiles.queries("torrentscsv", SearchLanguageFilter.SpanishAll, "X"),
        )
        assertEquals(listOf("X"), ProviderLanguageProfiles.queries("torrentscsv", SearchLanguageFilter.OnlyLatino, "X"))
    }

    @Test
    fun genericWhenNoProfileOrFilter() {
        assertNull(ProviderLanguageProfiles.queries("thepiratebay", SearchLanguageFilter.OnlyLatino, "X"))
        assertNull(ProviderLanguageProfiles.queries("solidtorrents", SearchLanguageFilter.AllLanguages, "X"))
    }

    @Test
    fun yearAndNoiseProvidersExcludedForLatinoFilters() {
        assertTrue(ProviderLanguageProfiles.excluded("yts", SearchLanguageFilter.OnlyLatino))
        assertTrue(ProviderLanguageProfiles.excluded("internetarchive", SearchLanguageFilter.SpanishAll))
        assertFalse(ProviderLanguageProfiles.excluded("yts", SearchLanguageFilter.AllLanguages))
        assertFalse(ProviderLanguageProfiles.excluded("solidtorrents", SearchLanguageFilter.OnlyLatino))
    }
}
