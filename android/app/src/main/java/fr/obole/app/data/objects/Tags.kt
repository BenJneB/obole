package fr.obole.app.data.objects

/** Séparateur des tags dans la colonne `items.tags` (même format qu'Obole v1 : lisible dans l'export CSV). */
const val TAG_SEPARATOR = ", "

/**
 * « pays-bas,  album 2,Album 2 » → « pays-bas, album 2 » : espaces nettoyés, doublons retirés (sans tenir compte
 * de la casse), ordre gardé. Rien → null. Même règle que models.normalize_tags (v1).
 */
fun normalizeTags(raw: String?): String? {
    val seen = LinkedHashMap<String, String>()
    raw.orEmpty().split(',').forEach { part ->
        val tag = part.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (tag.isNotEmpty()) seen.putIfAbsent(tag.lowercase(), tag)
    }
    return seen.values.joinToString(TAG_SEPARATOR).ifEmpty { null }
}

fun splitTags(tags: String?): List<String> = tags.orEmpty().split(TAG_SEPARATOR).filter { it.isNotBlank() }
