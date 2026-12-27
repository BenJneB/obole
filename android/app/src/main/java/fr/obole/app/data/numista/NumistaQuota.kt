package fr.obole.app.data.numista

/**
 * Quota mensuel de l'API Numista (plan gratuit). Le téléphone ne compte que ses propres requêtes : l'alerte part donc
 * avant la limite, pour laisser de la place aux scripts PC qui utilisent la même clé. Elle prévient sans bloquer.
 */
object NumistaQuota {
    const val MONTHLY = 2000
    const val ALERT = 1600

    /** Vrai si [planned] requêtes de plus, après les [used] déjà faites ce mois-ci, dépassent le seuil d'alerte. */
    fun isHigh(used: Int, planned: Int = 0): Boolean = used + planned > ALERT
}
