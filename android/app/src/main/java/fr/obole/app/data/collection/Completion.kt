package fr.obole.app.data.collection

import fr.obole.app.data.db.CommemorativeRow
import fr.obole.app.data.db.RegularType

/** Avancement : pièces (ou types) distincts possédés sur existants. */
data class Completion(val owned: Int, val existing: Int)

/** Avancement d'un pays (liste de l'onglet Euro). */
data class CountryProgress(val code: String, val name: String, val sortOrder: Int, val existing: Int, val owned: Int)

/**
 * Règle unique de l'avancement : une pièce compte si elle est au catalogue (pas retirée), émise (pas seulement
 * annoncée), et n'est pas une variété, sauf réglage « compter les variétés ».
 */
fun counts(retired: Boolean, announced: Boolean, variant: Boolean, includeVariants: Boolean): Boolean =
    !retired && !announced && (includeVariants || !variant)

private fun <T> completion(rows: List<T>, counted: (T) -> Boolean, owned: (T) -> Boolean): Completion {
    val kept = rows.filter(counted)
    return Completion(owned = kept.count(owned), existing = kept.size)
}

/** Les commémoratives avec ma quantité, et le réglage des variétés pour calculer l'avancement. */
data class Commemoratives(val rows: List<CommemorativeRow>, val includeVariants: Boolean) {
    fun counts(row: CommemorativeRow): Boolean = counts(row.retired, row.announced, row.variant, includeVariants)

    fun completion(subset: List<CommemorativeRow> = rows): Completion = completion(subset, ::counts) { it.quantity > 0 }
}

/**
 * Les types de pièces courantes (série × valeur) avec mes exemplaires, et le réglage des variétés. Un type est
 * possédé si j'en ai un exemplaire, sans année (import Eurik) ou placé sur une année.
 */
data class RegularTypes(val rows: List<RegularType>, val includeVariants: Boolean) {
    // Les types de pièces retirées sont exclus par la requête ; une pièce courante n'est jamais « annoncée »
    fun counts(row: RegularType): Boolean = counts(retired = false, announced = false, row.variant, includeVariants)

    fun completion(subset: List<RegularType> = rows): Completion = completion(subset, ::counts) { it.quantity > 0 }

    /** Avancement par pays, dans l'ordre du catalogue. */
    fun byCountry(): List<CountryProgress> = rows.groupBy { it.country }.map { (code, types) ->
        val c = completion(types)
        CountryProgress(code, types.first().countryName, types.first().sortOrder, c.existing, c.owned)
    }.sortedBy { it.sortOrder }
}
