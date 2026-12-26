package io.legado.app.data.source.calibre

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.io.IOException

/**
 * 「书库」Tab 上次选中的子书库（内置「发现」或某个 Calibre 来源 id）。
 * 与书库来源列表分开存，避免子库切换影响来源自身配置。
 */
interface LibrarySelectionStore {
    suspend fun load(): String?
    suspend fun save(id: String?)
}

private val Context.libraryHomeDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "calibre_library_home")

class DataStoreLibrarySelectionStore(context: Context) : LibrarySelectionStore {

    private val dataStore = context.applicationContext.libraryHomeDataStore

    override suspend fun load(): String? = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .first()[KEY_SELECTED]

    override suspend fun save(id: String?) {
        dataStore.edit { prefs ->
            if (id == null) prefs.remove(KEY_SELECTED) else prefs[KEY_SELECTED] = id
        }
    }

    private companion object {
        val KEY_SELECTED = stringPreferencesKey("selected_library_id")
    }
}

/** 单测与预览用的内存实现。 */
class InMemoryLibrarySelectionStore(private var selected: String? = null) : LibrarySelectionStore {
    override suspend fun load(): String? = selected
    override suspend fun save(id: String?) {
        selected = id
    }
}
