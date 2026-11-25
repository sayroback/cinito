package org.cinito.online.search.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.search.PlayabilityAssessment
import org.cinito.online.search.PlayabilityContext
import org.cinito.online.search.PlayabilityVerdict
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchSortOrder
import org.cinito.online.search.TorrentSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Arnés de evaluación del corpus de búsqueda. Offline: sin red, sin probe, sin scrape.
 *
 * Flujo: search-corpus/{dev,holdout}/qNN.json -> SearchUtils.makeResult -> SearchRanker.evaluate (por filtro,
 * BestPlayability) y AutoPick.pick -> métricas M1..M12 y P2 -> build/reports/search-eval/report.json + tabla en consola.
 * Las etiquetas de idioma/vida/CAM/pack vienen de labels/gold/{dev,holdout}/qNN.json; el holdout se lee en tiempo
 * de ejecución y el informe contiene solo agregados (sin listar candidatos).
 *
 * Gates (fallan la build si no se cumplen): M3=0, M4=0, M6=0, M7=0, M12=0, P2=1,0. Solo se aplican si hay gold;
 * sin gold el test queda skipped (Assume) pero el informe se escribe igual. Resto: solo se reportan.
 *
 * Interpretaciones:
 * - M3 cuenta cualquier gold distinto de Latino o SpanishGeneric dentro de OnlyLatino (§8.1).
 * - M8: pares adyacentes del mismo grupo (ambos vivos o ambos Dead); respetado si tier(prev) <= tier(next).
 * - M9: solo con season y episode pedidos. Acierto si AutoPick.matchesEpisode, o gold.isSeasonPack con temporada pedida.
 * - P2: referencia = primer resultado no Dead y no CAM de SearchRanker.evaluate sobre el mismo pool S/E que AutoPick.
 * - M7: pares adyacentes contra la clave de SearchRanker.sort, para cada filtro x orden (clave en orderKey).
 *   M5, M6, M8, M9, M1-M4, M12 y P2 usan BestPlayability.
 * - Limitación: mide SearchRanker (núcleo). SearchService.evaluatePlayabilityAndSort, que usan hoy las pantallas,
 *   tiene filtros propios no medidos aquí.
 *
 * Regenerar el informe:
 *   ./gradlew testDebugUnitTest --tests "org.cinito.online.search.core.SearchCorpusEvaluationTest"
 *   Salida: app/build/reports/search-eval/report.json (y tabla en la salida del test).
 */
class SearchCorpusEvaluationTest {

    @Test fun evaluateCorpusWriteReportAndGate() {
        val evalQueries = CorpusSplit.values().flatMap { loadEvalQueries(it) }
        val tally = Tally()
        File(MISSES_PATH).apply {
            parentFile.mkdirs()
            writeText("metrica\tsplit\tquery\tfiltro\tcid\tetiqueta_clasif\tgold\ttitulo\n")
        }
        File(M9_MISSES_PATH).apply {
            parentFile.mkdirs()
            writeText("split\tquery\tfiltro\tcid\ttitulo\tparsedS\tparsedE\tparsedPack\tgoldAudio\tgoldS\tgoldE\tgoldPack\n")
        }
        evalQueries.forEach { evaluateQuery(it, tally) }

        val report = buildReport(evalQueries, tally)
        val reportFile = File(REPORT_PATH)
        reportFile.parentFile.mkdirs()
        reportFile.writeText(report.pretty() + "\n")
        printTable(tally)
        println("informe: ${reportFile.absolutePath}")

        val goldQueries = evalQueries.count { it.hasGold }
        assumeTrue("sin gold en labels/gold: gates omitidos, informe escrito", goldQueries > 0)

        assertZero(tally, "M3")
        assertZero(tally, "M4")
        assertZero(tally, "M6")
        assertZero(tally, "M7")
        assertZero(tally, "M12")
        val (pNum, pDen) = tally.sum("P2")
        assertEquals("P2 paridad AutoPick = primer vivo de SearchRanker ($pNum/$pDen)", pDen, pNum)
    }

    // ---- Carga -------------------------------------------------------------------------------------------

    private fun loadEvalQueries(split: CorpusSplit): List<EvalQuery> {
        val gold = CorpusFixtures.loadLabels("gold", split)
        return CorpusFixtures.loadQueries(split).map { query ->
            val labels = gold[query.queryId]
            EvalQuery(
                split = split,
                query = query,
                candidates = query.candidates.map { c ->
                    EvalCandidate(cid = c.cid, result = c.toResult(query), gold = labels?.get(c.cid))
                },
                hasGold = labels != null,
            )
        }
    }

    // ---- Métricas por consulta ---------------------------------------------------------------------------

    private fun evaluateQuery(eq: EvalQuery, tally: Tally) {
        val split = eq.split.dir
        val season = eq.query.season
        val episode = eq.query.episode

        for (filter in SearchLanguageFilter.values()) {
            val f = filter.name

            // M7: violaciones de la clave de orden entre pares adyacentes, para cada orden (gate 0).
            for (sortOrder in SearchSortOrder.values()) {
                val (ordered, orderedAssessments) = SearchRanker.evaluate(
                    results = eq.results,
                    sortOrder = sortOrder,
                    languageFilter = filter,
                    playabilityContext = eq.context,
                )
                for (i in 1 until ordered.size) {
                    val prev = ordered[i - 1]
                    val next = ordered[i]
                    val violated = compareKeys(
                        orderKey(sortOrder, filter, prev, orderedAssessments[prev.id]),
                        orderKey(sortOrder, filter, next, orderedAssessments[next.id]),
                    ) > 0
                    tally.add("M7", split, "$f/${sortOrder.name}", bit(violated), 1L)
                }
            }

            val (ranked, assessments) = SearchRanker.evaluate(
                results = eq.results,
                sortOrder = SearchSortOrder.BestPlayability,
                languageFilter = filter,
                playabilityContext = eq.context,
            )

            // M5: primer resultado con veredicto Optimal o Good (report-only).
            ranked.firstOrNull()?.let { top ->
                val verdict = assessments[top.id]?.verdict
                tally.add("M5", split, f, bit(verdict == PlayabilityVerdict.Optimal || verdict == PlayabilityVerdict.Good), 1L)
            }

            // M6 (gate 0): inversión = gold isAlive=false en el top-5 con un vivo por debajo en la misma lista.
            // Un muerto en el top-5 sin vivos disponibles no es inversión: el pool filtrado no ofrece alternativa.
            // M6raw (report-only) cuenta todos los muertos del top-5 y muestra la escasez de oferta.
            val lastLive = ranked.indexOfLast { eq.byId[it.id]?.gold?.isAlive == true }
            ranked.take(TOP_N).forEachIndexed { i, r ->
                val gold = eq.byId[r.id]?.gold ?: return@forEachIndexed
                tally.add("M6", split, f, bit(!gold.isAlive && lastLive > i), 1L)
                tally.add("M6raw", split, f, bit(!gold.isAlive), 1L)
            }

            // M8: tiers respetados en pares adyacentes del mismo grupo vivo/muerto (PrioritizeLatino; report-only).
            if (filter == SearchLanguageFilter.PrioritizeLatino) {
                for (i in 1 until ranked.size) {
                    val prev = ranked[i - 1]
                    val next = ranked[i]
                    if (isDead(prev, assessments) != isDead(next, assessments)) continue
                    val respected = LanguageRules.tier(prev.languageTag) <= LanguageRules.tier(next.languageTag)
                    tally.add("M8", split, f, bit(respected), 1L)
                }
            }

            // M9: precisión de episodio en top-5 cuando se piden temporada y episodio (report-only).
            if (season != null && episode != null) {
                ranked.take(TOP_N).forEach { r ->
                    val gold = eq.byId[r.id]?.gold
                    val episodeOk = AutoPick.matchesEpisode(r.parsed, season, episode)
                    val packOk = gold != null && gold.isSeasonPack && (gold.season ?: r.parsed.season) == season
                    tally.add("M9", split, f, bit(episodeOk || packOk), 1L)
                    if (!(episodeOk || packOk)) {
                        File(M9_MISSES_PATH).appendText(
                            listOf(
                                split, eq.query.queryId, f, eq.byId[r.id]?.cid.orEmpty(), r.title,
                                r.parsed.season, r.parsed.episode, r.parsed.isSeasonPack,
                                gold?.audioLanguage, gold?.season, gold?.episode, gold?.isSeasonPack,
                            ).joinToString("\t") + "\n",
                        )
                    }
                }
            }

            // M1, M2, M3 (OnlyLatino) y M4 (SpanishAll): gold de idioma.
            when (filter) {
                SearchLanguageFilter.OnlyLatino -> {
                    // Aceptado por OnlyLatino (§8.1): Latino o SpanishGeneric.
                    val accepted = { tag: AudioLanguageTag -> tag == AudioLanguageTag.Latino || tag == AudioLanguageTag.SpanishGeneric }
                    ranked.forEach { r ->
                        val tag = eq.byId[r.id]?.goldTag ?: return@forEach
                        tally.add("M1", split, f, bit(accepted(tag)), 1L)
                        tally.add("M3", split, f, bit(!accepted(tag)), 1L)
                        if (!accepted(tag)) dumpMiss("M3", split, f, eq, r, tag)
                    }
                    val visible = ranked.mapTo(HashSet()) { it.id }
                    eq.candidates.filter { it.goldTag?.let(accepted) == true }.forEach { c ->
                        tally.add("M2", split, f, bit(c.result.id in visible), 1L)
                    }
                }
                SearchLanguageFilter.SpanishAll -> ranked.forEach { r ->
                    val tag = eq.byId[r.id]?.goldTag ?: return@forEach
                    tally.add("M4", split, f, bit(tag == AudioLanguageTag.SubSpanish), 1L)
                    if (tag == AudioLanguageTag.SubSpanish) dumpMiss("M4", split, f, eq, r, tag)
                }
                else -> Unit
            }

            // M12 (gate 0) y P2 (gate 1,0): auto-selección.
            val pick = AutoPick.pick(
                results = eq.results,
                languageFilter = filter,
                playabilityContext = eq.context,
                requestedSeason = season,
                requestedEpisode = episode,
            )
            val picked = pick as? AutoPickOutcome.Picked
            tally.add("M12", split, f, bit(picked?.verdict == PlayabilityVerdict.Dead), 1L)
            tally.add("P2", split, f, bit(picked?.result?.id == referenceFirstLive(eq, filter)?.id), 1L)
        }
    }

    /** Primer resultado vivo y no CAM de SearchRanker sobre el mismo pool S/E que usa AutoPick. */
    private fun referenceFirstLive(eq: EvalQuery, filter: SearchLanguageFilter): TorrentSearchResult? {
        val season = eq.query.season
        val episode = eq.query.episode
        val pool = if (season == null) {
            eq.results
        } else {
            eq.results.filter { AutoPick.matchesEpisode(it.parsed, season, episode) }
        }
        if (pool.isEmpty()) return null
        val (ranked, assessments) = SearchRanker.evaluate(
            results = pool,
            sortOrder = SearchSortOrder.BestPlayability,
            languageFilter = filter,
            playabilityContext = eq.context,
        )
        return ranked.firstOrNull { assessments[it.id]?.verdict != PlayabilityVerdict.Dead && !ReleaseFlags.isCam(it.title) }
    }

    /**
     * Clave de orden que replica SearchRanker.sort / sortBy para cada SearchSortOrder. Menor = primero.
     * Con PrioritizeLatino se antepone el tier (sort() agrupa por tier y ordena dentro del grupo).
     */
    private fun orderKey(
        sortOrder: SearchSortOrder,
        filter: SearchLanguageFilter,
        r: TorrentSearchResult,
        a: PlayabilityAssessment?,
    ): List<Any> {
        val size = r.sizeBytes?.takeIf { it > 0L }
        val eff = (a?.effectiveSeeders ?: r.seeders).toLong()
        val upload = r.uploadDateEpochSec ?: 0L
        val bps = a?.probe?.measuredDownloadBps ?: 0L
        val base: List<Any> = when (sortOrder) {
            SearchSortOrder.BestPlayability -> {
                val dead = bit(a?.verdict == PlayabilityVerdict.Dead)
                val unverified = bit(bps <= 0L)
                val score = (a?.score ?: 0).toLong()
                if (filter == SearchLanguageFilter.PrioritizeLatino || filter == SearchLanguageFilter.OnlyLatino) {
                    listOf(dead, LanguageRules.rank(r).toLong(), unverified, -score, -bps, -eff)
                } else {
                    listOf(dead, unverified, -score, -bps, -eff, -upload)
                }
            }
            SearchSortOrder.SeedersDesc -> listOf(-eff, -r.peers.toLong(), -upload)
            SearchSortOrder.NewestDesc -> listOf(-upload, -eff)
            SearchSortOrder.SizeDesc -> listOf(-(size ?: -1L), -eff)
            SearchSortOrder.SizeAsc -> listOf(size ?: Long.MAX_VALUE, -eff)
            SearchSortOrder.TitleAsc -> listOf(r.title.lowercase(Locale.ROOT))
        }
        return if ((filter == SearchLanguageFilter.PrioritizeLatino || filter == SearchLanguageFilter.OnlyLatino) &&
            sortOrder != SearchSortOrder.BestPlayability
        ) {
            listOf<Any>(LanguageRules.rank(r).toLong()) + base
        } else {
            base
        }
    }

    private fun compareKeys(x: List<Any>, y: List<Any>): Int {
        for (i in x.indices) {
            val c = when (val left = x[i]) {
                is Long -> left.compareTo(y[i] as Long)
                is String -> left.compareTo(y[i] as String)
                else -> error("tipo de clave de orden no soportado: ${left::class}")
            }
            if (c != 0) return c
        }
        return 0
    }

    private fun isDead(r: TorrentSearchResult, assessments: Map<String, PlayabilityAssessment>): Boolean =
        assessments[r.id]?.verdict == PlayabilityVerdict.Dead

    private fun bit(condition: Boolean): Long = if (condition) 1L else 0L

    // ---- Agregados y acuerdo entre anotadores -----------------------------------------------------------

    private fun assertZero(tally: Tally, id: String) {
        val (num, den) = tally.sum(id)
        assertEquals("$id: se esperaba 0, obtenido $num de $den", 0L, num)
    }

    private fun buildReport(evalQueries: List<EvalQuery>, tally: Tally): JsonObject = buildJsonObject {
        put("generado", "SearchCorpusEvaluationTest")
        put("nota", "Solo agregados. Sin listado de candidatos (holdout ciego).")
        put("dataset", buildJsonObject {
            for (split in CorpusSplit.values()) {
                put(split.dir, datasetJson(evalQueries.filter { it.split == split }))
            }
        })
        put("metricas", buildJsonArray {
            METRICS.forEach { add(metricJson(it, tally)) }
        })
        put("acuerdo", buildJsonObject {
            for (split in CorpusSplit.values()) put(split.dir, agreementJson(split))
        })
    }

    private fun datasetJson(queries: List<EvalQuery>): JsonObject = buildJsonObject {
        put("queries", queries.size)
        put("queriesConGold", queries.count { it.hasGold })
        put("queriesSinGold", queries.count { !it.hasGold })
        put("candidatos", queries.sumOf { it.candidates.size })
        put("candidatosEtiquetados", queries.sumOf { q -> q.candidates.count { it.gold != null } })
        put("idsDuplicados", queries.sumOf { q -> q.candidates.size - q.byId.size })
    }

    private fun metricJson(spec: MetricSpec, tally: Tally): JsonObject {
        val (num, den) = tally.sum(spec.id)
        return buildJsonObject {
            put("id", spec.id)
            put("nombre", spec.name)
            put("referencia", spec.reference)
            put("gate", spec.gate)
            put("valor", ratio(num, den))
            put("numerador", num)
            put("denominador", den)
            put("porSplit", buildJsonObject {
                for (s in tally.splitsOf(spec.id)) put(s, cellJson(tally.sum(spec.id, split = s)))
            })
            put("porFiltro", buildJsonObject {
                for (f in tally.filtersOf(spec.id)) put(f, cellJson(tally.sum(spec.id, filter = f)))
            })
        }
    }

    private fun cellJson(pair: Pair<Long, Long>): JsonObject {
        val (num, den) = pair
        return buildJsonObject {
            put("numerador", num)
            put("denominador", den)
            put("valor", ratio(num, den))
        }
    }

    /** Cohen kappa sobre audioLanguage entre labeler1 y labeler2. Se omite si falta cualquiera de los dos. */
    private fun agreementJson(split: CorpusSplit): JsonObject {
        val first = CorpusFixtures.loadLabels("labeler1", split)
        val second = CorpusFixtures.loadLabels("labeler2", split)
        if (first.isEmpty() || second.isEmpty()) {
            return buildJsonObject { put("omitido", "faltan labels/labeler1 o labeler2 para ${split.dir}") }
        }
        val pairs = first.flatMap { (queryId, labels1) ->
            val labels2 = second[queryId].orEmpty()
            labels1.mapNotNull { (cid, a) -> labels2[cid]?.let { a.audioLanguage to it.audioLanguage } }
        }
        if (pairs.isEmpty()) {
            return buildJsonObject { put("omitido", "ningún candidato etiquetado por ambos anotadores") }
        }
        val n = pairs.size.toDouble()
        val observed = pairs.count { it.first == it.second } / n
        val categories = pairs.flatMapTo(HashSet()) { listOf(it.first, it.second) }
        val chance = categories.sumOf { c ->
            (pairs.count { it.first == c } / n) * (pairs.count { it.second == c } / n)
        }
        val kappa: Double? = if (chance >= 1.0) {
            if (observed == 1.0) 1.0 else null
        } else {
            (observed - chance) / (1.0 - chance)
        }
        return buildJsonObject {
            put("n", pairs.size)
            put("acuerdoObservado", observed)
            put("acuerdoAzar", chance)
            put("kappa", kappa)
        }
    }

    private fun printTable(tally: Tally) {
        println(String.format(Locale.ROOT, "%-5s %-26s %12s %8s  %s", "ID", "ámbito", "num/den", "valor", "referencia"))
        for (spec in METRICS) {
            val (num, den) = tally.sum(spec.id)
            println(row(spec.id, "TOTAL", num, den, spec.reference))
            for (s in tally.splitsOf(spec.id)) {
                val (n, d) = tally.sum(spec.id, split = s)
                println(row("", "split $s", n, d, ""))
            }
            for (f in tally.filtersOf(spec.id)) {
                val (n, d) = tally.sum(spec.id, filter = f)
                println(row("", "filtro $f", n, d, ""))
            }
        }
    }

    private fun row(id: String, scope: String, num: Long, den: Long, reference: String): String {
        val value = ratio(num, den)?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "-"
        return String.format(Locale.ROOT, "%-5s %-26s %12s %8s  %s", id, scope, "$num/$den", value, reference)
    }

    private fun ratio(num: Long, den: Long): Double? = if (den == 0L) null else num.toDouble() / den

    /** Diagnóstico report-only: cada fallo de M3/M4 con etiqueta del clasificador y gold. */
    private fun dumpMiss(metric: String, split: String, filter: String, eq: EvalQuery, r: TorrentSearchResult, gold: AudioLanguageTag?) {
        File(MISSES_PATH).appendText(
            listOf(metric, split, eq.query.queryId, filter, eq.byId[r.id]?.cid.orEmpty(), r.languageTag.name, gold?.name, r.title)
                .joinToString("\t") + "\n",
        )
    }

    private companion object {
        const val TOP_N = 5
        const val REPORT_PATH = "build/reports/search-eval/report.json"
        /** Diagnóstico report-only: cada fallo de M9 en top-5 (no altera métricas ni gates). */
        const val M9_MISSES_PATH = "build/reports/search-eval/m9-misses.tsv"
        /** Diagnóstico report-only de fallos de M3/M4 (clasificador vs gold). */
        const val MISSES_PATH = "build/reports/search-eval/idioma-misses.tsv"

        val METRICS = listOf(
            MetricSpec("M1", "Pureza (OnlyLatino): gold Latino o SpanishGeneric", "referencia plan >= 0,95", gate = false),
            MetricSpec("M2", "Recall: gold Latino o SpanishGeneric presentes en OnlyLatino", "referencia plan >= 0,80", gate = false),
            MetricSpec("M3", "Contaminación OnlyLatino: gold distinto de Latino o SpanishGeneric", "0 (gate)", gate = true),
            MetricSpec("M4", "Fuga de subtítulos: SubtitleOnly en SpanishAll", "0 (gate)", gate = true),
            MetricSpec("M5", "P@1 reproducible: 1º con Optimal o Good", "referencia plan >= 0,80", gate = false),
            MetricSpec("M6", "Inversión: muerto en top-5 con vivo por debajo (gold isAlive=false)", "0 (gate)", gate = true),
            MetricSpec("M6raw", "Muertos en top-5 BestPlayability, incluye pools sin vivos", "referencia (report-only)", gate = false),
            MetricSpec("M7", "Violaciones de orden en pares adyacentes", "0 (gate)", gate = true),
            MetricSpec("M8", "Pares de tier respetados (PrioritizeLatino)", "1,0 (objetivo, no gate)", gate = false),
            MetricSpec("M9", "Precisión de episodio en top-5 (S/E pedidos)", "referencia plan >= 0,90", gate = false),
            MetricSpec("M12", "Fallback silencioso: AutoPick Picked con Dead", "0 (gate)", gate = true),
            MetricSpec("P2", "Paridad AutoPick = primer vivo de SearchRanker", "1,0 (gate)", gate = true),
        )
    }
}

private data class MetricSpec(val id: String, val name: String, val reference: String, val gate: Boolean)

/** Serialización legible (JsonElementSerializer es interno en kotlinx 1.8.1). */
private fun JsonElement.pretty(indent: String = ""): String {
    val inner = "$indent  "
    return when (this) {
        is JsonObject -> if (isEmpty()) "{}" else entries.joinToString(",\n", "{\n", "\n$indent}") {
            "$inner${JsonPrimitive(it.key)}: ${it.value.pretty(inner)}"
        }
        is JsonArray -> if (isEmpty()) "[]" else joinToString(",\n", "[\n", "\n$indent]") {
            "$inner${it.pretty(inner)}"
        }
        else -> toString()
    }
}

/** Candidato evaluado: resultado normalizado y su etiqueta de gold (null si no hay). */
private class EvalCandidate(val cid: String, val result: TorrentSearchResult, val gold: GoldLabel?) {
    val goldTag: AudioLanguageTag? = gold?.let { toGoldTag(it.audioLanguage) }
}

private class EvalQuery(
    val split: CorpusSplit,
    val query: CorpusQuery,
    val candidates: List<EvalCandidate>,
    val hasGold: Boolean,
) {
    val results: List<TorrentSearchResult> = candidates.map { it.result }
    val byId: Map<String, EvalCandidate> = candidates.associateBy { it.result.id }
    val context = PlayabilityContext(requestedSeason = query.season, requestedEpisode = query.episode)
}

/** Mapeo de etiqueta de gold a AudioLanguageTag. SubtitleOnly = SubSpanish. Desconocida = error. */
private fun toGoldTag(raw: String): AudioLanguageTag =
    if (raw == "SubtitleOnly") {
        AudioLanguageTag.SubSpanish
    } else {
        AudioLanguageTag.values().firstOrNull { it.name == raw }
            ?: error("audioLanguage de gold desconocido: '$raw'")
    }

/** Acumula numerador/denominador por (métrica, split, filtro). Sumas se derivan de aquí. */
private class Tally {
    private data class Cell(val metric: String, val split: String, val filter: String)

    private val cells = LinkedHashMap<Cell, LongArray>()

    fun add(metric: String, split: String, filter: String, numerator: Long, denominator: Long) {
        val cell = cells.getOrPut(Cell(metric, split, filter)) { LongArray(2) }
        cell[0] += numerator
        cell[1] += denominator
    }

    fun sum(metric: String, split: String? = null, filter: String? = null): Pair<Long, Long> {
        var num = 0L
        var den = 0L
        for ((cell, values) in cells) {
            if (cell.metric == metric &&
                (split == null || cell.split == split) &&
                (filter == null || cell.filter == filter)
            ) {
                num += values[0]
                den += values[1]
            }
        }
        return num to den
    }

    fun splitsOf(metric: String): List<String> = cells.keys.filter { it.metric == metric }.map { it.split }.distinct()

    fun filtersOf(metric: String): List<String> = cells.keys.filter { it.metric == metric }.map { it.filter }.distinct()
}
