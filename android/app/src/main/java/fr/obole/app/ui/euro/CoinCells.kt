package fr.obole.app.ui.euro

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.obole.app.R
import fr.obole.app.data.EURO_DENOMINATIONS
import fr.obole.app.data.centsLabel
import fr.obole.app.data.db.SeriesEntity
import fr.obole.app.ui.theme.Gold
import fr.obole.app.ui.theme.GoldText

/** Barre du haut d'une page de l'onglet Euro : retour, drapeau et nom du pays, action à droite. */
@Composable
fun CountryTitleBar(country: String, name: String, backLabel: String, onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text(backLabel) }
        Text("${flag(country)} $name", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** Libellé d'une série : « Albert II · 1999–2007 », « 2002–2026 · variété »… */
@Composable
fun seriesTitle(series: SeriesEntity): String {
    val years = if (series.yearFrom == series.yearTo) "${series.yearFrom}" else "${series.yearFrom}–${series.yearTo}"
    return listOfNotNull(series.label.ifEmpty { null }, years, stringResource(R.string.variant).takeIf { series.variant })
        .joinToString(" · ")
}

/** Couleur du titre d'une série : atténuée pour les variétés. */
@Composable
fun seriesColor(series: SeriesEntity) =
    if (series.variant) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface

/** En-tête des colonnes des grilles : 2 € … 1 c, après une marge [leading] (colonne des années). */
@Composable
fun DenominationHeader(leading: Dp = 0.dp) {
    Row(Modifier.padding(bottom = 4.dp)) {
        if (leading > 0.dp) Spacer(Modifier.width(leading))
        EURO_DENOMINATIONS.forEach {
            Text(
                centsLabel(it), modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Une rangée de cases (une par valeur, null = pas de pièce) après une marge facultative [leading]. */
@Composable
fun <T> CellRow(cells: List<T?>, leading: @Composable RowScope.() -> Unit = {}, cell: @Composable (T) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        leading()
        cells.forEach { value ->
            Box(Modifier.weight(1f).padding(2.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
                if (value != null) cell(value)
            }
        }
    }
}

/**
 * Case d'une grille. Possédée : or, avec la quantité au-delà de 1. Manquante : grise ; bord or si [highlight]
 * (un exemplaire sans année peut y être placé) ; [hint] en petit (« BU »).
 */
@Composable
fun CoinCell(quantity: Int, onClick: () -> Unit, highlight: Boolean = false, hint: String? = null) {
    val shape = RoundedCornerShape(6.dp)
    val owned = quantity > 0
    val base = Modifier.fillMaxWidth().aspectRatio(1f).clickable(onClick = onClick)
    val modifier = when {
        owned -> base.background(Gold, shape)
        highlight -> base.background(MaterialTheme.colorScheme.surfaceVariant, shape).border(1.dp, Gold.copy(alpha = 0.5f), shape)
        else -> base.background(MaterialTheme.colorScheme.surfaceVariant, shape)
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            owned && quantity > 1 -> Text(quantity.toString(), color = GoldText, fontSize = 12.sp)
            !owned && hint != null -> Text(hint, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
