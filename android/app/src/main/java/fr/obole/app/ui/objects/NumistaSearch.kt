package fr.obole.app.ui.objects

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.numista.NumistaException
import fr.obole.app.data.numista.NumistaObjectType
import fr.obole.app.data.numista.NumistaType
import fr.obole.app.data.objects.NumistaMatches
import fr.obole.app.data.objects.ObjectDraft
import fr.obole.app.data.objects.numistaDraft
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Fiche Numista choisie, déjà présente dans ma collection ou au catalogue euro : on demande quoi faire. */
private data class Duplicate(val draft: ObjectDraft, val matches: NumistaMatches)

/**
 * Ajout d'un objet : recherche Numista (1 requête), puis choix d'une fiche (1 requête de plus pour son détail),
 * avec détection des doublons par N# ; ou saisie libre.
 */
@Composable
fun NumistaSearch(objectType: String, onPick: (ObjectDraft) -> Unit, onOpen: (Long) -> Unit, onDone: () -> Unit) {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    // null tant que le réglage n'est pas lu : pas de message « aucune clé » affiché à tort
    val hasKey by remember { container.secrets.numistaKey.map { it != null } }.collectAsStateWithLifecycle(initialValue = null)
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<NumistaType>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var duplicate by remember { mutableStateOf<Duplicate?>(null) }
    val numistaType = if (objectType == ObjectType.BANKNOTE) NumistaObjectType.BANKNOTES else NumistaObjectType.COINS

    fun search() {
        if (query.isBlank() || busy) return
        keyboard?.hide()
        busy = true
        error = null
        scope.launch {
            try {
                results = container.numista.search(query, numistaType)
            } catch (e: NumistaException) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    fun pick(type: NumistaType) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                // Détail : valeur, monnaie, lien ; sans lui (quota, réseau), la fiche garde les champs de la recherche
                val detail = try { container.numista.type(type.id) } catch (_: NumistaException) { null }
                val draft = numistaDraft(objectType, type, detail)
                val matches = container.objects.matches(type.id)
                if (matches.existing.isEmpty() && matches.catalogKind == null) onPick(draft) else duplicate = Duplicate(draft, matches)
            } finally {
                busy = false
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onDone) { Text(stringResource(R.string.back_list)) }
        Spacer(Modifier.weight(1f))
        OutlinedButton(onClick = { onPick(ObjectDraft(objectType = objectType)) }) { Text(stringResource(R.string.free_entry)) }
    }
    if (hasKey == false) {
        Text(stringResource(R.string.numista_no_key), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(if (objectType == ObjectType.BANKNOTE) R.string.numista_hint_banknote else R.string.numista_hint_coin)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Button(onClick = ::search, enabled = query.isNotBlank() && !busy) { Text(stringResource(R.string.search)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    results?.let { list ->
        if (list.isEmpty()) Text(stringResource(R.string.numista_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn {
            items(list, key = { it.id }) { type ->
                ResultRow(type, onClick = { pick(type) })
                HorizontalDivider()
            }
        }
    }

    duplicate?.let { dup ->
        DuplicateDialog(
            dup,
            onAddCopy = { id -> scope.launch { container.objects.addCopy(id); duplicate = null; onDone() } },
            onOpen = { id -> duplicate = null; onOpen(id) },
            onNew = { duplicate = null; onPick(dup.draft) },
            onDismiss = { duplicate = null },
        )
    }
}

@Composable
internal fun ResultRow(type: NumistaType, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(
            model = type.obverseThumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(type.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val years = when {
                type.minYear == null -> null
                type.maxYear == null || type.maxYear == type.minYear -> type.minYear.toString()
                else -> "${type.minYear}–${type.maxYear}"
            }
            Text(
                listOfNotNull(type.issuer?.name, years, "N# ${type.id}").joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DuplicateDialog(dup: Duplicate, onAddCopy: (Long) -> Unit, onOpen: (Long) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    val existing = dup.matches.existing.firstOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dup.draft.numistaTitle ?: "N# ${dup.draft.numistaId}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing != null) {
                    val copies = dup.matches.existing.sumOf { it.quantity }
                    Text(pluralStringResource(R.plurals.already_owned, copies, copies))
                    TextButton(onClick = { onAddCopy(existing.id) }) { Text(stringResource(R.string.add_copy)) }
                    TextButton(onClick = { onOpen(existing.id) }) { Text(stringResource(R.string.open_existing)) }
                }
                dup.matches.catalogKind?.let { kind ->
                    Text(stringResource(if (kind == CoinEntity.KIND_COMMEMORATIVE) R.string.in_catalog_commemo else R.string.in_catalog_euro))
                }
                TextButton(onClick = onNew) { Text(stringResource(R.string.add_anyway)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
