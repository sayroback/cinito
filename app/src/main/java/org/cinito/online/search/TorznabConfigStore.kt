package org.cinito.online.search

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.cinito.online.security.SecretStorage
import java.util.UUID

@Serializable
data class StoredTorznabConfig(
    val id: String,
    val name: String,
    val url: String,
    val apiKey: String,
    val categories: List<String>,
) {
    fun toDomain(): TorznabConfig = TorznabConfig(
        id = id,
        name = name,
        url = url,
        apiKey = apiKey,
        categories = categories.mapNotNull { name ->
            SearchCategory.entries.find { it.name == name }
        }.toSet().ifEmpty { setOf(SearchCategory.Movies, SearchCategory.Series, SearchCategory.Anime) },
    )

    companion object {
        fun fromDomain(config: TorznabConfig): StoredTorznabConfig = StoredTorznabConfig(
            id = config.id,
            name = config.name,
            url = config.url,
            apiKey = config.apiKey,
            categories = config.categories.map { it.name },
        )
    }
}

class TorznabConfigStore(
    private val storage: SecretStorage,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _configs = MutableStateFlow(load())
    val configs: StateFlow<List<TorznabConfig>> = _configs.asStateFlow()

    fun addOrUpdate(name: String, url: String, apiKey: String, categories: Set<SearchCategory>): TorznabConfig? {
        val cleanName = name.trim()
        val cleanUrl = url.trim().trimEnd('/')
        val cleanKey = apiKey.trim()
        if (cleanName.isEmpty() || cleanUrl.isEmpty() || cleanKey.isEmpty()) return null
        val normalizedUrl = if (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            cleanUrl
        } else {
            "https://$cleanUrl"
        }
        val config = TorznabConfig(
            id = "torznab_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            url = normalizedUrl,
            apiKey = cleanKey,
            categories = categories.ifEmpty { setOf(SearchCategory.Movies, SearchCategory.Series, SearchCategory.Anime) },
        )
        val next = _configs.value.filterNot { it.url == config.url && it.name == config.name } + config
        persist(next)
        return config
    }

    fun remove(id: String) {
        val next = _configs.value.filterNot { it.id == id }
        persist(next)
    }

    private fun load(): List<TorznabConfig> {
        val raw = storage.readString(STORAGE_KEY) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<StoredTorznabConfig>>(raw).map { it.toDomain() }
        }.getOrElse { emptyList() }
    }

    private fun persist(list: List<TorznabConfig>) {
        _configs.value = list
        val payload = json.encodeToString(list.map(StoredTorznabConfig::fromDomain))
        storage.saveString(STORAGE_KEY, payload)
    }

    companion object {
        private const val STORAGE_KEY = "torznab_configs_v1"
    }
}
