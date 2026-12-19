package fr.obole.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Fichier datastore/secrets.preferences_pb : exclu de la sauvegarde Android (backup_rules, data_extraction_rules). */
val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(name = "secrets")

/**
 * Clé de l'API Numista, saisie dans Réglages ; jamais sauvegardée ni exportée. À défaut, [defaultKey] : clé fournie
 * au build release local (BuildConfig.NUMISTA_API_KEY), vide en debug et en CI.
 */
class Secrets(private val store: DataStore<Preferences>, private val defaultKey: String = "") {
    /** Clé saisie dans Réglages seulement (bouton « Retirer »). */
    val storedNumistaKey: Flow<String?> = store.data.map { it[NUMISTA_KEY] }.distinctUntilChanged()

    /** Clé utilisée : celle saisie, sinon celle du build. */
    val numistaKey: Flow<String?> = storedNumistaKey.map { it ?: defaultKey.takeIf(String::isNotBlank) }

    suspend fun numistaKeyNow(): String? = numistaKey.first()

    /** Vide : clé retirée. */
    suspend fun setNumistaKey(key: String) {
        val clean = key.trim()
        store.edit { if (clean.isEmpty()) it.remove(NUMISTA_KEY) else it[NUMISTA_KEY] = clean }
    }

    private companion object {
        val NUMISTA_KEY = stringPreferencesKey("numista_api_key")
    }
}
