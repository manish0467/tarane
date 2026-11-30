package org.ytm.app.search

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.searchStore by preferencesDataStore("search")
private val recent = stringPreferencesKey("recent")

/** The last searches made on this phone, newest first. Kept only on the device. */
internal class SearchHistory(context: Context) {
    private val store = context.applicationContext.searchStore

    val entries: Flow<List<String>> = store.data
        .map { prefs -> prefs[recent]?.split('\n')?.filter(String::isNotBlank).orEmpty() }
        .catch { error -> if (error is IOException) emit(emptyList()) else throw error }

    suspend fun add(query: String) = store.edit { prefs ->
        val current = prefs[recent]?.split('\n').orEmpty()
        val next = (listOf(query) + current.filterNot { it.equals(query, ignoreCase = true) })
            .filter(String::isNotBlank).take(LIMIT)
        prefs[recent] = next.joinToString("\n")
    }

    suspend fun remove(query: String) = store.edit { prefs ->
        prefs[recent] = prefs[recent]?.split('\n').orEmpty().filterNot { it == query }.joinToString("\n")
    }

    suspend fun clear() = store.edit { it.remove(recent) }

    private companion object {
        const val LIMIT = 12
    }
}
