package fr.obole.app.ui.objects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.db.CoinEntity
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.numista.NumistaException
import fr.obole.app.data.numista.NumistaObjectType
import fr.obole.app.data.numista.NumistaType
import fr.obole.app.data.objects.NumistaMatches
import fr.obole.app.data.objects.CoinSection
import fr.obole.app.data.objects.EURO_CURRENCY
import fr.obole.app.data.objects.ObjectDraft
import fr.obole.app.data.objects.euroIssuersFirst
import fr.obole.app.data.objects.isEuroType
import fr.obole.app.data.objects.numistaDraft
import fr.obole.app.ui.CoinThumb
import fr.obole.app.ui.roundImage
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Fiche Numista choisie, déjà présente dans ma collection ou au catalogue euro : on demande quoi faire. */
private data class Duplicate(val draft: ObjectDraft, val matches: NumistaMatches)

/**
 * Recherche en cours (texte, résultats), gardée par l'écran hôte : retrouvée en revenant d'une fiche ouverte depuis
 * les résultats, sans nouvel appel à Numista. [results] null : pas encore cherché.
 */
@Serializable
data class SearchState(val query: String = "", val results: List<NumistaType>? = null)

/**
 * Ajout d'un objet : recherche Numista (1 requête), puis choix d'une fiche (1 requête de plus pour son détail,
 * sauf réponses encore en cache), avec détection des doublons par N# ; ou saisie libre. [section] (pièces) : section d'où l'on ajoute ; depuis Euro de
 * collection, résultats des pays de la zone euro en premier, monnaie « Euro » par défaut (la pièce reste dans la section).
 */
@Composable
fun NumistaSearch(
    objectType: String,
    section: CoinSection?,
    state: SearchState,
    onState: (SearchState) -> Unit,
    onPick: (ObjectDraft) -> Unit,
    onOpen: (Long) -> Unit,
    onDone: () -> Unit,
) {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    // null tant que le réglage n'est pas lu : pas de message « aucune clé » affiché à tort
    val hasKey by remember { container.secrets.numistaKey.map { it != null } }.collectAsStateWithLifecycle(initialValue = null)
    val query = state.query
    // La recherche se termine peut-être après une saisie : elle doit voir l'état du moment
    val current by rememberUpdatedState(state)
    var busy by remember { mutableStateOf(false) }
    // Codes Numista des pays de la zone euro, lus au premier besoin (recherche ou choix) puis gardés
    var euroIssuersCache by remember { mutableStateOf<Set<String>?>(null) }
    suspend fun euroIssuers(): Set<String> =
        euroIssuersCache ?: container.database.catalogDao().euroIssuers().toSet().also { euroIssuersCache = it }
    var error by remember { mutableStateOf<String?>(null) }
    var duplicate by remember { mutableStateOf<Duplicate?>(null) }
    val numistaType = if (objectType == ObjectType.BANKNOTE) NumistaObjectType.BANKNOTES else NumistaObjectType.COINS
    val euro = section == CoinSection.Euro
    // Monnaie donnée à une pièce ajoutée depuis Euro de collection (saisie libre), pour qu'elle y reste
    val defaultCurrency = if (euro) EURO_CURRENCY else ""

    fun search() {
        if (query.isBlank() || busy) return
        keyboard?.hide()
        busy = true
        error = null
        scope.launch {
            try {
                val found = container.numista.search(query, numistaType)
                onState(current.copy(results = if (euro) euroIssuersFirst(found, euroIssuers()) else found))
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
                val euroType = euro && isEuroType(type, euroIssuers())
                val draft = numistaDraft(objectType, type, detail, if (euroType) EURO_CURRENCY else "")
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
        OutlinedButton(onClick = { onPick(ObjectDraft(objectType = objectType, currency = defaultCurrency)) }) {
            Text(stringResource(R.string.free_entry))
        }
    }
    if (hasKey == false) {
        Text(stringResource(R.string.numista_no_key), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query,
            onValueChange = { onState(state.copy(query = it)) },
            placeholder = {
                val hint = when {
                    objectType == ObjectType.BANKNOTE -> R.string.numista_hint_banknote
                    euro -> R.string.numista_hint_euro
                    else -> R.string.numista_hint_coin
                }
                Text(stringResource(hint))
            },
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
    state.results?.let { list ->
        if (list.isEmpty()) Text(stringResource(R.string.numista_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn {
            items(list, key = { it.id }) { type ->
                ResultRow(type, round = roundImage(objectType), onClick = { pick(type) })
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
internal fun ResultRow(type: NumistaType, round: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        CoinThumb(type.obverseThumbnail, 48.dp, description = null, round = round)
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
    val existing = dup.matches.existing
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dup.draft.numistaTitle ?: "N# ${dup.draft.numistaId}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing.isNotEmpty()) {
                    val copies = existing.sumOf { it.quantity }
                    Text(pluralStringResource(R.plurals.already_owned, copies, copies))
                }
                // Une fiche par année (ou état…) : l'exemplaire ajouté prend l'année de la fiche choisie.
                existing.forEach { item ->
                    val year = item.year?.toString()
                    TextButton(onClick = { onAddCopy(item.id) }) {
                        Text(if (year != null) stringResource(R.string.add_copy_year, year) else stringResource(R.string.add_copy))
                    }
                    TextButton(onClick = { onOpen(item.id) }) {
                        Text(if (year != null) stringResource(R.string.open_existing_year, year) else stringResource(R.string.open_existing))
                    }
                }
                dup.matches.catalogKind?.let { kind ->
                    Text(stringResource(if (kind == CoinEntity.KIND_COMMEMORATIVE) R.string.in_catalog_commemo else R.string.in_catalog_euro))
                }
                TextButton(onClick = onNew) { Text(stringResource(if (existing.isNotEmpty()) R.string.add_other_year else R.string.add_anyway)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
