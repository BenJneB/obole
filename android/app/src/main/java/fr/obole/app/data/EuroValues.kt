package fr.obole.app.data

/** Valeurs des pièces euro en centimes, de 2 € à 1 c (ordre des colonnes des grilles et des exports Eurik). */
val EURO_DENOMINATIONS = listOf(200, 100, 50, 20, 10, 5, 2, 1)

/** « 200 » -> « 2 € », « 5 » -> « 5 c ». */
fun centsLabel(cents: Int): String = if (cents >= 100) "${cents / 100} €" else "$cents c"
