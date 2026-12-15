package fr.obole.app.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Un objet avec ce que le catalogue euro en dit (pièce ou type) et l'état / les notes de la pièce. */
data class ExportItem(
    @Embedded val item: ItemEntity,
    val coinKey: String?,
    val coinKind: String?,
    val coinCountry: String?,
    val coinYear: Int?,
    val coinCents: Int?,
    val coinTitle: String?,
    val coinSeries: String?,
    val coinNumista: Long?,
    val typeCountry: String?,
    val typeSeries: String?,
    val typeCents: Int?,
    val typeNumista: String?,
    val noteCondition: String?,
    val noteNotes: String?,
)

/** Clé du catalogue d'une pièce, pour la sauvegarde (les id changent d'une installation à l'autre). */
data class CoinNoteBackup(val coinKey: String, val condition: String?, val notes: String?, val updatedAt: Long)

/** Lectures et écritures de l'export (CSV, JSON) et de la sauvegarde / restauration complète (A6). */
@Dao
interface ExportDao {
    @Query(
        """
        SELECT i.*, c.key AS coinKey, c.kind AS coinKind, c.country AS coinCountry, c.year AS coinYear,
               c.cents AS coinCents, c.title AS coinTitle, c.seriesKey AS coinSeries, c.numistaTypeId AS coinNumista,
               t.country AS typeCountry, t.seriesKey AS typeSeries, t.cents AS typeCents, t.numistaTypeIds AS typeNumista,
               n.condition AS noteCondition, n.notes AS noteNotes
        FROM items i
          LEFT JOIN euro_coins c ON c.id = i.euroCoinId
          LEFT JOIN euro_types t ON t.key = i.euroTypeKey
          LEFT JOIN coin_notes n ON n.coinId = i.euroCoinId
        ORDER BY i.id
        """,
    )
    suspend fun items(): List<ExportItem>

    @Query("SELECT * FROM euro_series")
    suspend fun allSeries(): List<SeriesEntity>

    @Query("SELECT * FROM photos ORDER BY itemId, side")
    suspend fun photos(): List<PhotoEntity>

    @Query("SELECT c.key AS coinKey, n.condition, n.notes, n.updatedAt FROM coin_notes n JOIN euro_coins c ON c.id = n.coinId ORDER BY c.key")
    suspend fun coinNotes(): List<CoinNoteBackup>

    @Query("SELECT * FROM eurik_import ORDER BY key")
    suspend fun eurikImport(): List<EurikImportEntity>

    @Query("SELECT key, id FROM euro_coins")
    suspend fun coinIds(): List<CoinKeyId>

    @Query("SELECT COUNT(*) FROM items")
    fun itemCount(): Flow<Int>

    // Restauration : la collection est remplacée en entier (photos d'abord : clé étrangère vers items)
    @Query("DELETE FROM photos")
    suspend fun clearPhotos()

    @Query("DELETE FROM items")
    suspend fun clearItems()

    @Query("DELETE FROM coin_notes")
    suspend fun clearCoinNotes()

    @Query("DELETE FROM eurik_import")
    suspend fun clearEurikImport()

    @Insert
    suspend fun insertItems(items: List<ItemEntity>)

    @Insert
    suspend fun insertPhotos(photos: List<PhotoEntity>)

    @Insert
    suspend fun insertCoinNotes(notes: List<CoinNoteEntity>)

    @Insert
    suspend fun insertEurikImport(rows: List<EurikImportEntity>)
}
