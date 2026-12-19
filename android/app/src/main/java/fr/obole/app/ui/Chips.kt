package fr.obole.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import fr.obole.app.R

/* Puces de filtre partagées par les listes (Commémo, Pièces, Billets). */

@Composable
fun Toggle(selected: Boolean, @StringRes label: Int, onChange: (Boolean) -> Unit) {
    FilterChip(selected = selected, onClick = { onChange(!selected) }, label = { Text(stringResource(label)) })
}

/** Filtre de possession (Commémo, années d'une série) : tout, manquantes seulement ou possédées seulement. */
enum class Ownership {
    All, Missing, Owned;

    fun keeps(quantity: Int): Boolean = when (this) {
        All -> true
        Missing -> quantity == 0
        Owned -> quantity > 0
    }
}

/** Puces « Manquantes » et « Possédées » : une seule à la fois, la décocher revient à tout afficher. */
@Composable
fun OwnershipChips(value: Ownership, onChange: (Ownership) -> Unit) {
    Toggle(value == Ownership.Missing, R.string.missing_only) { onChange(if (it) Ownership.Missing else Ownership.All) }
    Toggle(value == Ownership.Owned, R.string.owned_only) { onChange(if (it) Ownership.Owned else Ownership.All) }
}

/** Puce à menu déroulant : « Tous » ([allLabel]) ou une des [options] (libellé, valeur). */
@Composable
fun <T> Choice(current: T?, options: List<Pair<String, T>>, allLabel: String, onSelect: (T?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.second == current }?.first ?: allLabel
    Box {
        FilterChip(selected = current != null, onClick = { expanded = true }, label = { Text("$label ▾") })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(allLabel) }, onClick = { onSelect(null); expanded = false })
            options.forEach { (text, value) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(value); expanded = false })
            }
        }
    }
}
