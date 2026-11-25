package org.cinito.online.ui.explore

import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchSortOrder
import org.cinito.online.search.core.AutoPickMiss
import org.cinito.online.search.core.SearchEmptyReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DetailMessagesTest {

    @Test fun autoPickMissHasSpanishMessagePerReason() {
        assertEquals("Aún no hay fuentes", autoPickMissMessage(AutoPickMiss.NoResults))
        assertEquals("Ninguna fuente coincide con el título", autoPickMissMessage(AutoPickMiss.NotRelevantToTitle))
        assertEquals("No hay fuentes para este episodio", autoPickMissMessage(AutoPickMiss.EpisodeMismatch))
        assertEquals("No hay fuentes en latino para esta búsqueda", autoPickMissMessage(AutoPickMiss.NoLatinoSource))
        assertEquals("Solo hay fuentes sin datos de vida", autoPickMissMessage(AutoPickMiss.OnlyDead))
        assertEquals("Solo hay copias de cine (CAM)", autoPickMissMessage(AutoPickMiss.OnlyCam))
    }

    @Test fun emptyMessageNeverNamesLanguageFilter() {
        SearchEmptyReason.entries.forEach { reason ->
            assertFalse(emptySourcesMessage(reason).contains("Latino primero"))
        }
        assertFalse(emptySourcesMessage(null).contains("Latino primero"))
    }

    @Test fun nullEmptyReasonFallsBackToNoSourcesYet() {
        assertEquals("Aún no hay fuentes", emptySourcesMessage(null))
    }

    @Test fun languageGroupingHintOnlyForPrioritizeLatinoWithNonDefaultSort() {
        assertEquals(
            "Agrupado por idioma; orden dentro de cada grupo",
            languageGroupingHint(SearchLanguageFilter.PrioritizeLatino, SearchSortOrder.SeedersDesc),
        )
        assertNull(languageGroupingHint(SearchLanguageFilter.PrioritizeLatino, SearchSortOrder.BestPlayability))
        assertNull(languageGroupingHint(SearchLanguageFilter.AllLanguages, SearchSortOrder.SeedersDesc))
        assertNull(languageGroupingHint(SearchLanguageFilter.OnlyLatino, SearchSortOrder.SizeDesc))
    }

    @Test fun pendingReorderLabelPluralizesNewResults() {
        assertEquals("Aplicar reorden", pendingReorderLabel(0))
        assertEquals("1 nuevo · Aplicar reorden", pendingReorderLabel(1))
        assertEquals("7 nuevos · Aplicar reorden", pendingReorderLabel(7))
    }
}
