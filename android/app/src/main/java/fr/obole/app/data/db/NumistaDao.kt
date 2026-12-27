package fr.obole.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** Un objet de ma collection avec ce qu'il faut pour le relier à une fiche et un millésime Numista (A7). */
data class SyncRow(
    val id: Long,
    val quantity: Int,
    val mintMark: String?,
    val objectType: String,
    val country: String?,
    val denomination: String?,
    val year: Int?,
    val numistaId: Long?,
    val numistaTitle: String?,
    val condition: String?,
    val coinKey: String?,
    val coinKind: String?,
    val coinCountry: String?,
    val coinYear: Int?,
    val coinCents: Int?,
    val coinTitle: String?,
    val coinType: Long?,
    val coinIssue: Long?,
    /** Millésime Numista de l'atelier de l'exemplaire (lettre connue et portée par le catalogue). */
    val mintIssue: Long?,
    val hasMints: Boolean,
    val linkType: Long?,
    val typeKey: String?,
    val typeCountry: String?,
    val typeCents: Int?,
    val typeNumista: String?,
    val noteCondition: String?,
)

@Dao
interface NumistaDao {
    @Query(
        """
        SELECT i.id, i.quantity, i.mintMark, i.objectType, i.country, i.denomination, i.year, i.numistaId,
               i.numistaTitle, i.condition,
               c.key AS coinKey, c.kind AS coinKind, c.country AS coinCountry, c.year AS coinYear, c.cents AS coinCents,
               c.title AS coinTitle, c.numistaTypeId AS coinType, c.numistaIssueId AS coinIssue,
               (SELECT m.numistaIssueId FROM euro_mints m WHERE m.coinId = c.id AND m.mark = i.mintMark) AS mintIssue,
               EXISTS(SELECT 1 FROM euro_mints m WHERE m.coinId = c.id) AS hasMints,
               l.numistaTypeId AS linkType,
               t.key AS typeKey, t.country AS typeCountry, t.cents AS typeCents, t.numistaTypeIds AS typeNumista,
               n.condition AS noteCondition
        FROM items i
          LEFT JOIN euro_coins c ON c.id = i.euroCoinId
          LEFT JOIN numista_links l ON l.coinKey = c.key
          LEFT JOIN euro_types t ON t.key = i.euroTypeKey
          LEFT JOIN coin_notes n ON n.coinId = i.euroCoinId
        WHERE i.quantity > 0
        ORDER BY i.id
        """,
    )
    suspend fun syncRows(): List<SyncRow>

    @Query("SELECT * FROM numista_links ORDER BY coinKey")
    suspend fun links(): List<NumistaLinkEntity>

    @Upsert
    suspend fun upsertLink(link: NumistaLinkEntity)

    @Query("DELETE FROM numista_links")
    suspend fun clearLinks()

    @Insert
    suspend fun insertLinks(links: List<NumistaLinkEntity>)

    @Query("SELECT * FROM numista_issues WHERE typeId IN (:typeIds)")
    suspend fun issues(typeIds: List<Long>): List<NumistaIssuesEntity>

    /** Parmi [typeIds], les fiches dont les millésimes sont déjà lus. */
    @Query("SELECT typeId FROM numista_issues WHERE typeId IN (:typeIds)")
    suspend fun issuesRead(typeIds: List<Long>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putIssues(issues: NumistaIssuesEntity)

    @Query("SELECT * FROM numista_cache WHERE `key` = :key")
    suspend fun cached(key: String): NumistaCacheEntity?

    @Upsert
    suspend fun putCached(entry: NumistaCacheEntity)

    @Query("DELETE FROM numista_cache WHERE fetchedAt < :before")
    suspend fun purgeCached(before: Long)

    @Query("SELECT * FROM numista_specs WHERE typeId = :typeId")
    suspend fun specs(typeId: Long): NumistaSpecsEntity?

    @Query("SELECT * FROM numista_specs ORDER BY typeId")
    suspend fun allSpecs(): List<NumistaSpecsEntity>

    @Upsert
    suspend fun putSpecs(specs: List<NumistaSpecsEntity>)
}
