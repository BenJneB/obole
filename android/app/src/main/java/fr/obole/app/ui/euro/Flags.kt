package fr.obole.app.ui.euro

/** Drapeau emoji d'un code pays ISO à 2 lettres (« DE » -> 🇩🇪), à partir des « indicateurs régionaux » Unicode. */
fun flag(code: String): String =
    code.uppercase().filter { it in 'A'..'Z' }.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")

/** Part possédée, de 0 à 1 (barre de progression). */
fun fraction(owned: Int, existing: Int): Float = if (existing == 0) 0f else owned.toFloat() / existing

fun percent(owned: Int, existing: Int): Int = (fraction(owned, existing) * 100).toInt()
