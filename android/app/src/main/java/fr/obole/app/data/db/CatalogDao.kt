package fr.obole.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Contenu du catalogue chargé pour un type de pièces (vérification du chargement, tests du catalogue). */
data class CatalogSummary(
    val version: String?,
    val coins: Int,
    val countries: Int,
    val withMints: Int,
    val variants: Int,
)

data class CoinKeyId(val key: String, val id: Long)

/** Vignettes Numista des deux faces d'une pièce (URL, null si Numista n'en a pas). */
data class CoinThumbs(val obverse: String?, val reverse: String?)

/** Vignette d'une série (côté national), pour la reconnaître dans la page d'un pays. */
data class SeriesThumb(val seriesKey: String, val thumb: String?)

@Dao
interface CatalogDao {
    @Query("SELECT version FROM catalog_info WHERE id = 1")
    suspend fun version(): String?

    @Upsert
    suspend fun upsertInfo(info: CatalogInfo)

    @Upsert
    suspend fun upsertCountries(countries: List<CountryEntity>)

    @Query("SELECT * FROM euro_countries ORDER BY sortOrder")
    suspend fun countries(): List<CountryEntity>

    /** Codes Numista des pays de la zone euro. */
    @Query("SELECT numistaIssuer FROM euro_countries")
    suspend fun euroIssuers(): List<String>

    @Query("SELECT * FROM euro_series WHERE retired = 0")
    suspend fun activeSeries(): List<SeriesEntity>

    /** Pièces euro du catalogue en vigueur (import détaillé Eurik). */
    @Query("SELECT * FROM euro_coins WHERE retired = 0")
    suspend fun activeCoins(): List<CoinEntity>

    @Query("SELECT * FROM euro_series WHERE country = :country AND retired = 0 ORDER BY variant, yearFrom")
    fun countrySeries(country: String): Flow<List<SeriesEntity>>

    @Query("SELECT * FROM euro_countries WHERE code = :code")
    suspend fun country(code: String): CountryEntity?

    @Query("SELECT * FROM euro_coins WHERE id = :id")
    suspend fun coinById(id: Long): CoinEntity?

    /*
     * Retrait : tout marquer « retiré » avant la fusion, qui remet retired = 0 sur ce que contient le catalogue.
     * (Pas de `NOT IN (:keys)` : ~5 000 clés dépassent la limite de 999 variables SQLite d'Android < 11.)
     */
    @Query("UPDATE euro_series SET retired = 1")
    suspend fun retireAllSeries()

    @Upsert
    suspend fun upsertSeries(series: List<SeriesEntity>)

    @Query("UPDATE euro_types SET retired = 1")
    suspend fun retireAllTypes()

    @Upsert
    suspend fun upsertTypes(types: List<EuroTypeEntity>)

    @Query("SELECT * FROM euro_types WHERE key = :key")
    suspend fun type(key: String): EuroTypeEntity?

    @Query("UPDATE euro_coins SET retired = 1")
    suspend fun retireAllCoins()

    @Query("SELECT key, id FROM euro_coins")
    suspend fun coinIds(): List<CoinKeyId>

    // Insert et Update séparés plutôt qu'@Upsert : l'upsert tente un INSERT par ligne et rattrape une exception
    // pour chaque pièce déjà connue (~4 700 à chaque nouvelle version du catalogue).
    @Insert
    suspend fun insertCoins(coins: List<CoinEntity>)

    @Update
    suspend fun updateCoins(coins: List<CoinEntity>)

    /** Ateliers des pièces du catalogue courant ; ceux des pièces retirées sont gardés. */
    @Query("DELETE FROM euro_mints WHERE coinId IN (SELECT id FROM euro_coins WHERE retired = 0)")
    suspend fun deleteActiveMints()

    @Insert
    suspend fun insertMints(mints: List<MintEntity>)

    @Query("SELECT COUNT(*) FROM euro_coins WHERE retired = 1")
    suspend fun retiredCount(): Int

    @Query(
        """
        SELECT (SELECT version FROM catalog_info WHERE id = 1) AS version,
               COUNT(*) AS coins, COUNT(DISTINCT country) AS countries,
               SUM(EXISTS(SELECT 1 FROM euro_mints m WHERE m.coinId = c.id)) AS withMints,
               SUM(variant) AS variants
        FROM euro_coins c WHERE kind = :kind AND retired = 0
        """,
    )
    fun summary(kind: String): Flow<CatalogSummary>

    // Lecture d'une pièce et de ses ateliers : tests ; écrans grille et détail (phases A3-A4)
    @Query("SELECT * FROM euro_coins WHERE key = :key")
    suspend fun coin(key: String): CoinEntity?

    @Query("SELECT * FROM euro_mints WHERE coinId = :coinId ORDER BY mark")
    suspend fun mints(coinId: Long): List<MintEntity>

    @Query("SELECT * FROM euro_series WHERE key = :key")
    suspend fun series(key: String): SeriesEntity?

    /** Vignettes d'un type (série × valeur) : celles de sa pièce la plus récente qui en a (le dessin peut changer). */
    @Query(
        """
        SELECT obverseThumb AS obverse, reverseThumb AS reverse FROM euro_coins
        WHERE seriesKey = :seriesKey AND cents = :cents AND retired = 0 AND obverseThumb IS NOT NULL
        ORDER BY year DESC LIMIT 1
        """,
    )
    suspend fun typeThumbs(seriesKey: String, cents: Int): CoinThumbs?

    /** Une vignette par série d'un pays : côté national de la plus haute valeur, année la plus récente. */
    @Query(
        """
        SELECT s.key AS seriesKey,
          (SELECT c.obverseThumb FROM euro_coins c
           WHERE c.seriesKey = s.key AND c.retired = 0 AND c.obverseThumb IS NOT NULL
           ORDER BY c.cents DESC, c.year DESC LIMIT 1) AS thumb
        FROM euro_series s WHERE s.country = :country AND s.retired = 0
        """,
    )
    fun seriesThumbs(country: String): Flow<List<SeriesThumb>>
}
