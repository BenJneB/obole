package fr.obole.app.ui

import android.app.Activity
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.backup.backupDue
import kotlinx.coroutines.flow.combine
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.obole.app.data.db.ObjectType
import fr.obole.app.ui.commemo.CommemoTab
import fr.obole.app.ui.euro.EuroTab
import fr.obole.app.ui.objects.ObjectsTab
import fr.obole.app.ui.stats.StatsScreen

/**
 * Racine de l'interface : 5 onglets (navigation simple, sans bibliothèque, comme FreeDrop) et les réglages,
 * ouverts par l'engrenage en haut à droite ; le retour depuis les réglages ramène à l'onglet d'où on venait.
 * Le retour reste d'abord à l'onglet courant (fiche → liste, pays → liste des pays...) : ses BackHandler sont
 * composés après celui-ci, donc prioritaires.
 * Le retour depuis un autre onglet ramène à l'onglet Euro avant de quitter l'appli.
 */
private const val EXIT_DELAY_MS = 2000L

@Composable
fun AppRoot() {
    var tabName by rememberSaveable { mutableStateOf(Tab.Default.name) }
    var fromTab by rememberSaveable { mutableStateOf(Tab.Default.name) }
    // Fiche à ouvrir dans l'onglet Pièces ou Billets, demandée depuis un autre onglet (records des Stats)
    var openObject by rememberSaveable { mutableStateOf<Long?>(null) }
    val tab = Tab.fromName(tabName)
    val stateHolder = rememberSaveableStateHolder()
    val container = LocalContext.current.appContainer
    val settingsLabel = stringResource(R.string.tab_settings)
    val backupDue by remember {
        combine(container.settings.lastBackup, container.database.exportDao().itemCount()) { last, items ->
            backupDue(last, items, System.currentTimeMillis())
        }
    }.collectAsStateWithLifecycle(initialValue = false)
    BackHandler(enabled = tab != Tab.Default) { tabName = if (tab == Tab.Settings) fromTab else Tab.Default.name }
    // Onglet Euro, rien d'ouvert : un premier retour prévient, un second dans les 2 s quitte l'appli
    val context = LocalContext.current
    val exitHint = stringResource(R.string.exit_hint)
    var lastBack by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = tab == Tab.Default) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBack < EXIT_DELAY_MS) {
            (context as? Activity)?.finish()
        } else {
            lastBack = now
            Toast.makeText(context, exitHint, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.bar.forEach { item ->
                    NavigationBarItem(
                        selected = item == tab,
                        onClick = { tabName = item.name },
                        icon = { Text(item.glyph, fontSize = 22.sp) },
                        label = { Text(stringResource(item.label)) },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(tab.title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(
                    onClick = {
                        if (tab == Tab.Settings) {
                            tabName = fromTab
                        } else {
                            fromTab = tab.name
                            tabName = Tab.Settings.name
                        }
                    },
                ) {
                    val color = if (tab == Tab.Settings) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    val gear = @Composable {
                        Text(Tab.Settings.glyph, fontSize = 24.sp, color = color, modifier = Modifier.semantics { contentDescription = settingsLabel })
                    }
                    // Rappel discret : pastille sur l'engrenage quand une sauvegarde est due
                    if (backupDue) BadgedBox(badge = { Badge() }) { gear() } else gear()
                }
            }
            // Chaque onglet garde son état (fiche en cours, filtres, pays ouvert) quand on passe à un autre
            stateHolder.SaveableStateProvider(tab.name) {
                when (tab) {
                    Tab.Euro -> EuroTab()
                    Tab.Commemo -> CommemoTab()
                    Tab.Coins -> ObjectsTab(ObjectType.COIN, openObject) { openObject = null }
                    Tab.Banknotes -> ObjectsTab(ObjectType.BANKNOTE, openObject) { openObject = null }
                    Tab.Stats -> StatsScreen(onOpenObject = { id, type ->
                        openObject = id
                        tabName = (if (type == ObjectType.BANKNOTE) Tab.Banknotes else Tab.Coins).name
                    })
                    Tab.Settings -> SettingsTab()
                }
            }
        }
    }
}
