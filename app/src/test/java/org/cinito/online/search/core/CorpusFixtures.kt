package org.cinito.online.search.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchUtils
import org.cinito.online.search.TorrentSearchResult
import java.io.File

/** Candidato tal como aparece en search-corpus/{dev,holdout}/qNN.json. Campos extra se ignoran. */
@Serializable
data class CorpusCandidate(
    val cid: String,
    val providerId: String,
    val providerName: String,
    val title: String,
    val description: String? = null,
    val sizeText: String? = null,
    val seeders: Int = 0,
    val peers: Int = 0,
    val magnetUri: String,
    val providerLanguageField: String? = null,
    val subtitleLanguageField: String? = null,
    val uploadDateEpochSec: Long? = null,
    val category: String? = null,
)

/** Consulta de fixture. Sin campos de etiqueta: las etiquetas viven en labels/. */
@Serializable
data class CorpusQuery(
    val source: String? = null,
    val queryId: String,
    val query: String,
    val category: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val year: Int? = null,
    val imdbId: String? = null,
    val alternateQuery: String? = null,
    val candidates: List<CorpusCandidate> = emptyList(),
)

/** Etiqueta por candidato. audioLanguage: Latino|Castellano|SpanishGeneric|SubtitleOnly|Unknown|Other. */
@Serializable
data class GoldLabel(
    val audioLanguage: String,
    val season: Int? = null,
    val episode: Int? = null,
    val isCam: Boolean = false,
    val isAlive: Boolean = true,
    val isSeasonPack: Boolean = false,
)

@Serializable
data class GoldFile(
    val queryId: String,
    val labels: Map<String, GoldLabel> = emptyMap(),
)

enum class CorpusSplit(val dir: String) {
    DEV("dev"),
    HOLDOUT("holdout"),
}

/**
 * Carga de fixtures y etiquetas en tiempo de ejecución. Sin estado: cada llamada lee disco.
 * Si el directorio no existe devuelve listas vacías (las fixtures se escriben en paralelo).
 */
object CorpusFixtures {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /** Busca [relative] desde user.dir hacia arriba (Gradle corre tests con cwd = módulo app). */
    fun repoFile(relative: String): File? =
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .take(5)
            .map { File(it, relative) }
            .firstOrNull { it.exists() }

    fun corpusRoot(): File? =
        repoFile("app/src/test/resources/search-corpus") ?: repoFile("src/test/resources/search-corpus")

    fun loadQueries(split: CorpusSplit): List<CorpusQuery> {
        val dir = File(corpusRoot() ?: return emptyList(), split.dir)
        return dir.jsonFiles().map { json.decodeFromString(CorpusQuery.serializer(), it.readText()) }
    }

    /** labels/<labeler>/<split>/qNN.json. labeler = "gold", "labeler1", "labeler2". Devuelve queryId -> cid -> etiqueta. */
    fun loadLabels(labeler: String, split: CorpusSplit): Map<String, Map<String, GoldLabel>> {
        val dir = File(corpusRoot() ?: return emptyMap(), "labels/$labeler/${split.dir}")
        return dir.jsonFiles()
            .map { json.decodeFromString(GoldFile.serializer(), it.readText()) }
            .associate { it.queryId to it.labels }
    }

    private fun File.jsonFiles(): List<File> =
        listFiles()?.filter { it.isFile && it.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
}

/** Candidato -> TorrentSearchResult vía SearchUtils.makeResult (mismos parámetros que el proveedor real). */
fun CorpusCandidate.toResult(query: CorpusQuery): TorrentSearchResult = SearchUtils.makeResult(
    providerId = providerId,
    providerName = providerName,
    title = title,
    magnetUri = magnetUri,
    sizeText = sizeText,
    seeders = seeders,
    peers = peers,
    uploadDateEpochSec = uploadDateEpochSec,
    category = parseCategory(category ?: query.category),
    description = description,
    providerLanguageField = providerLanguageField,
    subtitleLanguageField = subtitleLanguageField,
)

/** Acepta el nombre del enum o su etiqueta visible. Categoría desconocida = error explícito. */
fun parseCategory(raw: String?): SearchCategory {
    if (raw == null) return SearchCategory.All
    return SearchCategory.values().firstOrNull {
        it.name.equals(raw, ignoreCase = true) || it.label.equals(raw, ignoreCase = true)
    } ?: throw IllegalArgumentException("categoría de fixture desconocida: '$raw'")
}
