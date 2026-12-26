package fr.obole.app.data.stats

import fr.obole.app.data.EURO_SPECS
import fr.obole.app.data.centsLabel
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.objects.objectTitle

/** Un objet de la collection vu par les records (ObjectDao.recordRows). */
data class RecordRow(
    val id: Long,
    val quantity: Int,
    val objectType: String,
    val year: Int?,
    val numistaTitle: String?,
    val denomination: String?,
    val currency: String?,
    val country: String?,
    val obverseThumb: String?,
    val photo: String?,
    val weight: Double?,
    val diameter: Double?,
    val estimatedValue: Double?,
    /** Pièce ou type du catalogue euro. */
    val coinId: Long?,
    val coinYear: Int?,
    val coinTitle: String?,
    val coinThumb: String?,
    val euroCents: Int?,
    val euroCountryName: String?,
) {
    val euro: Boolean get() = euroCents != null

    /** Année de frappe : celle de la pièce du catalogue, sinon celle saisie. */
    val mintYear: Int? get() = coinYear ?: year

    /** Poids et diamètre : officiels pour un euro du catalogue, sinon ceux de la fiche Numista. */
    val mass: Double? get() = euroCents?.let { EURO_SPECS[it]?.weight } ?: weight
    val size: Double? get() = euroCents?.let { EURO_SPECS[it]?.diameter } ?: diameter

    /** Null : ni fiche Numista ni valeur saisie (« Sans titre » à l'affichage, comme dans les listes). */
    val title: String?
        get() = when {
            euroCents != null -> coinTitle?.let { "${centsLabel(euroCents)} · $it" } ?: centsLabel(euroCents)
            else -> objectTitle(numistaTitle, denomination, currency)
        }

    val place: String? get() = euroCountryName ?: country
    val thumb: String? get() = coinThumb ?: obverseThumb
}

enum class RecordKind { Oldest, Newest, Lightest, Heaviest, Smallest, Largest, MostCopies, MostValuable }

/**
 * Un record : l'objet retenu ([row], null si aucun objet n'a la donnée), la valeur du record, le nombre d'autres
 * objets à égalité ([ties]) et d'exemplaires concernés dont la donnée manque ([missing] : sans année, sans poids…).
 * À égalité, le plus ancien (puis le premier ajouté) est retenu.
 */
data class CollectionRecord(val kind: RecordKind, val row: RecordRow?, val value: Double, val ties: Int, val missing: Int)

object Records {
    fun of(rows: List<RecordRow>): List<CollectionRecord> {
        val present = rows.filter { it.quantity > 0 }
        // Poids et taille : pièces seulement (la « taille » Numista d'un billet n'est pas un diamètre)
        val coins = present.filter { it.euro || it.objectType == ObjectType.COIN }
        if (present.isEmpty()) return emptyList()
        return listOfNotNull(
            pick(RecordKind.Oldest, present, lowest = true) { it.mintYear?.toDouble() },
            pick(RecordKind.Newest, present, lowest = false) { it.mintYear?.toDouble() },
            pick(RecordKind.Lightest, coins, lowest = true) { it.mass },
            pick(RecordKind.Heaviest, coins, lowest = false) { it.mass },
            pick(RecordKind.Smallest, coins, lowest = true) { it.size },
            pick(RecordKind.Largest, coins, lowest = false) { it.size },
            // Pas de donnée manquante : un objet a toujours une quantité ; pas de record sans double
            pick(RecordKind.MostCopies, present.filter { it.quantity > 1 }, lowest = false) { it.quantity.toDouble() },
            pick(RecordKind.MostValuable, present, lowest = false) { it.estimatedValue?.takeIf { v -> v > 0 } },
        )
    }

    /** Null si [rows] est vide (pas de pièce, pour les poids et tailles) ; sinon un record, éventuellement sans objet. */
    private fun pick(kind: RecordKind, rows: List<RecordRow>, lowest: Boolean, value: (RecordRow) -> Double?): CollectionRecord? {
        if (rows.isEmpty()) return null
        val valued = rows.mapNotNull { row -> value(row)?.let { row to it } }
        val missing = rows.sumOf { it.quantity } - valued.sumOf { it.first.quantity }
        if (valued.isEmpty()) return CollectionRecord(kind, null, 0.0, 0, missing)
        val best = if (lowest) valued.minOf { it.second } else valued.maxOf { it.second }
        val winners = valued.filter { it.second == best }.map { it.first }
            .sortedWith(compareBy<RecordRow, Int?>(nullsLast()) { it.mintYear }.thenBy { it.id })
        return CollectionRecord(kind, winners.first(), best, winners.size - 1, missing)
    }
}
