package fr.obole.app.data.collection

import fr.obole.app.data.db.CommemorativeRow

/** Avancement : pièces distinctes possédées sur pièces existantes. */
data class Completion(val owned: Int, val existing: Int)

/** Les commémoratives avec ma quantité, et le réglage des variétés pour calculer l'avancement. */
data class Commemoratives(val rows: List<CommemorativeRow>, val includeVariants: Boolean) {
    /** Même règle que les pièces courantes, écrite en SQL dans `CollectionDao.COUNTED` : les garder identiques. */
    fun counts(row: CommemorativeRow): Boolean = !row.retired && !row.announced && (includeVariants || !row.variant)

    fun completion(subset: List<CommemorativeRow> = rows): Completion {
        val counted = subset.filter(::counts)
        return Completion(owned = counted.count { it.quantity > 0 }, existing = counted.size)
    }
}
