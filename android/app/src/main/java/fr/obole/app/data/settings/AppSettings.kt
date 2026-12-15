package fr.obole.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Réglages de l'appli (DataStore, inclus dans la sauvegarde Android). */
class AppSettings(private val store: DataStore<Preferences>) {
    /** Variétés (erreurs, colorées...) comptées dans les % de complétion ; non par défaut (décision du 2026-12-13). */
    val includeVariants: Flow<Boolean> = store.data.map { it[INCLUDE_VARIANTS] ?: false }.distinctUntilChanged()

    suspend fun setIncludeVariants(value: Boolean) {
        store.edit { it[INCLUDE_VARIANTS] = value }
    }

    /** Date (ms) de la dernière sauvegarde ZIP faite ou restaurée, null si jamais (rappel au-delà de 30 jours). */
    val lastBackup: Flow<Long?> = store.data.map { it[LAST_BACKUP] }.distinctUntilChanged()

    suspend fun setLastBackup(millis: Long) {
        store.edit { it[LAST_BACKUP] = millis }
    }

    /** Requêtes Numista faites depuis le téléphone ce mois-ci ([month] = AAAA-MM), pour suivre le quota. */
    fun numistaRequests(month: String): Flow<Int> =
        store.data.map { if (it[NUMISTA_MONTH] == month) it[NUMISTA_REQUESTS] ?: 0 else 0 }.distinctUntilChanged()

    suspend fun countNumistaRequest(month: String) {
        store.edit {
            val count = if (it[NUMISTA_MONTH] == month) it[NUMISTA_REQUESTS] ?: 0 else 0
            it[NUMISTA_MONTH] = month
            it[NUMISTA_REQUESTS] = count + 1
        }
    }

    private companion object {
        val INCLUDE_VARIANTS = booleanPreferencesKey("include_variants")
        val NUMISTA_MONTH = stringPreferencesKey("numista_month")
        val NUMISTA_REQUESTS = intPreferencesKey("numista_requests")
        val LAST_BACKUP = longPreferencesKey("last_backup")
    }
}
