package fr.obole.app.data.catalog

import androidx.room.withTransaction
import fr.obole.app.data.db.CatalogInfo
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.CountryEntity
import fr.obole.app.data.db.EuroTypeEntity
import fr.obole.app.data.db.MintEntity
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.SeriesEntity
import fr.obole.app.data.db.typeKey
import java.io.Reader

/** Résultat d'un chargement : rien à faire (même version) ou catalogue fusionné. */
sealed interface LoadResult {
    data object UpToDate : LoadResult
    data class Merged(val version: String, val added: Int, val updated: Int, val retired: Int) : LoadResult
}

/**
 * Charge le catalogue livré dans l'APK dans la base, si sa version a changé.
 * Fusion par `key` : une pièce déjà connue garde son id (ma collection y sera reliée), une nouvelle est ajoutée,
 * une pièce, une série ou un type disparu du catalogue est marqué « retiré » sans être supprimé.
 */
class CatalogLoader(private val db: OboleDatabase, private val openAsset: () -> Reader) {

    suspend fun load(): LoadResult {
        val dao = db.catalogDao()
        val stored = dao.version()
        // Démarrage habituel : la version est en tête du fichier (dump_catalog), inutile de décoder ~2 Mo
        if (stored != null && stored == headerVersion()) return LoadResult.UpToDate
        val catalog = openAsset().use { catalogJson.decodeFromString(CatalogJson.serializer(), it.readText()) }
        require(catalog.format == SUPPORTED_FORMAT) { "Format de catalogue ${catalog.format} non pris en charge" }
        if (stored == catalog.version) return LoadResult.UpToDate

        return db.withTransaction {
            val existing = dao.coinIds().associate { it.key to it.id }
            val retiredBefore = dao.retiredCount()
            dao.upsertCountries(
                catalog.countries.map {
                    CountryEntity(
                        it.code, it.name, it.numistaIssuer, it.order,
                        it.aliases.joinToString(CountryEntity.ALIAS_SEPARATOR),
                    )
                },
            )
            // Tout marquer « retiré », puis remettre ce que le catalogue contient (retired = false)
            dao.retireAllSeries()
            dao.upsertSeries(
                catalog.series.map { SeriesEntity(it.key, it.country, it.label, it.yearFrom, it.yearTo, it.variant) },
            )
            dao.retireAllTypes()
            dao.upsertTypes(regularTypes(catalog.coins))
            dao.retireAllCoins()
            val (known, new) = catalog.coins.partition { it.key in existing }
            dao.updateCoins(known.map { it.toEntity(existing.getValue(it.key)) })
            dao.insertCoins(new.map { it.toEntity(0) })
            val ids = if (new.isEmpty()) existing else dao.coinIds().associate { it.key to it.id }
            dao.deleteActiveMints()
            dao.insertMints(
                catalog.coins.flatMap { coin ->
                    coin.mints.map { MintEntity(coinId = ids.getValue(coin.key), mark = it.mark, numistaIssueId = it.numistaIssueId) }
                },
            )
            dao.upsertInfo(CatalogInfo(version = catalog.version))
            LoadResult.Merged(
                version = catalog.version,
                added = new.size,
                updated = known.size,
                retired = dao.retiredCount() - retiredBefore,
            )
        }
    }

    /** Version lue dans les premières lignes du fichier, null si absente (on décode alors tout). */
    private fun headerVersion(): String? = openAsset().buffered().use { reader ->
        generateSequence { reader.readLine() }.take(HEADER_LINES)
            .firstNotNullOfOrNull { VERSION_LINE.find(it)?.groupValues?.get(1) }
    }

    /** Types de pièces courantes (série × valeur) des pièces du catalogue. */
    private fun regularTypes(coins: List<CoinJson>): List<EuroTypeEntity> = coins
        .filter { it.kind == CoinEntity.KIND_REGULAR && it.series != null }
        .groupBy { it.series!! to it.cents }
        .map { (id, typeCoins) ->
            val (series, cents) = id
            EuroTypeEntity(
                key = typeKey(series, cents),
                country = typeCoins.first().country,
                seriesKey = series,
                cents = cents,
                variant = typeCoins.any { it.variant },
                numistaTypeIds = typeCoins.mapNotNull { it.numistaTypeId }.distinct().sorted().joinToString(","),
            )
        }

    private fun CoinJson.toEntity(id: Long) = CoinEntity(
        id = id, key = key, kind = kind, country = country, year = year, cents = cents, seriesKey = series,
        title = title, eurikSeries = eurikSeries, variant = variant, common = common, announced = announced,
        setsOnly = setsOnly, numistaTypeId = numistaTypeId, numistaIssueId = numistaIssueId,
        obverseThumb = obverseThumb, reverseThumb = reverseThumb, retired = false,
    )

    companion object {
        const val ASSET = "euro_catalog.json"
        private const val HEADER_LINES = 5
        private val VERSION_LINE = Regex("""^\s*"version"\s*:\s*"([^"]+)"""")
    }
}
