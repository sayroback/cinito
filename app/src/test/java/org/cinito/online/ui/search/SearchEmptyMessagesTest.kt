package org.cinito.online.ui.search

import org.cinito.online.search.ProviderFailure
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.core.SearchEmptyReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEmptyMessagesTest {

    private fun message(
        reason: SearchEmptyReason,
        category: SearchCategory = SearchCategory.All,
        filter: SearchLanguageFilter = SearchLanguageFilter.PrioritizeLatino,
        failures: List<ProviderFailure> = emptyList(),
    ) = SearchEmptyMessages.forReason(
        reason = reason,
        query = "dune",
        category = category,
        languageFilter = filter,
        failures = failures,
    )

    @Test
    fun everyReasonHasTitle() {
        SearchEmptyReason.entries.forEach { reason ->
            assertTrue(reason.name, message(reason).title.isNotBlank())
        }
    }

    @Test
    fun languageReasonUsesFixedText() {
        assertEquals(
            SearchEmptyMessages.NO_PROVIDER_FOR_LANGUAGE,
            message(SearchEmptyReason.NoProviderForLanguage).title,
        )
    }

    @Test
    fun prioritizeLatinoIsNeverNamedAsFilter() {
        val title = message(SearchEmptyReason.NoHits).title
        assertFalse(title.contains("Latino primero"))
        assertEquals("Sin resultados para \"dune\".", title)
    }

    @Test
    fun restrictiveLanguageFilterIsNamed() {
        val title = message(
            SearchEmptyReason.NoHits,
            category = SearchCategory.Movies,
            filter = SearchLanguageFilter.OnlyLatino,
        ).title
        assertTrue(title.contains("Películas"))
        assertTrue(title.contains(SearchLanguageFilter.OnlyLatino.label))
    }

    @Test
    fun allProvidersFailedListsFailures() {
        val detail = message(
            SearchEmptyReason.AllProvidersFailed,
            failures = listOf(
                ProviderFailure("knaben", "Knaben", "timeout"),
                ProviderFailure("nyaa", "Nyaa", "HTTP 503"),
            ),
        ).detail
        assertTrue(detail.orEmpty().contains("Knaben"))
        assertTrue(detail.orEmpty().contains("Nyaa"))
    }

    @Test
    fun effectiveReasonDerivesFromFailuresWhenMissing() {
        assertEquals(
            SearchEmptyReason.AllProvidersFailed,
            SearchEmptyMessages.effectiveReason(null, totalProviders = 2, failureCount = 2),
        )
        assertEquals(
            SearchEmptyReason.NoHits,
            SearchEmptyMessages.effectiveReason(null, totalProviders = 2, failureCount = 1),
        )
        assertEquals(
            SearchEmptyReason.NoProviderEnabled,
            SearchEmptyMessages.effectiveReason(SearchEmptyReason.NoProviderEnabled, totalProviders = 0, failureCount = 0),
        )
    }
}
