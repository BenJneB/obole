package fr.obole.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Un objet de ma collection (phase A2 : pièces euro ; autres pièces et billets en A5).
 * Pièce euro du catalogue : `euroCoinId`, avec sa lettre d'atelier si je la connais.
 * Exemplaires sans année (import RegCoins : quantité par série × valeur) : `euroSeriesKey` + `cents`, sans
 * `euroCoinId` ; ils suffisent pour posséder le type, et peuvent être placés sur une année.
 */
@Entity(
    tableName = "items",
    foreignKeys = [ForeignKey(entity = CoinEntity::class, parentColumns = ["id"], childColumns = ["euroCoinId"])],
    indices = [Index("euroCoinId"), Index("euroSeriesKey", "cents")],
)
data class ItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val quantity: Int,
    val euroCoinId: Long? = null,
    val mintMark: String? = null,
    val euroSeriesKey: String? = null,
    val cents: Int? = null,
    val notes: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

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
 * Dernière quantité importée d'Eurik pour une ligne (« C:<pièce> » ou « R:<série>:<centimes> »). Un réimport
 * n'ajoute que la hausse depuis : réimporter le même fichier ne change rien, une baisse ne retire rien.
 */
@Entity(tableName = "eurik_import")
data class EurikImportEntity(
    @PrimaryKey val key: String,
    val quantity: Int,
    val importedAt: Long,
)
