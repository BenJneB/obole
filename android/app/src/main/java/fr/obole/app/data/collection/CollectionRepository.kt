package fr.obole.app.data.collection

import androidx.room.withTransaction
import fr.obole.app.data.db.CoinNoteEntity
import fr.obole.app.data.db.ItemEntity
import fr.obole.app.data.db.OboleDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/**
 * Seul point d'écriture de ma collection (écrans et import Eurik) et lecture de l'avancement.
 * `items` ne contient que des exemplaires réels : un par pièce et par lettre d'atelier (`mintMark` null = sans
 * lettre), ou un lot sans année par type de pièce courante ; un objet ramené à 0 est supprimé. L'état et les notes d'une
 * pièce sont à part (`coin_notes`).
 */
class CollectionRepository(
    private val db: OboleDatabase,
    /** Réglage « compter les variétés dans la complétion ». */
    private val includeVariants: Flow<Boolean> = flowOf(false),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao get() = db.collectionDao()

    /** Les types de pièces courantes avec mes exemplaires, et le réglage des variétés pour leur avancement. */
    fun regularTypes(): Flow<RegularTypes> = combine(dao.regularTypes(), includeVariants, ::RegularTypes)

    /** Toutes les commémoratives avec ma quantité, et le réglage des variétés pour leur avancement. */
    fun commemoratives(): Flow<Commemoratives> = combine(dao.commemorativeRows(), includeVariants, ::Commemoratives)

    /** Ajoute (delta > 0) ou retire des exemplaires d'une pièce, pour une lettre ; jamais en dessous de 0. */
    suspend fun adjust(coinId: Long, mark: String?, delta: Int) = db.withTransaction { addInTransaction(coinId, mark, delta) }

    /**
     * Place ici un exemplaire sans année du type de la pièce (import Eurik) : retiré des sans année, ajouté à la
     * pièce. Renvoie false si le lot est vide.
     */
    suspend fun place(coinId: Long, typeKey: String, mark: String?): Boolean = db.withTransaction {
        if ((dao.withoutYearItem(typeKey)?.quantity ?: 0) == 0) return@withTransaction false
        placeInTransaction(coinId, typeKey, mark, 1)
        true
    }

    /** Range `count` exemplaires sans année du type sur la pièce ; à appeler dans une transaction. */
    suspend fun placeInTransaction(coinId: Long, typeKey: String, mark: String?, count: Int) {
        addWithoutYearInTransaction(typeKey, -count)
        addInTransaction(coinId, mark, count)
    }

    /** Donne la lettre `mark` à `count` exemplaires sans lettre de la pièce ; à appeler dans une transaction. */
    suspend fun markInTransaction(coinId: Long, mark: String, count: Int) {
        addInTransaction(coinId, null, -count)
        addInTransaction(coinId, mark, count)
    }

    /** Ajoute ou retire un exemplaire sans année d'un type de pièce courante ; jamais en dessous de 0. */
    suspend fun adjustWithoutYear(typeKey: String, delta: Int) =
        db.withTransaction { addWithoutYearInTransaction(typeKey, delta) }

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

    /** Exemplaires sans année d'un type de pièce courante ; à appeler dans une transaction. */
    suspend fun addWithoutYearInTransaction(typeKey: String, delta: Int) {
        val item = dao.withoutYearItem(typeKey) ?: newItem().copy(euroTypeKey = typeKey)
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
