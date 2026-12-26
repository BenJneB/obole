package fr.obole.app.data.objects

import fr.obole.app.data.db.Condition
import fr.obole.app.data.db.ItemEntity
import fr.obole.app.data.db.NumistaSpecsEntity
import fr.obole.app.data.db.PhotoSide
import fr.obole.app.data.numista.NumistaType
import fr.obole.app.data.numista.NumistaTypeDetail
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Fiche d'un objet (autre pièce ou billet) en cours de saisie : les champs tels que tapés, convertis à
 * l'enregistrement. Sérialisable : survit à la rotation et à la mort du processus (rememberSaveable).
 * [photos] : côté (PhotoSide) → chemin relatif du fichier, tel qu'affiché dans l'éditeur.
 */
@Serializable
data class ObjectDraft(
    val id: Long = 0,
    val objectType: String,
    val quantity: Int = 1,
    val country: String = "",
    val issuerCode: String? = null,
    val denomination: String = "",
    val currency: String = "",
    val year: String = "",
    val mintMark: String = "",
    val numistaId: Long? = null,
    val numistaTitle: String? = null,
    val numistaUrl: String? = null,
    val obverseThumb: String? = null,
    val reverseThumb: String? = null,
    val condition: String? = null,
    val acquiredDate: String = "",
    val acquiredPrice: String = "",
    val estimatedValue: String = "",
    val storageLocation: String = "",
    val notes: String = "",
    val tags: String = "",
    val photos: Map<String, String> = emptyMap(),
    /** Caractéristiques de la fiche Numista (affichées, pas modifiables à la main), enregistrées avec l'objet. */
    val specs: NumistaSpecsEntity? = null,
) {
    /** Champs dont la valeur saisie est invalide (l'enregistrement est refusé tant qu'il en reste). */
    fun errors(): Set<DraftField> = buildSet {
        if (quantity < 1) add(DraftField.Quantity)
        if (year.isNotBlank() && parseYear(year) == null) add(DraftField.Year)
        if (acquiredDate.isNotBlank() && parseDate(acquiredDate) == null) add(DraftField.AcquiredDate)
        if (acquiredPrice.isNotBlank() && parseAmount(acquiredPrice) == null) add(DraftField.AcquiredPrice)
        if (estimatedValue.isNotBlank() && parseAmount(estimatedValue) == null) add(DraftField.EstimatedValue)
    }

    /** L'objet à enregistrer ; à n'appeler que sans [errors]. */
    fun toEntity(createdAt: Long, updatedAt: Long): ItemEntity {
        check(errors().isEmpty()) { "Fiche invalide : ${errors()}" }
        return ItemEntity(
            id = id,
            quantity = quantity,
            objectType = objectType,
            country = country.clean(),
            issuerCode = issuerCode,
            denomination = denomination.clean(),
            currency = currency.clean(),
            year = parseYear(year),
            mintMark = mintMark.clean(),
            numistaId = numistaId,
            numistaTitle = numistaTitle,
            numistaUrl = numistaUrl,
            obverseThumb = obverseThumb,
            reverseThumb = reverseThumb,
            condition = condition,
            acquiredDate = parseDate(acquiredDate)?.toString(),
            acquiredPrice = parseAmount(acquiredPrice),
            estimatedValue = parseAmount(estimatedValue),
            storageLocation = storageLocation.clean(),
            notes = notes.clean(),
            tags = normalizeTags(tags),
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    companion object {
        /** Fiche d'un objet enregistré, avec ses photos et les caractéristiques de sa fiche Numista. */
        fun from(item: ItemEntity, photos: Map<String, String>, specs: NumistaSpecsEntity? = null) = ObjectDraft(
            id = item.id,
            objectType = item.objectType,
            quantity = item.quantity,
            country = item.country.orEmpty(),
            issuerCode = item.issuerCode,
            denomination = item.denomination.orEmpty(),
            currency = item.currency.orEmpty(),
            year = item.year?.toString().orEmpty(),
            mintMark = item.mintMark.orEmpty(),
            numistaId = item.numistaId,
            numistaTitle = item.numistaTitle,
            numistaUrl = item.numistaUrl,
            obverseThumb = item.obverseThumb,
            reverseThumb = item.reverseThumb,
            condition = item.condition?.takeIf { c -> Condition.entries.any { it.name == c } },
            acquiredDate = item.acquiredDate.orEmpty(),
            acquiredPrice = item.acquiredPrice?.let(::formatAmount).orEmpty(),
            estimatedValue = item.estimatedValue?.let(::formatAmount).orEmpty(),
            storageLocation = item.storageLocation.orEmpty(),
            notes = item.notes.orEmpty(),
            tags = item.tags.orEmpty(),
            photos = photos.filterKeys { it in SIDES },
            specs = specs,
        )

        val SIDES = listOf(PhotoSide.OBVERSE, PhotoSide.REVERSE)
    }
}

enum class DraftField { Quantity, Year, AcquiredDate, AcquiredPrice, EstimatedValue }

/** Titre affiché d'un objet : la fiche Numista, sinon la valeur et la monnaie saisies. */
fun objectTitle(numistaTitle: String?, denomination: String?, currency: String?): String? =
    numistaTitle?.takeIf { it.isNotBlank() }
        ?: listOfNotNull(denomination, currency).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }

private fun String.clean(): String? = trim().ifEmpty { null }

/** Année, négative pour « av. J.-C. » ; 0 n'existe pas. */
internal fun parseYear(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it != 0 && it in -9999..9999 }

/** AAAA-MM-JJ. */
internal fun parseDate(text: String): LocalDate? =
    try { LocalDate.parse(text.trim()) } catch (_: DateTimeParseException) { null }

/** « 12,50 », « 12.5 », « 3 » ; jamais négatif. */
internal fun parseAmount(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }

/** « 8,5 g · 25,75 mm · Cupronickel » ; null si rien n'est connu. */
fun specsLabel(weight: Double?, diameter: Double?, composition: String?): String? =
    listOfNotNull(weight?.let { "${formatMeasure(it)} g" }, diameter?.let { "${formatMeasure(it)} mm" }, composition)
        .joinToString(" · ").ifEmpty { null }

/** 8.5 → « 8,5 », 25.75 → « 25,75 », 3.0 → « 3 » (au centième, zéros finaux retirés). */
fun formatMeasure(value: Double): String =
    String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.').replace('.', ',')

/** 12.5 → « 12,50 », 3.0 → « 3 ». */
fun formatAmount(value: Double): String =
    if (value == Math.floor(value) && value < 1e12) value.toLong().toString() else String.format(Locale.ROOT, "%.2f", value).replace('.', ',')

/**
 * Fiche pré-remplie depuis Numista : résultat de recherche, complété par le détail de la fiche s'il a pu être lu
 * (valeur, monnaie, lien). Année reprise seulement si la fiche n'en a qu'une. [defaultCurrency] : monnaie gardée si
 * le détail n'a pas pu être lu (« Euro » depuis la section Euro de collection, pour que la pièce y reste).
 */
fun numistaDraft(
    objectType: String,
    type: NumistaType,
    detail: NumistaTypeDetail?,
    defaultCurrency: String = "",
    now: Long = System.currentTimeMillis(),
): ObjectDraft {
    val issuer = detail?.issuer ?: type.issuer
    val minYear = detail?.minYear ?: type.minYear
    val maxYear = detail?.maxYear ?: type.maxYear
    return ObjectDraft(
        objectType = objectType,
        country = issuer?.name.orEmpty(),
        issuerCode = issuer?.code?.ifBlank { null },
        denomination = detail?.value?.text.orEmpty(),
        currency = detail?.value?.currency?.name?.ifBlank { null } ?: defaultCurrency,
        year = if (minYear != null && minYear == maxYear) minYear.toString() else "",
        numistaId = type.id,
        numistaTitle = (detail?.title ?: type.title).ifBlank { null },
        numistaUrl = detail?.url,
        obverseThumb = detail?.obverse?.thumbnail ?: type.obverseThumbnail,
        reverseThumb = detail?.reverse?.thumbnail ?: type.reverseThumbnail,
        specs = detail?.let { NumistaSpecsEntity.of(type.id, it, now) },
    )
}

/** Résultats de recherche Numista avec ceux des pays de la zone euro ([euroIssuers], codes Numista) en premier. */
fun euroIssuersFirst(results: List<NumistaType>, euroIssuers: Set<String>): List<NumistaType> =
    results.sortedByDescending { it.issuer?.code in euroIssuers }

/**
 * Fiche d'une pièce en euro : pays de la zone euro ([euroIssuers]) et frappée depuis 1999 (pas un franc suisse ni un
 * franc français trouvés depuis la section Euro) ; année inconnue : on suppose que oui.
 */
fun isEuroType(type: NumistaType, euroIssuers: Set<String>): Boolean =
    type.issuer?.code in euroIssuers && (type.minYear ?: EURO_FIRST_YEAR) >= EURO_FIRST_YEAR

/** Premières pièces en euro (Monaco, Vatican, Saint-Marin, frappes datées 1999). */
private const val EURO_FIRST_YEAR = 1999
