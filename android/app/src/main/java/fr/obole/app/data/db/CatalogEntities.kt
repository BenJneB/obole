package fr.obole.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Catalogue euro : « tout ce qui existe », livré dans l'APK (assets/euro_catalog.json, construit sur le PC par
 * scripts/build_euro_catalog.py). Ma collection n'y est pas : elle viendra dans ses propres tables (phase A2) et
 * pointera vers les pièces par leur id, stable d'une version du catalogue à l'autre (fusion par `key`).
 */

/** Version du catalogue chargée (une seule ligne). */
@Entity(tableName = "catalog_info")
data class CatalogInfo(
    @PrimaryKey val id: Int = 1,
    val version: String,
)

@Entity(tableName = "euro_countries")
data class CountryEntity(
    @PrimaryKey val code: String,
    val name: String,
    val numistaIssuer: String,
    val sortOrder: Int,
    /** Autres écritures du nom (« Saint Marin »), séparées par ALIAS_SEPARATOR : import Eurik. */
    @ColumnInfo(defaultValue = "") val aliases: String = "",
) {
    companion object {
        const val ALIAS_SEPARATOR = "|"
    }
}

/** Série de pièces courantes d'un pays (une effigie, un dessin) sur une période. */
@Entity(tableName = "euro_series", indices = [Index("country")])
data class SeriesEntity(
    @PrimaryKey val key: String,
    val country: String,
    val label: String,
    val yearFrom: Int,
    val yearTo: Int,
    val variant: Boolean,
    /** Absente du dernier catalogue (comme CoinEntity.retired). */
    val retired: Boolean = false,
)

/**
 * Type de pièce courante : une série × une valeur, toutes années confondues (« 2 € Allemagne, aigle »). C'est
 * l'unité de l'onglet Euro (je collectionne par type) et la cible des exemplaires sans année.
 * [key] = « <série>:<centimes> » (typeKey), stable d'une version du catalogue à l'autre ; dérivé des pièces du
 * catalogue au chargement.
 */
@Entity(tableName = "euro_types", indices = [Index("country"), Index("seriesKey", "cents", unique = true)])
data class EuroTypeEntity(
    @PrimaryKey val key: String,
    val country: String,
    val seriesKey: String,
    val cents: Int,
    /** Une des pièces du type est une variété. */
    val variant: Boolean,
    /**
     * Types Numista des pièces du type, triés, séparés par des virgules : un type Obole peut en couvrir plusieurs
     * (changement de dessin en cours de série). Synchro Numista (A7).
     */
    val numistaTypeIds: String,
    /** Plus aucune pièce du type au catalogue : gardé (exemplaires possédés), mais masqué. */
    val retired: Boolean = false,
)

/** Clé d'un type de pièce courante (EuroTypeEntity.key). */
fun typeKey(seriesKey: String, cents: Int): String = "$seriesKey:$cents"

/** Une pièce : case de la grille (pays × série × année × valeur) ou 2 € commémorative. */
@Entity(
    tableName = "euro_coins",
    indices = [Index(value = ["key"], unique = true), Index("kind", "country"), Index("seriesKey")],
)
data class CoinEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    val kind: String, // KIND_REGULAR ou KIND_COMMEMORATIVE
    val country: String,
    val year: Int,
    val cents: Int,
    val seriesKey: String?,
    val title: String?,
    val eurikSeries: String?,
    val variant: Boolean,
    val common: Boolean,
    val announced: Boolean,
    val setsOnly: Boolean,
    val numistaTypeId: Long?,
    val numistaIssueId: Long?,
    val obverseThumb: String?,
    val reverseThumb: String?,
    /** Absente du dernier catalogue : gardée (une pièce possédée ne doit pas disparaître), mais masquée. */
    val retired: Boolean = false,
) {
    companion object {
        const val KIND_REGULAR = "regular"
        const val KIND_COMMEMORATIVE = "commemorative"
    }
}

/** Lettre d'atelier d'une pièce (Allemagne A/D/F/G/J...). */
@Entity(
    tableName = "euro_mints",
    foreignKeys = [
        ForeignKey(entity = CoinEntity::class, parentColumns = ["id"], childColumns = ["coinId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["coinId", "mark"], unique = true)],
)
data class MintEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val coinId: Long,
    val mark: String,
    val numistaIssueId: Long?,
)
