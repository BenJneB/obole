package fr.obole.app.data.numista

import android.database.SQLException
import android.util.Log
import fr.obole.app.data.db.NumistaCacheEntity
import fr.obole.app.data.db.NumistaDao

/** Réponses de Numista (recherches, fiches) gardées sur le téléphone : les relire ne coûte aucune requête du quota. */
interface NumistaCache {
    /** La réponse gardée sous [key], null si absente ou plus vieille que [maxAge] (ms). */
    suspend fun get(key: String, maxAge: Long): String?

    suspend fun put(key: String, json: String)
}

/**
 * Cache dans la base de l'appli ; la première écriture efface les réponses trop vieilles pour être relues.
 * Facultatif : une erreur de la base (stockage plein…) est journalisée, la réponse de Numista reste utilisable.
 */
class RoomNumistaCache(
    private val dao: NumistaDao,
    private val now: () -> Long = System::currentTimeMillis,
) : NumistaCache {
    private var purged = false

    override suspend fun get(key: String, maxAge: Long): String? {
        val time = now()
        // Date future (horloge reculée depuis) : ignorée, sinon la réponse n'expirerait plus
        return optional { dao.cached(key) }?.takeIf { time - it.fetchedAt in 0 until maxAge }?.json
    }

    override suspend fun put(key: String, json: String) {
        val time = now()
        optional {
            if (!purged) dao.purgeCached(time - NumistaClient.TYPE_MAX_AGE)
            purged = true
            dao.putCached(NumistaCacheEntity(key, json, time))
        }
    }

    private inline fun <T> optional(access: () -> T): T? = try {
        access()
    } catch (e: SQLException) {
        Log.w("NumistaCache", "Cache Numista ignoré", e)
        null
    }
}
