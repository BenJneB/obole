package fr.obole.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import fr.obole.app.data.numista.NumistaTypeDetail
import kotlinx.serialization.Serializable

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

/**
 * Réponse de Numista (recherche ou fiche), JSON brut, par adresse demandée : évite de repayer une requête du quota.
 * Cache à durée limitée (voir NumistaCache) : ni sauvegardé ni exporté.
 */
@Entity(tableName = "numista_cache")
data class NumistaCacheEntity(
    @PrimaryKey val key: String,
    val json: String,
    val fetchedAt: Long,
)

/**
 * Caractéristiques d'une fiche Numista (autres pièces et billets) : poids (g), diamètre ou taille (mm), métal. Une
 * ligne par fiche lue, même sans caractéristiques (billet, fiche disparue) : elle n'est plus à relire. Sauvegardée,
 * car chaque lecture coûte une requête du quota.
 */
@Serializable
@Entity(tableName = "numista_specs")
data class NumistaSpecsEntity(
    @PrimaryKey val typeId: Long,
    val weight: Double?,
    val diameter: Double?,
    val composition: String?,
    val fetchedAt: Long,
) {
    companion object {
        /** Ce que l'appli garde du détail [detail] (null : fiche disparue) : valeurs connues (> 0), métal non vide. */
        fun of(typeId: Long, detail: NumistaTypeDetail?, now: Long) = NumistaSpecsEntity(
            typeId,
            detail?.weight?.takeIf { it > 0 },
            detail?.size?.takeIf { it > 0 },
            detail?.composition?.text?.trim()?.ifEmpty { null },
            now,
        )
    }
}
