package fr.obole.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Un objet de ma collection, euro ou non.
 * - Pièce euro du catalogue : `euroCoinId`, avec sa lettre d'atelier si je la connais.
 * - Exemplaires sans année d'un type de pièce courante (import RegCoins) : `euroTypeKey`, sans `euroCoinId` ; ils
 *   suffisent pour posséder le type, et peuvent être placés sur une année.
 * - Autre pièce ou billet (onglets Pièces et Billets, A5) : ni l'un ni l'autre ; fiche Numista ou saisie libre.
 * Les champs descriptifs reprennent ceux d'Obole v1 (même export CSV) ; ils ne servent qu'aux autres objets, une
 * pièce euro est décrite par le catalogue.
 */
@Entity(
    tableName = "items",
    foreignKeys = [ForeignKey(entity = CoinEntity::class, parentColumns = ["id"], childColumns = ["euroCoinId"])],
    indices = [Index("euroCoinId"), Index("euroTypeKey"), Index("objectType"), Index("numistaId")],
)
data class ItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val quantity: Int,
    val euroCoinId: Long? = null,
    val mintMark: String? = null,
    val euroTypeKey: String? = null,
    /** ObjectType.COIN ou ObjectType.BANKNOTE. */
    @ColumnInfo(defaultValue = ObjectType.COIN) val objectType: String = ObjectType.COIN,
    /** Pays ou émetteur, tel qu'affiché (nom Numista ou saisi). */
    val country: String? = null,
    /** Code émetteur Numista (« france »), si la fiche vient de Numista. */
    val issuerCode: String? = null,
    val denomination: String? = null,
    val currency: String? = null,
    val year: Int? = null,
    val numistaId: Long? = null,
    val numistaTitle: String? = null,
    val numistaUrl: String? = null,
    /** Vignettes Numista (URL), à défaut de photo. */
    val obverseThumb: String? = null,
    val reverseThumb: String? = null,
    /** Condition.name, null si non renseigné. */
    val condition: String? = null,
    /** AAAA-MM-JJ. */
    val acquiredDate: String? = null,
    val acquiredPrice: Double? = null,
    /** Valeur estimée d'un exemplaire. */
    val estimatedValue: Double? = null,
    val storageLocation: String? = null,
    val notes: String? = null,
    /** Tags normalisés (normalizeTags) : « album 2, pays-bas ». */
    val tags: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Nature d'un objet hors catalogue euro (colonne `objectType`, mêmes valeurs qu'Obole v1). */
object ObjectType {
    const val COIN = "coin"
    const val BANKNOTE = "banknote"
}

/** Photo d'un objet ; le fichier est dans filesDir/[path] (dossier photos/, hors sauvegarde Android). */
@Entity(
    tableName = "photos",
    foreignKeys = [ForeignKey(entity = ItemEntity::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["itemId", "side"], unique = true)],
)
data class PhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemId: Long,
    /** PhotoSide.OBVERSE ou PhotoSide.REVERSE : une photo par côté. */
    val side: String,
    val path: String,
    val createdAt: Long,
)

object PhotoSide {
    const val OBVERSE = "obverse"
    const val REVERSE = "reverse"
}

/** États de conservation usuels, du meilleur au moins bon. */
enum class Condition { FDC, SUP, TTB, TB, B }

/**
 * État et notes d'une pièce du catalogue, quelle que soit la lettre d'atelier (panneau d'une case). À part des
 * objets : `items` ne contient que des exemplaires réels, jamais de ligne à 0 pour porter une note.
 */
@Entity(
    tableName = "coin_notes",
    foreignKeys = [ForeignKey(entity = CoinEntity::class, parentColumns = ["id"], childColumns = ["coinId"])],
)
data class CoinNoteEntity(
    @PrimaryKey val coinId: Long,
    /** Condition.name, null si non renseigné. */
    val condition: String? = null,
    val notes: String? = null,
    val updatedAt: Long,
)

/**
 * Dernière quantité importée d'Eurik pour une ligne (« C:<pièce> » ou « R:<type> »). Un réimport
 * n'ajoute que la hausse depuis : réimporter le même fichier ne change rien, une baisse ne retire rien.
 */
@Entity(tableName = "eurik_import")
data class EurikImportEntity(
    @PrimaryKey val key: String,
    val quantity: Int,
    val importedAt: Long,
)
