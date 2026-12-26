package fr.obole.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import fr.obole.app.data.stats.RecordRow
import fr.obole.app.data.stats.SpreadRow
import kotlinx.coroutines.flow.Flow

/** Une ligne des listes Pièces / Billets : l'objet et sa photo d'avers (ou, à défaut, la vignette Numista). */
data class ObjectRow(
    val id: Long,
    val quantity: Int,
    val country: String?,
    val denomination: String?,
    val currency: String?,
    val year: Int?,
    val numistaId: Long?,
    val numistaTitle: String?,
    val condition: String?,
    val storageLocation: String?,
    val tags: String?,
    val notes: String?,
    val estimatedValue: Double?,
    val createdAt: Long,
    /** Chemin relatif de la photo d'avers. */
    val photo: String?,
    val obverseThumb: String?,
)

/** Autres objets par nature et par pays (écran Stats). */
data class ObjectStatsRow(val objectType: String, val country: String?, val items: Int, val pieces: Int, val value: Double)

/** Exemplaires de pièces euro (écran Stats). */
data class EuroPieces(val regular: Int, val commemorative: Int)

/**
 * Autres pièces et billets (onglets Pièces et Billets) : les objets qui ne sont reliés ni à une pièce ni à un type
 * du catalogue euro ([OTHER]).
 */
@Dao
interface ObjectDao {
    @Query(
        """
        SELECT i.id, i.quantity, i.country, i.denomination, i.currency, i.year, i.numistaId, i.numistaTitle,
               i.condition, i.storageLocation, i.tags, i.notes, i.estimatedValue, i.createdAt,
               p.path AS photo, i.obverseThumb
        FROM items i LEFT JOIN photos p ON p.itemId = i.id AND p.side = '${PhotoSide.OBVERSE}'
        WHERE i.objectType = :objectType AND $OTHER
        ORDER BY i.createdAt DESC, i.id DESC
        """,
    )
    fun objects(objectType: String): Flow<List<ObjectRow>>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun item(id: Long): ItemEntity?

    @Insert
    suspend fun insert(item: ItemEntity): Long

    @Update
    suspend fun update(item: ItemEntity)

    @Query("DELETE FROM items WHERE id = :id AND $OTHER")
    suspend fun delete(id: Long)

    @Query("UPDATE items SET quantity = quantity + 1, updatedAt = :now WHERE id = :id AND $OTHER")
    suspend fun addCopy(id: Long, now: Long)

    /** Objets déjà reliés à cette fiche Numista (détection des doublons). */
    @Query("SELECT * FROM items WHERE numistaId = :numistaId AND $OTHER ORDER BY id")
    suspend fun byNumistaId(numistaId: Long): List<ItemEntity>

    /** Nature de la pièce du catalogue euro reliée à cette fiche Numista (CoinEntity.kind), null si aucune. */
    @Query("SELECT kind FROM euro_coins WHERE numistaTypeId = :numistaId AND retired = 0 LIMIT 1")
    suspend fun catalogKind(numistaId: Long): String?

    @Query("SELECT tags FROM items WHERE objectType = :objectType AND tags IS NOT NULL AND $OTHER")
    fun tags(objectType: String): Flow<List<String>>

    @Query("SELECT * FROM photos WHERE itemId = :itemId")
    suspend fun photos(itemId: Long): List<PhotoEntity>

    @Query("SELECT path FROM photos")
    suspend fun photoPaths(): List<String>

    @Upsert
    suspend fun upsertPhoto(photo: PhotoEntity)

    @Query("DELETE FROM photos WHERE itemId = :itemId AND side = :side")
    suspend fun deletePhoto(itemId: Long, side: String)

    @Query(
        """
        SELECT objectType, country, COUNT(*) AS items, SUM(quantity) AS pieces,
               COALESCE(SUM(estimatedValue * quantity), 0) AS value
        FROM items WHERE $OTHER GROUP BY objectType, country
        """,
    )
    fun stats(): Flow<List<ObjectStatsRow>>

    @Query(
        """
        SELECT COALESCE(SUM(CASE WHEN c.kind IS NULL OR c.kind = '${CoinEntity.KIND_REGULAR}' THEN i.quantity END), 0) AS regular,
               COALESCE(SUM(CASE WHEN c.kind = '${CoinEntity.KIND_COMMEMORATIVE}' THEN i.quantity END), 0) AS commemorative
        FROM items i LEFT JOIN euro_coins c ON c.id = i.euroCoinId
        WHERE i.euroCoinId IS NOT NULL OR i.euroTypeKey IS NOT NULL
        """,
    )
    fun euroPieces(): Flow<EuroPieces>

    /** Tous les objets de la collection, pour la carte et la frise de l'écran Stats. */
    @Query(
        """
        SELECT i.quantity, i.objectType, i.issuerCode, i.country, i.year,
               COALESCE(c.country, t.country) AS euroCountry, c.kind AS euroKind, c.year AS euroYear,
               (t.key IS NOT NULL) AS euroType
        FROM items i
          LEFT JOIN euro_coins c ON c.id = i.euroCoinId
          LEFT JOIN euro_types t ON t.key = i.euroTypeKey
        WHERE i.quantity > 0
        """,
    )
    fun spreadRows(): Flow<List<SpreadRow>>

    /** Tous les objets de la collection, pour les records de l'écran Stats. */
    @Query(
        """
        SELECT i.id, i.quantity, i.objectType, i.year, i.numistaTitle, i.denomination, i.currency, i.country,
               i.obverseThumb, p.path AS photo, s.weight, s.diameter, i.estimatedValue,
               c.id AS coinId, c.year AS coinYear, c.title AS coinTitle, c.obverseThumb AS coinThumb,
               COALESCE(c.cents, t.cents) AS euroCents, e.name AS euroCountryName
        FROM items i
          LEFT JOIN euro_coins c ON c.id = i.euroCoinId
          LEFT JOIN euro_types t ON t.key = i.euroTypeKey
          LEFT JOIN euro_countries e ON e.code = COALESCE(c.country, t.country)
          LEFT JOIN photos p ON p.itemId = i.id AND p.side = '${PhotoSide.OBVERSE}'
          LEFT JOIN numista_specs s ON s.typeId = i.numistaId
        WHERE i.quantity > 0
        """,
    )
    fun recordRows(): Flow<List<RecordRow>>

    /** Fiches Numista des autres pièces et billets dont les caractéristiques n'ont jamais été lues. */
    @Query(
        """
        SELECT DISTINCT numistaId FROM items
        WHERE numistaId IS NOT NULL AND $OTHER AND numistaId NOT IN (SELECT typeId FROM numista_specs)
        ORDER BY numistaId
        """,
    )
    fun specsMissing(): Flow<List<Long>>

    companion object {
        /** Condition SQL sur `items` : objet hors catalogue euro (colonnes sans préfixe, absentes de `photos`). */
        const val OTHER = "euroCoinId IS NULL AND euroTypeKey IS NULL"
    }
}
