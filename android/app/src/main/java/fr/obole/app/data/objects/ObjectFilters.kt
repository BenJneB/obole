package fr.obole.app.data.objects

import fr.obole.app.data.db.ObjectRow
import fr.obole.app.data.db.ObjectStatsRow
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.eurik.normalize
import kotlinx.serialization.Serializable

enum class ObjectSort { Recent, Country, Year, Value }

/** Recherche, filtres et tri des listes Pièces / Billets (sérialisables : rememberSaveable). */
@Serializable
data class ObjectFilters(
    val query: String = "",
    val country: String? = null,
    val condition: String? = null,
    val tag: String? = null,
    val location: String? = null,
    val sort: ObjectSort = ObjectSort.Recent,
) {
    val active get() = query.isNotBlank() || country != null || condition != null || tag != null || location != null

    fun apply(rows: List<ObjectRow>): List<ObjectRow> {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        val kept = rows.filter { row ->
            (country == null || row.country == country) &&
                (condition == null || row.condition == condition) &&
                (tag == null || splitTags(row.tags).any { it.equals(tag, ignoreCase = true) }) &&
                (location == null || row.storageLocation == location) &&
                (words.isEmpty() || searchText(row).let { text -> words.all { it in text } })
        }
        return when (sort) {
            ObjectSort.Recent -> kept
            ObjectSort.Country -> kept.sortedWith(compareBy(nullsLast()) { it: ObjectRow -> it.country?.let(::normalize) }.thenBy { it.year ?: Int.MAX_VALUE })
            ObjectSort.Year -> kept.sortedWith(compareBy(nullsLast()) { it: ObjectRow -> it.year })
            ObjectSort.Value -> kept.sortedWith(compareByDescending { it: ObjectRow -> it.estimatedValue ?: -1.0 })
        }
    }

    private fun searchText(row: ObjectRow): String = normalize(
        listOfNotNull(
            row.numistaTitle, row.country, row.denomination, row.currency, row.year?.toString(), row.notes, row.tags,
            row.storageLocation, row.numistaId?.let { "N#$it $it" },
        ).joinToString(" "),
    )
}

/** Totaux d'une nature d'objets (écran Stats). */
data class ObjectTotals(val items: Int = 0, val pieces: Int = 0, val countries: Int = 0, val value: Double = 0.0)

/** Statistiques des autres pièces et billets : totaux par nature, pays les plus représentés (en exemplaires). */
data class ObjectStats(val coins: ObjectTotals, val banknotes: ObjectTotals, val topCountries: List<Pair<String, Int>>) {
    companion object {
        fun of(rows: List<ObjectStatsRow>, top: Int = 10): ObjectStats {
            fun totals(type: String) = rows.filter { it.objectType == type }.let { r ->
                ObjectTotals(r.sumOf { it.items }, r.sumOf { it.pieces }, r.mapNotNull { it.country }.distinct().size, r.sumOf { it.value })
            }
            val byCountry = rows.filter { it.country != null }.groupBy { it.country!! }
                .map { (country, r) -> country to r.sumOf { it.pieces } }
                .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            return ObjectStats(totals(ObjectType.COIN), totals(ObjectType.BANKNOTE), byCountry.take(top))
        }
    }
}
