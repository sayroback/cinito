package org.cinito.online.search.core

import org.cinito.online.metadata.ParsedMediaTitle
import org.cinito.online.search.PlayabilityContext
import org.cinito.online.search.PlayabilityVerdict
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchSortOrder
import org.cinito.online.search.SwarmProbeResult
import org.cinito.online.search.TorrentSearchResult
import org.cinito.online.search.TrackerSwarmStats

/** Motivo explícito por el que la auto-selección no devuelve candidato. Nunca hay fallback silencioso. */
enum class AutoPickMiss {
    NoResults,
    NotRelevantToTitle,
    EpisodeMismatch,
    NoLatinoSource,
    OnlyDead,
    OnlyCam,
}

sealed interface AutoPickOutcome {
    data class Picked(
        val result: TorrentSearchResult,
        val verdict: PlayabilityVerdict,
    ) : AutoPickOutcome

    data class Missed(val reason: AutoPickMiss) : AutoPickOutcome
}

/**
 * Selección automática "Reproducir". Es el primer elemento de [SearchRanker] con los mismos
 * parámetros que la lista visible (paridad P2), más las exclusiones explícitas:
 * no relevante al título, S/E distinto, muerto, CAM.
 */
object AutoPick {

    /**
     * [sortOrder] es el orden elegido en la lista visible: el candidato es el primero de esa lista
     * tras excluir muertos, CAM y no relevantes (paridad P2). Por defecto, BestPlayability.
     */
    fun pick(
        results: List<TorrentSearchResult>,
        languageFilter: SearchLanguageFilter,
        sortOrder: SearchSortOrder = SearchSortOrder.BestPlayability,
        playabilityContext: PlayabilityContext = PlayabilityContext(),
        scrapeStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
        probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
        isRelevant: (TorrentSearchResult) -> Boolean = { true },
        requestedSeason: Int? = null,
        requestedEpisode: Int? = null,
    ): AutoPickOutcome {
        if (results.isEmpty()) return AutoPickOutcome.Missed(AutoPickMiss.NoResults)

        val relevant = results.filter(isRelevant)
        if (relevant.isEmpty()) return AutoPickOutcome.Missed(AutoPickMiss.NotRelevantToTitle)

        val pool = if (requestedSeason == null) {
            relevant
        } else {
            relevant.filter { matchesEpisode(it.parsed, requestedSeason, requestedEpisode) }
                .ifEmpty { return AutoPickOutcome.Missed(AutoPickMiss.EpisodeMismatch) }
        }

        val (ranked, assessments) = SearchRanker.evaluate(
            results = pool,
            sortOrder = sortOrder,
            languageFilter = languageFilter,
            playabilityContext = playabilityContext,
            scrapeStatsByHash = scrapeStatsByHash,
            probeResultsByHash = probeResultsByHash,
        )
        if (ranked.isEmpty()) {
            val reason = if (languageFilter == SearchLanguageFilter.OnlyLatino) {
                AutoPickMiss.NoLatinoSource
            } else {
                AutoPickMiss.NoResults
            }
            return AutoPickOutcome.Missed(reason)
        }

        val live = ranked.filter { assessments[it.id]?.verdict != PlayabilityVerdict.Dead }
        if (live.isEmpty()) return AutoPickOutcome.Missed(AutoPickMiss.OnlyDead)

        val clean = live.filterNot { ReleaseFlags.isCam(it.title) }
        if (clean.isEmpty()) return AutoPickOutcome.Missed(AutoPickMiss.OnlyCam)

        val first = clean.first()
        return AutoPickOutcome.Picked(
            result = first,
            verdict = assessments[first.id]?.verdict ?: PlayabilityVerdict.Risky,
        )
    }

    /**
     * Pedido de episodio: solo el episodio exacto (un pack no se reproduce como episodio).
     * Sin temporada en el título se acepta el número exacto (numeración absoluta, anime).
     * Pedido solo de temporada (episode == null): cualquier release de esa temporada.
     */
    internal fun matchesEpisode(parsed: ParsedMediaTitle, season: Int, episode: Int?): Boolean {
        if (episode == null) return parsed.season == season
        if (parsed.isSeasonPack) return false
        if (parsed.episode != episode) return false
        return parsed.season == season || parsed.season == null
    }
}
