package fr.obole.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Fiche Numista choisie à la main pour une pièce du catalogue qui n'en a pas (commémos non reliées en A1), par sa
 * clé du catalogue : elle survit aux rechargements du catalogue et à une restauration. Synchro Numista (A7).
 */
@Entity(tableName = "numista_links")
data class NumistaLinkEntity(
    @PrimaryKey val coinKey: String,
    val numistaTypeId: Long,
    val title: String?,
    val createdAt: Long,
)

/**
 * Millésimes d'une fiche Numista (GET /types/{id}/issues), JSON brut tel que reçu : lus une seule fois depuis le
 * téléphone pour les commémos possédées (le catalogue ne porte que leur fiche). Cache : ni sauvegardé ni exporté.
 */
@Entity(tableName = "numista_issues")
data class NumistaIssuesEntity(
    @PrimaryKey val typeId: Long,
    val json: String,
    val fetchedAt: Long,
)
