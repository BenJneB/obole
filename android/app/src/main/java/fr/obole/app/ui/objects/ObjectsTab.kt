package fr.obole.app.ui.objects

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.db.Condition
import fr.obole.app.data.db.ObjectRow
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.objects.CoinSection
import fr.obole.app.data.objects.ObjectDraft
import fr.obole.app.data.objects.ObjectFilters
import fr.obole.app.data.objects.ObjectSort
import fr.obole.app.data.objects.objectTitle
import fr.obole.app.data.objects.splitTags
import fr.obole.app.ui.Choice
import fr.obole.app.ui.CoinThumb
import fr.obole.app.ui.roundImage
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json

/** Écran affiché par l'onglet : liste, recherche Numista ou fiche (avec la fiche en cours, à part). */
private enum class Screen { List, Search, Edit }

/**
 * Fiche ouverte : saisie en cours, fiche à l'ouverture (abandon sans question si rien n'a changé), photos
 * enregistrées à l'ouverture (effacées si remplacées). [fromSearch] : ouverte depuis la recherche Numista, où
 * l'abandon ramène.
 */
@Serializable
private data class Editing(
    val draft: ObjectDraft,
    val initial: ObjectDraft,
    val original: Map<String, String>,
    val fromSearch: Boolean = false,
)

private val json = Json { ignoreUnknownKeys = true }

/** État sauvegardé (rotation, mort du processus) en JSON. */
private fun <T> jsonSaver(serializer: KSerializer<T>) = Saver<T, String>(
    save = { json.encodeToString(serializer, it) },
    restore = { json.decodeFromString(serializer, it) },
)

private val EditingSaver = jsonSaver(Editing.serializer().nullable)
private val SearchSaver = jsonSaver(SearchState.serializer())
private val FiltersSaver = jsonSaver(ObjectFilters.serializer())

/**
 * Onglets Pièces et Billets ([objectType]) : liste avec recherche, filtres et tri ; ajout par recherche Numista
 * ou saisie libre ; fiche avec photos. Retour : recherche → liste ; fiche → liste, ou recherche (résultats gardés)
 * si elle en vient et n'a été ni enregistrée ni supprimée. Pièces : deux sections, euro de collection et autres
 * pays (CoinSection).
 */
@Composable
fun ObjectsTab(objectType: String, openId: Long? = null, onOpened: () -> Unit = {}) {
    val repo = LocalContext.current.appContainer.objects
    val scope = rememberCoroutineScope()
    var screen by rememberSaveable { mutableStateOf(Screen.List) }
    var coinSection by rememberSaveable { mutableStateOf(CoinSection.Euro) }
    val section = coinSection.takeIf { objectType == ObjectType.COIN }
    var editing by rememberSaveable(stateSaver = EditingSaver) { mutableStateOf<Editing?>(null) }
    var search by rememberSaveable(stateSaver = SearchSaver) { mutableStateOf(SearchState()) }
    // Défilement de la liste et des résultats gardé pendant qu'une fiche est ouverte
    val screens = rememberSaveableStateHolder()

    fun edit(draft: ObjectDraft, original: Map<String, String> = emptyMap(), fromSearch: Boolean = false) {
        editing = Editing(draft, draft, original, fromSearch)
        screen = Screen.Edit
    }

    // Recherche vidée en revenant à la liste : ses résultats ne servent qu'au retour depuis une fiche
    fun showList() {
        search = SearchState()
        screens.removeState(Screen.Search.name)
        screen = Screen.List
    }

    fun closeEditor(done: Boolean) {
        if (!done && editing?.fromSearch == true) screen = Screen.Search else showList()
        editing = null
    }

    BackHandler(enabled = screen == Screen.Search, onBack = ::showList)
    // Fiche demandée depuis un autre onglet (records des Stats) : ouverte une fois, puis la demande est effacée.
    // Une saisie en cours non enregistrée reste affichée plutôt que d'être perdue.
    LaunchedEffect(openId) {
        val id = openId ?: return@LaunchedEffect
        val open = editing
        if (open != null && open.draft != open.initial) {
            screen = Screen.Edit
        } else {
            repo.draft(id)?.let { draft ->
                if (objectType == ObjectType.COIN) coinSection = CoinSection.of(draft.currency)
                edit(draft, draft.photos)
            }
        }
        onOpened()
    }
    val current = editing
    when {
        screen == Screen.Search -> screens.SaveableStateProvider(Screen.Search.name) {
            NumistaSearch(
                objectType = objectType,
                section = section,
                state = search,
                onState = { search = it },
                onPick = { edit(it, fromSearch = true) },
                onOpen = { id -> scope.launch { repo.draft(id)?.let { edit(it, it.photos, fromSearch = true) } } },
                onDone = ::showList,
            )
        }
        screen == Screen.Edit && current != null -> ObjectEditor(
            draft = current.draft,
            initial = current.initial,
            original = current.original,
            onChange = { editing = current.copy(draft = it) },
            onClose = ::closeEditor,
        )
        else -> screens.SaveableStateProvider(Screen.List.name) {
            ObjectList(
                objectType = objectType,
                section = section,
                onSection = { coinSection = it },
                onAdd = { screen = Screen.Search },
                onOpen = { id -> scope.launch { repo.draft(id)?.let { edit(it, it.photos) } } },
            )
        }
    }
}

/** Liste d'une nature d'objets ; [section] : section des pièces affichée (null pour les billets). */
@Composable
private fun ObjectList(objectType: String, section: CoinSection?, onSection: (CoinSection) -> Unit, onAdd: () -> Unit, onOpen: (Long) -> Unit) {
    val repo = LocalContext.current.appContainer.objects
    val rows by remember(objectType) { repo.objects(objectType) }.collectAsStateWithLifecycle(initialValue = null)
    val tags by remember(objectType) { repo.tags(objectType) }.collectAsStateWithLifecycle(initialValue = emptyList())
    // Filtres propres à chaque section : changer de section repart d'une liste complète
    var filters by rememberSaveable(section, stateSaver = FiltersSaver) { mutableStateOf(ObjectFilters()) }
    if (section != null) SectionSelector(section, onSection)
    val all = remember(rows, section) { rows?.let { list -> if (section == null) list else list.filter(section::keeps) } } ?: return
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
        val empty = when {
            objectType == ObjectType.BANKNOTE -> R.string.no_banknotes
            section == CoinSection.Euro -> R.string.no_euro_collector
            else -> R.string.no_coins
        }
        Text(stringResource(empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            ObjectListRow(row, round = roundImage(objectType), onClick = { onOpen(row.id) })
            HorizontalDivider()
        }
    }
}

/** Choix de la section de l'onglet Pièces : euro de collection ou autres pays. */
@Composable
private fun SectionSelector(section: CoinSection, onSection: (CoinSection) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        CoinSection.entries.forEachIndexed { index, entry ->
            SegmentedButton(
                selected = entry == section,
                onClick = { onSection(entry) },
                shape = SegmentedButtonDefaults.itemShape(index, CoinSection.entries.size),
            ) {
                val label = when (entry) {
                    CoinSection.Euro -> R.string.section_euro_collector
                    CoinSection.World -> R.string.section_world
                }
                Text(stringResource(label))
            }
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
private fun ObjectListRow(row: ObjectRow, round: Boolean, onClick: () -> Unit) {
    val files = LocalContext.current.appContainer.photos
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Ma photo (pas forcément cadrée sur la pièce) : coins arrondis ; image Numista : selon [round]
        CoinThumb(row.photo?.let(files::file) ?: row.obverseThumb, THUMB, description = null, round = round && row.photo == null)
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
