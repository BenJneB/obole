package fr.obole.app.data.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Format de assets/euro_catalog.json (backend/app/catalog.py, CATALOG_FORMAT = 1). */
@Serializable
data class CatalogJson(
    val format: Int,
    val version: String,
    val countries: List<CountryJson>,
    val series: List<SeriesJson>,
    val coins: List<CoinJson>,
)

@Serializable
data class CountryJson(
    val code: String,
    val name: String,
    @SerialName("numista_issuer") val numistaIssuer: String,
    val order: Int,
    val aliases: List<String> = emptyList(),
)

@Serializable
data class SeriesJson(
    val key: String,
    val country: String,
    val label: String,
    @SerialName("year_from") val yearFrom: Int,
    @SerialName("year_to") val yearTo: Int,
    val variant: Boolean,
)

@Serializable
data class CoinJson(
    val key: String,
    val kind: String,
    val country: String,
    val year: Int,
    val cents: Int,
    val series: String? = null,
    val title: String? = null,
    @SerialName("eurik_series") val eurikSeries: String? = null,
    val variant: Boolean = false,
    val common: Boolean = false,
    val announced: Boolean = false,
    @SerialName("sets_only") val setsOnly: Boolean = false,
    @SerialName("numista_type_id") val numistaTypeId: Long? = null,
    @SerialName("numista_issue_id") val numistaIssueId: Long? = null,
    @SerialName("obverse_thumb") val obverseThumb: String? = null,
    @SerialName("reverse_thumb") val reverseThumb: String? = null,
    val mints: List<MintJson> = emptyList(),
)

@Serializable
data class MintJson(
    val mark: String,
    @SerialName("numista_issue_id") val numistaIssueId: Long? = null,
)

/** Champs inconnus ignorés : un catalogue plus récent reste lisible par une ancienne version de l'appli. */
val catalogJson = Json { ignoreUnknownKeys = true }

const val SUPPORTED_FORMAT = 1
