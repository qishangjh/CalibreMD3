package io.legado.app.data.source.calibre

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.legado.app.domain.model.LibrarySourceConfig
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.calibreLibraryDataStore: DataStore<Preferences> by preferencesDataStore(name = "calibre_library_sources")

/** 书库来源列表与当前选中项存 DataStore；配置损坏时退化为空列表（由 Manager 重建默认来源）。 */
class DataStoreLibrarySourceStore(context: Context) : LibrarySourceStore {

    private val dataStore = context.applicationContext.calibreLibraryDataStore
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun loadAll(): List<LibrarySourceConfig> {
        val raw = readPrefs()[KEY_SOURCES] ?: return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(LibrarySourceConfig.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    override suspend fun saveAll(sources: List<LibrarySourceConfig>) {
        val raw = json.encodeToString(ListSerializer(LibrarySourceConfig.serializer()), sources)
        dataStore.edit { it[KEY_SOURCES] = raw }
    }

    override suspend fun loadActiveId(): String? = readPrefs()[KEY_ACTIVE]

    override suspend fun saveActiveId(id: String?) {
        dataStore.edit { prefs ->
            if (id == null) prefs.remove(KEY_ACTIVE) else prefs[KEY_ACTIVE] = id
        }
    }

    private suspend fun readPrefs(): Preferences = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .first()

    private companion object {
        val KEY_SOURCES = stringPreferencesKey("sources_json")
        val KEY_ACTIVE = stringPreferencesKey("active_id")
    }
}
