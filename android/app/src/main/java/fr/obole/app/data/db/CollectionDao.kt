package fr.obole.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Commémoratives possédées : pièces distinctes (hors variétés, variétés) et nombre d'exemplaires. */
data class OwnedSummary(val owned: Int, val ownedVariants: Int, val pieces: Int)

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

    @Query("SELECT * FROM items WHERE euroCoinId = :coinId AND mintMark IS NULL LIMIT 1")
    suspend fun coinItemWithoutMint(coinId: Long): ItemEntity?

    @Query("SELECT * FROM items WHERE euroCoinId IS NULL AND euroSeriesKey = :seriesKey AND cents = :cents LIMIT 1")
    suspend fun toPlaceItem(seriesKey: String, cents: Int): ItemEntity?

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

    @Query(
        """
        SELECT COUNT(DISTINCT CASE WHEN c.variant = 0 THEN c.id END) AS owned,
               COUNT(DISTINCT CASE WHEN c.variant = 1 THEN c.id END) AS ownedVariants,
               COALESCE(SUM(i.quantity), 0) AS pieces
        FROM items i JOIN euro_coins c ON c.id = i.euroCoinId
        WHERE c.kind = 'commemorative' AND i.quantity > 0
        """,
    )
    fun ownedCommemoratives(): Flow<OwnedSummary>

    /** Pièces courantes importées sans année, à placer dans les grilles. */
    @Query("SELECT COALESCE(SUM(quantity), 0) FROM items WHERE euroCoinId IS NULL AND euroSeriesKey IS NOT NULL")
    fun toPlaceCount(): Flow<Int>

    @Query("SELECT * FROM items ORDER BY id")
    suspend fun all(): List<ItemEntity>
}
