package fr.obole.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Une case de la grille d'un pays : la pièce du catalogue et la quantité que j'en ai (toutes lettres). */
data class GridCell(
    val coinId: Long,
    val seriesKey: String,
    val year: Int,
    val cents: Int,
    val setsOnly: Boolean,
    val quantity: Int,
)

/** Exemplaires « à placer » d'une série × valeur. */
/** Un type de pièce courante (série × valeur) : exemplaires sans année (import Eurik) et placés sur une année. */
data class RegularType(
    val country: String,
    val countryName: String,
    val sortOrder: Int,
    val seriesKey: String,
    val cents: Int,
    val variant: Boolean,
    val withoutYear: Int,
    val byYear: Int,
) {
    val quantity get() = withoutYear + byYear
}

/** Une commémorative du catalogue avec ma quantité (liste de l'onglet Commémo). */
data class CommemorativeRow(
    val coinId: Long,
    val country: String,
    val countryName: String,
    val year: Int,
    val title: String,
    val variant: Boolean,
    val common: Boolean,
    val announced: Boolean,
    /** Retirée du catalogue mais encore possédée : listée, sans compter dans l'avancement. */
    val retired: Boolean,
    val thumb: String?,
    val quantity: Int,
)

/** Commémorative du catalogue, champs utiles au rapprochement avec une ligne Eurik. */
data class CommemorativeRef(
    val id: Long,
    val key: String,
    val country: String,
    val year: Int,
    val eurikSeries: String?,
    val title: String?,
)

@Dao
interface CollectionDao {
    @Query("SELECT * FROM eurik_import")
    suspend fun importedQuantities(): List<EurikImportEntity>

    @Upsert
    suspend fun upsertImported(rows: List<EurikImportEntity>)

    @Query("SELECT * FROM items WHERE euroCoinId IS NULL AND euroSeriesKey = :seriesKey AND cents = :cents LIMIT 1")
    suspend fun withoutYearItem(seriesKey: String, cents: Int): ItemEntity?

    @Insert
    suspend fun insert(item: ItemEntity): Long

    @Update
    suspend fun update(item: ItemEntity)

    @Query(
        """
        SELECT id, key, country, year, eurikSeries, title FROM euro_coins
        WHERE kind = 'commemorative' AND retired = 0 ORDER BY key
        """,
    )
    suspend fun commemorativeRefs(): List<CommemorativeRef>

    @Query("SELECT * FROM items ORDER BY id")
    suspend fun all(): List<ItemEntity>

    @Query("DELETE FROM items WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM items WHERE euroCoinId = :coinId AND mintMark IS :mark LIMIT 1")
    suspend fun coinItem(coinId: Long, mark: String?): ItemEntity?

    @Query("SELECT * FROM items WHERE euroCoinId = :coinId ORDER BY mintMark")
    fun coinItems(coinId: Long): Flow<List<ItemEntity>>

    /**
     * Tous les types de pièces courantes (série × valeur, toutes années confondues) du catalogue, avec mes
     * exemplaires sans année et placés sur une année. Source unique de l'avancement (liste des pays) et des pages
     * par type ; la règle de comptage est appliquée en Kotlin (RegularTypes).
     */
    @Query(
        """
        SELECT c.country, k.name AS countryName, k.sortOrder, c.seriesKey, c.cents, MAX(c.variant) AS variant,
          (SELECT COALESCE(SUM(w.quantity), 0) FROM items w
            WHERE w.euroCoinId IS NULL AND w.euroSeriesKey = c.seriesKey AND w.cents = c.cents) AS withoutYear,
          COALESCE(SUM(i.quantity), 0) AS byYear
        FROM euro_coins c JOIN euro_countries k ON k.code = c.country LEFT JOIN items i ON i.euroCoinId = c.id
        WHERE c.kind = '${CoinEntity.KIND_REGULAR}' AND c.retired = 0 AND c.seriesKey IS NOT NULL
        GROUP BY c.seriesKey, c.cents ORDER BY k.sortOrder
        """,
    )
    fun regularTypes(): Flow<List<RegularType>>

    @Query(
        """
        SELECT c.id AS coinId, c.seriesKey, c.year, c.cents, c.setsOnly, COALESCE(SUM(i.quantity), 0) AS quantity
        FROM euro_coins c LEFT JOIN items i ON i.euroCoinId = c.id
        WHERE c.seriesKey = :seriesKey AND c.retired = 0
        GROUP BY c.id
        """,
    )
    fun gridCells(seriesKey: String): Flow<List<GridCell>>

    /**
     * Toutes les commémoratives, avec ma quantité (toutes lettres) ; vignette = côté national (avers). Une pièce
     * retirée du catalogue reste listée tant que je la possède.
     */
    @Query(
        """
        SELECT c.id AS coinId, c.country, k.name AS countryName, c.year, COALESCE(c.title, '') AS title, c.variant,
               c.common, c.announced, c.retired, c.obverseThumb AS thumb, COALESCE(SUM(i.quantity), 0) AS quantity
        FROM euro_coins c JOIN euro_countries k ON k.code = c.country LEFT JOIN items i ON i.euroCoinId = c.id
        WHERE c.kind = 'commemorative'
          AND (c.retired = 0 OR EXISTS (SELECT 1 FROM items o WHERE o.euroCoinId = c.id AND o.quantity > 0))
        GROUP BY c.id ORDER BY c.year DESC, k.sortOrder, c.key
        """,
    )
    fun commemorativeRows(): Flow<List<CommemorativeRow>>

    @Query(
        "SELECT COALESCE(SUM(quantity), 0) FROM items WHERE euroCoinId IS NULL AND euroSeriesKey = :seriesKey AND cents = :cents",
    )
    fun withoutYearCount(seriesKey: String, cents: Int): Flow<Int>

    @Query("SELECT * FROM coin_notes WHERE coinId = :coinId")
    fun coinNote(coinId: Long): Flow<CoinNoteEntity?>

    @Query("SELECT * FROM coin_notes WHERE coinId = :coinId")
    suspend fun coinNoteNow(coinId: Long): CoinNoteEntity?

    @Upsert
    suspend fun upsertCoinNote(note: CoinNoteEntity)

    @Query("DELETE FROM coin_notes WHERE coinId = :coinId")
    suspend fun deleteCoinNote(coinId: Long)

}
