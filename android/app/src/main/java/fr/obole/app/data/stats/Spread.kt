package fr.obole.app.data.stats

import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.ObjectType

/** Un objet de la collection vu par la carte et la frise (StatsDao.spreadRows). */
data class SpreadRow(
    val quantity: Int,
    val objectType: String,
    val issuerCode: String?,
    val country: String?,
    val year: Int?,
    /** Pièce ou type du catalogue euro : pays (code), nature (CoinEntity.kind, null pour un type) et année. */
    val euroCountry: String?,
    val euroKind: String?,
    val euroYear: Int?,
    val euroType: Boolean,
)

/** Catégorie d'un objet dans la frise, dans l'ordre d'empilement (et des couleurs). */
enum class SpreadCategory { EuroRegular, EuroCommemorative, Coins, Banknotes }

/**
 * Répartition des exemplaires : par pays ([byCountry], code de la carte) et par année de frappe ([byYear], par
 * catégorie). [unplaced] : exemplaires sans pays reconnu ; [undated] : sans année.
 */
data class Spread(
    val byCountry: Map<String, Int>,
    val unplaced: Int,
    val byYear: Map<Int, Map<SpreadCategory, Int>>,
    val undated: Int,
) {
    /** Exemplaires par décennie (1970 pour 1970-1979), par catégorie. */
    fun byDecade(): Map<Int, Map<SpreadCategory, Int>> = byYear.entries
        .groupBy { Math.floorDiv(it.key, 10) * 10 }
        .mapValues { (_, years) -> sum(years.map { it.value }) }

    /** Exemplaires de chaque année de la décennie [decade] (années sans pièce comprises, à 0). */
    fun yearsOf(decade: Int): Map<Int, Map<SpreadCategory, Int>> =
        (decade until decade + 10).associateWith { byYear[it].orEmpty() }

    companion object {
        /** Répartition des seuls objets des catégories [only] (toutes par défaut). */
        fun of(rows: List<SpreadRow>, map: WorldMap, only: Set<SpreadCategory> = SpreadCategory.entries.toSet()): Spread {
            val byCountry = mutableMapOf<String, Int>()
            var unplaced = 0
            val byYear = mutableMapOf<Int, MutableMap<SpreadCategory, Int>>()
            var undated = 0
            for (row in rows) {
                val category = categoryOf(row)
                if (row.quantity <= 0 || category !in only) continue
                val code = map.countryOf(row.euroCountry, row.issuerCode, row.country)
                if (code != null) byCountry.merge(code, row.quantity, Int::plus) else unplaced += row.quantity
                val year = row.euroYear ?: row.year
                if (year != null) byYear.getOrPut(year) { mutableMapOf() }.merge(category, row.quantity, Int::plus) else undated += row.quantity
            }
            return Spread(byCountry, unplaced, byYear, undated)
        }

        fun categoryOf(row: SpreadRow): SpreadCategory = when {
            row.euroKind == CoinEntity.KIND_COMMEMORATIVE -> SpreadCategory.EuroCommemorative
            row.euroKind != null || row.euroType -> SpreadCategory.EuroRegular
            row.objectType == ObjectType.BANKNOTE -> SpreadCategory.Banknotes
            else -> SpreadCategory.Coins
        }

        private fun sum(maps: List<Map<SpreadCategory, Int>>): Map<SpreadCategory, Int> =
            maps.flatMap { it.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
    }
}

/**
 * Niveau de couleur (0 à [levels] - 1) d'un nombre d'exemplaires sur la carte, sur une échelle logarithmique
 * jusqu'au pays le mieux fourni ([max]) : quelques pièces restent visibles à côté de centaines. -1 sans exemplaire.
 */
fun colorLevel(count: Int, max: Int, levels: Int): Int {
    if (count <= 0) return -1
    if (max <= 1) return levels - 1
    val ratio = kotlin.math.ln(count.toDouble()) / kotlin.math.ln(max.toDouble())
    return (ratio * levels).toInt().coerceIn(0, levels - 1)
}

/** Exemplaires couverts par chaque niveau de [colorLevel] (légende) ; un niveau peut être vide (intervalle vide). */
fun levelRanges(max: Int, levels: Int): List<IntRange> {
    if (max <= 1) return List(levels) { if (it == levels - 1 && max == 1) 1..1 else IntRange.EMPTY }
    val starts = (0 until levels).map { k -> kotlin.math.ceil(Math.pow(max.toDouble(), k.toDouble() / levels) - 1e-9).toInt() }
    return starts.mapIndexed { k, start -> start..(if (k == levels - 1) max else starts[k + 1] - 1) }
}
