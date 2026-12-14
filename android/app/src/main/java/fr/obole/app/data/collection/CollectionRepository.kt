package fr.obole.app.data.collection

import androidx.room.withTransaction
import fr.obole.app.data.db.CoinNoteEntity
import fr.obole.app.data.db.CountryProgress
import fr.obole.app.data.db.ItemEntity
import fr.obole.app.data.db.OboleDatabase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * Seul point d'écriture de ma collection (écrans et import Eurik) et lecture de l'avancement.
 * `items` ne contient que des exemplaires réels : un par pièce et par lettre d'atelier (`mintMark` null = sans
 * lettre), ou un lot « à placer » par série × valeur ; un objet ramené à 0 est supprimé. L'état et les notes d'une
 * pièce sont à part (`coin_notes`).
 */
class CollectionRepository(
    private val db: OboleDatabase,
    /** Réglage « compter les variétés dans la complétion ». */
    private val includeVariants: Flow<Boolean> = flowOf(false),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao get() = db.collectionDao()

    /** Avancement par pays pour un type de pièces (CoinEntity.KIND_*), selon le réglage des variétés. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun countryProgress(kind: String): Flow<List<CountryProgress>> =
        includeVariants.flatMapLatest { dao.countryProgress(kind, it) }

    /** Toutes les commémoratives avec ma quantité, et le réglage des variétés pour leur avancement. */
    fun commemoratives(): Flow<Commemoratives> = combine(dao.commemorativeRows(), includeVariants, ::Commemoratives)

    /** Ajoute (delta > 0) ou retire des exemplaires d'une pièce, pour une lettre ; jamais en dessous de 0. */
    suspend fun adjust(coinId: Long, mark: String?, delta: Int) = db.withTransaction { addInTransaction(coinId, mark, delta) }

    /**
     * Place ici un exemplaire « à préciser » de la série × valeur (import Eurik) : retiré du lot, ajouté à la
     * pièce. Renvoie false si le lot est vide.
     */
    suspend fun place(coinId: Long, seriesKey: String, cents: Int, mark: String?): Boolean = db.withTransaction {
        if ((dao.toPlaceItem(seriesKey, cents)?.quantity ?: 0) == 0) return@withTransaction false
        addToPlaceInTransaction(seriesKey, cents, -1)
        addInTransaction(coinId, mark, 1)
        true
    }

    suspend fun setCondition(coinId: Long, condition: String?) = db.withTransaction {
        saveNote(coinNote(coinId).copy(condition = condition))
    }

    suspend fun setNotes(coinId: Long, notes: String?) = db.withTransaction {
        saveNote(coinNote(coinId).copy(notes = notes?.trim()?.ifEmpty { null }))
    }

    /** À appeler dans une transaction (import Eurik, placement). */
    suspend fun addInTransaction(coinId: Long, mark: String?, delta: Int) {
        val item = dao.coinItem(coinId, mark) ?: newItem().copy(euroCoinId = coinId, mintMark = mark)
        saveOrDelete(item, delta)
    }

    /** Lot « à placer » d'une série × valeur ; à appeler dans une transaction. */
    suspend fun addToPlaceInTransaction(seriesKey: String, cents: Int, delta: Int) {
        val item = dao.toPlaceItem(seriesKey, cents) ?: newItem().copy(euroSeriesKey = seriesKey, cents = cents)
        saveOrDelete(item, delta)
    }

    private fun newItem(): ItemEntity = now().let { ItemEntity(quantity = 0, createdAt = it, updatedAt = it) }

    private suspend fun saveOrDelete(item: ItemEntity, delta: Int) {
        val updated = item.copy(quantity = (item.quantity + delta).coerceAtLeast(0), updatedAt = now())
        when {
            updated.quantity > 0 && item.id == 0L -> dao.insert(updated)
            updated.quantity > 0 -> dao.update(updated)
            item.id != 0L -> dao.delete(item.id)
        }
    }

    private suspend fun coinNote(coinId: Long) = dao.coinNoteNow(coinId) ?: CoinNoteEntity(coinId = coinId, updatedAt = 0)

    private suspend fun saveNote(note: CoinNoteEntity) {
        if (note.condition == null && note.notes == null) dao.deleteCoinNote(note.coinId)
        else dao.upsertCoinNote(note.copy(updatedAt = now()))
    }
}
