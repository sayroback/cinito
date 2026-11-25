package org.cinito.online.search.core

import org.cinito.online.search.PlayabilityAssessment
import org.cinito.online.search.PlayabilityContext
import org.cinito.online.search.PlayabilityScorer
import org.cinito.online.search.PlayabilityVerdict
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchSortOrder
import org.cinito.online.search.SwarmProbeResult
import org.cinito.online.search.TorrentSearchResult
import org.cinito.online.search.TrackerSwarmStats
import java.util.Locale

/**
 * Filtro + evaluación + orden. Función pura: misma entrada, misma salida.
 *
 * Reglas de orden:
 * - Con [SearchLanguageFilter.PrioritizeLatino] y [SearchLanguageFilter.OnlyLatino] la lista se agrupa por
 *   [LanguageRules.rank] (Latino confirmado por probe primero); dentro de cada grupo se aplica el orden elegido. Con [SearchSortOrder.BestPlayability],
 *   los `Dead` van al final antes de agrupar y el desempate es verificado > score > bps > fuentes.
 * - Con otros filtros el orden elegido es la clave única.
 * - "Más seeders" y tamaño usan fuentes efectivas (scrape/probe si existen, si no el dato del proveedor).
 */
object SearchRanker {

    fun evaluate(
        results: List<TorrentSearchResult>,
        sortOrder: SearchSortOrder,
        languageFilter: SearchLanguageFilter,
        playabilityContext: PlayabilityContext = PlayabilityContext(),
        scrapeStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
        probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
    ): Pair<List<TorrentSearchResult>, Map<String, PlayabilityAssessment>> {
        val withAudio = results.map { r ->
            LanguageRules.withVerifiedAudio(r, r.normalizedInfoHash?.let(probeResultsByHash::get))
        }
        val accepted = withAudio.filter { LanguageRules.accepts(languageFilter, it.languageTag) }
        val assessments = HashMap<String, PlayabilityAssessment>(accepted.size)
        for (item in accepted) {
            val hash = item.normalizedInfoHash
            assessments[item.id] = PlayabilityScorer.evaluate(
                result = item,
                context = playabilityContext,
                scrape = hash?.let(scrapeStatsByHash::get),
                probe = hash?.let(probeResultsByHash::get),
            )
        }
        return sort(accepted, sortOrder, languageFilter, assessments) to assessments
    }

    fun sort(
        results: List<TorrentSearchResult>,
        sortOrder: SearchSortOrder,
        languageFilter: SearchLanguageFilter,
        assessments: Map<String, PlayabilityAssessment> = emptyMap(),
    ): List<TorrentSearchResult> {
        if (languageFilter != SearchLanguageFilter.PrioritizeLatino && languageFilter != SearchLanguageFilter.OnlyLatino) {
            return sortBy(results, sortOrder, assessments)
        }
        if (sortOrder == SearchSortOrder.BestPlayability) {
            return results.sortedWith(
                compareBy<TorrentSearchResult> { assessments[it.id]?.verdict == PlayabilityVerdict.Dead }
                    .thenBy { LanguageRules.rank(it) }
                    .thenBy { !hasVerifiedFlow(assessments[it.id]) }
                    .thenByDescending { assessments[it.id]?.score ?: 0 }
                    .thenByDescending { assessments[it.id]?.probe?.measuredDownloadBps ?: 0L }
                    .thenByDescending { assessments[it.id]?.effectiveSeeders ?: it.seeders },
            )
        }
        // Agrupa por idioma; dentro de cada grupo respeta el orden elegido (sortedBy es estable).
        return sortBy(results, sortOrder, assessments).sortedBy { LanguageRules.rank(it) }
    }

    fun sortBy(
        results: List<TorrentSearchResult>,
        sortOrder: SearchSortOrder,
        assessments: Map<String, PlayabilityAssessment> = emptyMap(),
    ): List<TorrentSearchResult> = when (sortOrder) {
        SearchSortOrder.BestPlayability -> results.sortedWith(
            compareBy<TorrentSearchResult> {
                (assessments[it.id] ?: PlayabilityScorer.evaluate(it)).verdict == PlayabilityVerdict.Dead
            }
                .thenBy { !hasVerifiedFlow(assessments[it.id]) }
                .thenByDescending { assessments[it.id]?.score ?: PlayabilityScorer.evaluate(it).score }
                .thenByDescending { assessments[it.id]?.probe?.measuredDownloadBps ?: 0L }
                .thenByDescending { assessments[it.id]?.effectiveSeeders ?: it.seeders }
                .thenByDescending { it.uploadDateEpochSec ?: 0L },
        )
        SearchSortOrder.SeedersDesc -> results.sortedWith(
            compareByDescending<TorrentSearchResult> { assessments[it.id]?.effectiveSeeders ?: it.seeders }
                .thenByDescending { it.peers }
                .thenByDescending { it.uploadDateEpochSec ?: 0L },
        )
        SearchSortOrder.NewestDesc -> results.sortedWith(
            compareByDescending<TorrentSearchResult> { it.uploadDateEpochSec ?: 0L }
                .thenByDescending { assessments[it.id]?.effectiveSeeders ?: it.seeders },
        )
        SearchSortOrder.SizeDesc -> results.sortedWith(
            compareByDescending<TorrentSearchResult> { it.sizeBytes?.takeIf { s -> s > 0L } ?: -1L }
                .thenByDescending { assessments[it.id]?.effectiveSeeders ?: it.seeders },
        )
        SearchSortOrder.SizeAsc -> results.sortedWith(
            compareBy<TorrentSearchResult> { it.sizeBytes?.takeIf { s -> s > 0L } ?: Long.MAX_VALUE }
                .thenByDescending { assessments[it.id]?.effectiveSeeders ?: it.seeders },
        )
        SearchSortOrder.TitleAsc -> results.sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    private fun hasVerifiedFlow(assessment: PlayabilityAssessment?): Boolean =
        (assessment?.probe?.measuredDownloadBps ?: 0L) > 0L
}
