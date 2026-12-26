package fr.obole.app.ui

import androidx.annotation.StringRes
import fr.obole.app.R

/** Onglets de la barre du bas, dans l'ordre d'affichage. [glyph] : symbole affiché comme icône (pas de police d'icônes). */
enum class Tab(@param:StringRes val label: Int, @param:StringRes val title: Int, val glyph: String) {
    Euro(R.string.tab_euro, R.string.title_euro, "€"),
    Commemo(R.string.tab_commemo, R.string.title_commemo, "★"),
    Coins(R.string.tab_coins, R.string.title_coins, "◎"),
    Banknotes(R.string.tab_banknotes, R.string.title_banknotes, "▭"),
    Stats(R.string.tab_stats, R.string.stats_title, "▥"),
    /** Hors de la barre : ouvert par l'engrenage en haut à droite. */
    Settings(R.string.tab_settings, R.string.title_settings, "⚙"),
    ;

    companion object {
        val Default = Euro

        /** Onglets de la barre du bas, dans l'ordre. */
        val bar: List<Tab> = entries.filter { it != Settings }

        /** Onglet enregistré (rotation, retour dans l'appli) ; l'onglet par défaut si le nom est inconnu. */
        fun fromName(name: String?): Tab = entries.firstOrNull { it.name == name } ?: Default
    }
}
