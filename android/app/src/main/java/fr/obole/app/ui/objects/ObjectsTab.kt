package fr.obole.app.ui.objects

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.db.Condition
import fr.obole.app.data.db.ObjectRow
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.objects.ObjectDraft
import fr.obole.app.data.objects.ObjectFilters
import fr.obole.app.data.objects.ObjectSort
import fr.obole.app.data.objects.objectTitle
import fr.obole.app.data.objects.splitTags
import fr.obole.app.ui.Choice
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Écran affiché par l'onglet : liste, recherche Numista ou fiche (avec la fiche en cours, à part). */
private enum class Screen { List, Search, Edit }

/**
 * Fiche ouverte : saisie en cours, fiche à l'ouverture (abandon sans question si rien n'a changé), photos
 * enregistrées à l'ouverture (effacées si remplacées).
 */
@Serializable
private data class Editing(val draft: ObjectDraft, val initial: ObjectDraft, val original: Map<String, String>)

private val json = Json { ignoreUnknownKeys = true }

private val EditingSaver = Saver<Editing?, String>(
    save = { it?.let { e -> json.encodeToString(Editing.serializer(), e) } ?: "" },
    restore = { saved -> saved.takeIf { it.isNotEmpty() }?.let { json.decodeFromString(Editing.serializer(), it) } },
)

private val FiltersSaver = Saver<ObjectFilters, String>(
    save = { json.encodeToString(ObjectFilters.serializer(), it) },
    restore = { json.decodeFromString(ObjectFilters.serializer(), it) },
)

/**
 * Onglets Pièces et Billets ([objectType]) : liste avec recherche, filtres et tri ; ajout par recherche Numista
 * ou saisie libre ; fiche avec photos. Retour : fiche → liste, recherche → liste.
 */
@Composable
fun ObjectsTab(objectType: String) {
    val repo = LocalContext.current.appContainer.objects
    val scope = rememberCoroutineScope()
    var screen by rememberSaveable { mutableStateOf(Screen.List) }
    var editing by rememberSaveable(stateSaver = EditingSaver) { mutableStateOf<Editing?>(null) }

    fun edit(draft: ObjectDraft, original: Map<String, String> = emptyMap()) {
        editing = Editing(draft, draft, original)
        screen = Screen.Edit
    }

    fun closeEditor() {
        editing = null
        screen = Screen.List
    }

    BackHandler(enabled = screen == Screen.Search) { screen = Screen.List }
    val current = editing
    when {
        screen == Screen.Search -> NumistaSearch(
            objectType = objectType,
            onPick = { edit(it) },
            onOpen = { id -> scope.launch { repo.draft(id)?.let { edit(it, it.photos) } } },
            onDone = { screen = Screen.List },
        )
        screen == Screen.Edit && current != null -> ObjectEditor(
            draft = current.draft,
            initial = current.initial,
            original = current.original,
            onChange = { editing = current.copy(draft = it) },
            onClose = ::closeEditor,
        )
        else -> ObjectList(
            objectType = objectType,
            onAdd = { screen = Screen.Search },
            onOpen = { id -> scope.launch { repo.draft(id)?.let { edit(it, it.photos) } } },
        )
    }
}

@Composable
private fun ObjectList(objectType: String, onAdd: () -> Unit, onOpen: (Long) -> Unit) {
    val repo = LocalContext.current.appContainer.objects
    val rows by remember(objectType) { repo.objects(objectType) }.collectAsStateWithLifecycle(initialValue = null)
    val tags by remember(objectType) { repo.tags(objectType) }.collectAsStateWithLifecycle(initialValue = emptyList())
    var filters by rememberSaveable(stateSaver = FiltersSaver) { mutableStateOf(ObjectFilters()) }
    val all = rows ?: return
    val shown = remember(all, filters) { filters.apply(all) }
    val countries = remember(all) { all.mapNotNull { it.country }.distinct().sorted().map { it to it } }
    val locations = remember(all) { all.mapNotNull { it.storageLocation }.distinct().sorted().map { it to it } }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.objects_count, shown.size, shown.sumOf { it.quantity }),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onAdd) { Text(stringResource(R.string.add)) }
    }
    if (all.isEmpty()) {
        Text(
            stringResource(if (objectType == ObjectType.BANKNOTE) R.string.no_banknotes else R.string.no_coins),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    OutlinedTextField(
        value = filters.query,
        onValueChange = { filters = filters.copy(query = it) },
        placeholder = { Text(stringResource(R.string.search_hint)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Choice(filters.sort.takeIf { it != ObjectSort.Recent }, sortOptions(), stringResource(R.string.sort_recent)) {
            filters = filters.copy(sort = it ?: ObjectSort.Recent)
        }
        Choice(filters.country, countries, stringResource(R.string.all_countries)) { filters = filters.copy(country = it) }
        Choice(filters.condition, Condition.entries.map { it.name to it.name }, stringResource(R.string.all_conditions)) {
            filters = filters.copy(condition = it)
        }
        if (tags.isNotEmpty()) Choice(filters.tag, tags.map { it to it }, stringResource(R.string.all_tags)) { filters = filters.copy(tag = it) }
        if (locations.isNotEmpty()) {
            Choice(filters.location, locations, stringResource(R.string.all_locations)) { filters = filters.copy(location = it) }
        }
    }
    LazyColumn {
        items(shown, key = { it.id }) { row ->
            ObjectListRow(row, onClick = { onOpen(row.id) })
            HorizontalDivider()
        }
    }
}

@Composable
private fun sortOptions() = listOf(
    stringResource(R.string.sort_country) to ObjectSort.Country,
    stringResource(R.string.sort_year) to ObjectSort.Year,
    stringResource(R.string.sort_value) to ObjectSort.Value,
)

@Composable
private fun ObjectListRow(row: ObjectRow, onClick: () -> Unit) {
    val files = LocalContext.current.appContainer.photos
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = row.photo?.let(files::file) ?: row.obverseThumb,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(THUMB).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                objectTitle(row.numistaTitle, row.denomination, row.currency) ?: stringResource(R.string.untitled),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val details = listOfNotNull(row.country, row.year?.toString(), row.condition) + splitTags(row.tags).map { "#$it" }
            if (details.isNotEmpty()) {
                Text(
                    details.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (row.quantity > 1) {
            Spacer(Modifier.width(8.dp))
            Text("×${row.quantity}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private val THUMB = 48.dp
