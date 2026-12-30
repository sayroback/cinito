package org.cinito.online.search.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchUtils
import org.cinito.online.search.TorrentSearchResult
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Contrato del Candidate normalizado (docs/contracts/candidate.schema.json).
 *
 * (a) Validador estructural mínimo: required, type, enum, minimum, maximum, pattern, minLength, properties.
 *     Una palabra clave no soportada por el validador FALLA: así el schema no puede volverse vacuo en silencio.
 * (b) Cada candidato de search-corpus/{dev,holdout} pasa por SearchUtils.makeResult, se serializa y se valida.
 *     Sin fixtures el caso se marca como skipped (Assume).
 * (c) Negativos: sin providerId y con valores fuera de rango deben fallar.
 *
 * Regenerar: ./gradlew testDebugUnitTest --tests "org.cinito.online.search.core.CandidateContractTest"
 */
class CandidateContractTest {

    @Test fun validatorRefusesSchemaKeywordsItDoesNotImplement() {
        val schema = Json.parseToJsonElement("""{"type":"string","format":"uri"}""").jsonObject
        val errors = MiniSchemaValidator.validate(schema, JsonPrimitive("x"))
        assertTrue("format debe rechazarse, errores=$errors", errors.any { "format" in it })
    }

    @Test fun canonicalMakeResultOutputPassesSchema() {
        val errors = CandidateContract.errorsOf(sampleResult().toCandidateJson())
        assertTrue("salida canónica debe cumplir el schema: $errors", errors.isEmpty())
    }

    @Test fun candidateWithoutProviderIdFailsAndOtherBreakagesToo() {
        val valid = sampleResult().toCandidateJson()
        assertTrue("base válida", CandidateContract.errorsOf(valid).isEmpty())

        val withoutProvider = JsonObject(valid - "providerId")
        val providerErrors = CandidateContract.errorsOf(withoutProvider)
        assertTrue("sin providerId debe fallar: $providerErrors", providerErrors.any { "providerId" in it })

        val breakages = mapOf<String, JsonElement>(
            "languageTag" to JsonPrimitive("Spanish"),
            "languageConfidence" to JsonPrimitive(1.5),
            "infoHash" to JsonPrimitive("xyz"),
            "seeders" to JsonPrimitive(-1),
            "category" to JsonPrimitive("Porno"),
        )
        for ((key, bad) in breakages) {
            val errors = CandidateContract.errorsOf(JsonObject(valid + (key to bad)))
            assertTrue("$key inválido debe fallar: $errors", errors.any { key in it })
        }
    }

    @Test fun everyCorpusCandidateMatchesSchema() {
        val queries = CorpusSplit.values().flatMap { split ->
            CorpusFixtures.loadQueries(split).map { split to it }
        }
        assumeTrue("sin fixtures de corpus todavía", queries.any { it.second.candidates.isNotEmpty() })

        val failures = mutableListOf<String>()
        var checked = 0
        for ((split, query) in queries) {
            for (candidate in query.candidates) {
                checked++
                val errors = CandidateContract.errorsOf(candidate.toResult(query).toCandidateJson())
                if (errors.isNotEmpty()) {
                    failures += "${split.dir}/${query.queryId}/${candidate.cid}: ${errors.first()}"
                }
            }
        }
        assertTrue(
            "candidatos fuera de contrato ($checked revisados, ${failures.size} fallos):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
        assertTrue("no se revisó ningún candidato", checked > 0)
    }

    private fun sampleResult(): TorrentSearchResult = SearchUtils.makeResult(
        providerId = "p",
        providerName = "Proveedor",
        title = "Movie.2024.1080p.WEB-DL",
        magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
        sizeText = "2 GB",
        seeders = 5,
        peers = 2,
        uploadDateEpochSec = 1_700_000_000L,
        category = SearchCategory.Movies,
    )
}

/** Serialización de TorrentSearchResult a las claves del contrato. Solo campos del schema. */
internal fun TorrentSearchResult.toCandidateJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("title", title)
    put("providerId", providerId)
    put("providerName", providerName)
    put("magnetUri", magnetUri)
    put("seeders", seeders)
    put("peers", peers)
    put("languageTag", languageTag.name)
    put("languageConfidence", languageConfidence)
    put("languageEvidence", languageEvidence)
    put("category", category.name)
    put("parsed", buildJsonObject {
        put("cleanTitle", parsed.cleanTitle)
        put("year", parsed.year)
        put("season", parsed.season)
        put("episode", parsed.episode)
        put("isSeasonPack", parsed.isSeasonPack)
    })
    put("sizeBytes", sizeBytes)
    put("infoHash", infoHash)
    put("uploadDateEpochSec", uploadDateEpochSec)
    put("imdbId", imdbId)
    put("detailsUrl", detailsUrl)
    put("posterUrl", posterUrl)
}

internal object CandidateContract {
    val schema: JsonObject by lazy {
        val file = CorpusFixtures.repoFile("docs/contracts/candidate.schema.json")
            ?: error("no encontrado docs/contracts/candidate.schema.json desde ${System.getProperty("user.dir")}")
        Json.parseToJsonElement(file.readText()).jsonObject
    }

    fun errorsOf(candidate: JsonObject): List<String> = MiniSchemaValidator.validate(schema, candidate)
}

/**
 * Validador estructural mínimo. Sin dependencias nuevas. Palabras clave soportadas:
 * type, required, properties, enum, minimum, maximum, pattern, minLength (+ anotaciones y x-*).
 */
internal object MiniSchemaValidator {
    private val ANNOTATIONS = setOf("\$schema", "\$id", "title", "description", "\$comment")
    private val KEYWORDS = setOf(
        "type", "required", "properties", "enum", "minimum", "maximum", "pattern", "minLength",
    ) + ANNOTATIONS

    fun validate(schema: JsonObject, instance: JsonElement, path: String = "\$"): List<String> {
        val errors = mutableListOf<String>()
        validateInto(schema, instance, path, errors)
        return errors
    }

    private fun validateInto(schema: JsonObject, instance: JsonElement, path: String, errors: MutableList<String>) {
        schema.keys.filterNot { it in KEYWORDS || it.startsWith("x-") }.forEach {
            errors += "$path: palabra clave no soportada por el validador: $it"
        }

        val typeNode = schema["type"]
        if (typeNode != null) {
            val allowed = if (typeNode is JsonArray) {
                typeNode.map { (it as JsonPrimitive).content }
            } else {
                listOf((typeNode as JsonPrimitive).content)
            }
            if (allowed.none { matchesType(it, instance) }) {
                errors += "$path: tipo $allowed esperado, recibido $instance"
                return
            }
        }

        (schema["enum"] as? JsonArray)?.let { options ->
            if (options.none { it == instance }) errors += "$path: valor $instance fuera de enum"
        }

        val number = (instance as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        if (number != null) {
            (schema["minimum"] as? JsonPrimitive)?.let { min ->
                if (number < min.content.toDouble()) errors += "$path: $number < minimum ${min.content}"
            }
            (schema["maximum"] as? JsonPrimitive)?.let { max ->
                if (number > max.content.toDouble()) errors += "$path: $number > maximum ${max.content}"
            }
        }

        val text = (instance as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (text != null) {
            (schema["minLength"] as? JsonPrimitive)?.let { min ->
                if (text.length < min.content.toInt()) errors += "$path: longitud ${text.length} < minLength ${min.content}"
            }
            (schema["pattern"] as? JsonPrimitive)?.let { pattern ->
                if (!Regex(pattern.content).containsMatchIn(text)) {
                    errors += "$path: '$text' no cumple pattern ${pattern.content}"
                }
            }
        }

        if (instance is JsonObject) {
            (schema["required"] as? JsonArray)?.forEach { req ->
                val key = (req as JsonPrimitive).content
                if (key !in instance) errors += "$path: falta propiedad requerida '$key'"
            }
            (schema["properties"] as? JsonObject)?.forEach { (name, sub) ->
                val value = instance[name]
                if (value != null) validateInto(sub as JsonObject, value, "$path.$name", errors)
            }
        }
    }

    private fun matchesType(type: String, instance: JsonElement): Boolean = when (type) {
        "null" -> instance is JsonNull
        "object" -> instance is JsonObject
        "array" -> instance is JsonArray
        "string" -> instance is JsonPrimitive && instance.isString
        "boolean" -> instance is JsonPrimitive && !instance.isString && instance.content in setOf("true", "false")
        "integer" -> instance is JsonPrimitive && !instance.isString && instance.content.toLongOrNull() != null
        "number" -> instance is JsonPrimitive && !instance.isString && instance.content.toDoubleOrNull() != null
        else -> error("tipo de schema desconocido: $type")
    }
}
