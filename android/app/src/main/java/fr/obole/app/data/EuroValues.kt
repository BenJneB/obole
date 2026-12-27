package fr.obole.app.data

/** Valeurs des pièces euro en centimes, de 2 € à 1 c (ordre des colonnes des grilles et des exports Eurik). */
val EURO_DENOMINATIONS = listOf(200, 100, 50, 20, 10, 5, 2, 1)

/** « 200 » -> « 2 € », « 5 » -> « 5 c ». */
fun centsLabel(cents: Int): String = if (cents >= 100) "${cents / 100} €" else "$cents c"

/** Poids (g) et diamètre (mm) officiels d'une pièce en euro (identiques pour tous les pays et toutes les années). */
data class EuroSpec(val weight: Double, val diameter: Double)

/** Par valeur en centimes ; les 2 € commémoratives ont celles des 2 € courantes. */
val EURO_SPECS: Map<Int, EuroSpec> = mapOf(
    1 to EuroSpec(2.30, 16.25),
    2 to EuroSpec(3.06, 18.75),
    5 to EuroSpec(3.92, 21.25),
    10 to EuroSpec(4.10, 19.75),
    20 to EuroSpec(5.74, 22.25),
    50 to EuroSpec(7.80, 24.25),
    100 to EuroSpec(7.50, 23.25),
    200 to EuroSpec(8.50, 25.75),
)
