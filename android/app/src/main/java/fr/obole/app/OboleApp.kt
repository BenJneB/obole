package fr.obole.app

import android.app.Application
import android.content.Context
import android.util.Log
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.settings.AppSettings
import fr.obole.app.data.settings.settingsDataStore
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.eurik.EurikImporter
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Application : porte le petit conteneur de dépendances et charge le catalogue au démarrage. */
class OboleApp : Application() {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.loadCatalog()
    }
}

/** Dépendances de l'appli, créées une seule fois par processus (pas de bibliothèque d'injection). */
class AppContainer(context: Context) {
    /** Tâches sans écran ; une tâche qui échoue est journalisée au lieu de tuer l'appli. */
    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.w("OboleApp", "Tâche de fond échouée", e) },
    )
    val database = OboleDatabase.create(context)
    val settings = AppSettings(context.settingsDataStore)
    val collection = CollectionRepository(database, settings.includeVariants)
    val eurikImporter = EurikImporter(database, collection)
    private val catalogLoader = CatalogLoader(database) {
        context.assets.open(CatalogLoader.ASSET).reader()
    }

    /** Erreur du dernier chargement du catalogue (affichée par l'onglet Euro), null si tout va bien. */
    private val _catalogError = MutableStateFlow<String?>(null)
    val catalogError: StateFlow<String?> = _catalogError

    fun loadCatalog() {
        appScope.launch(Dispatchers.IO) {
            _catalogError.value = runCatching { catalogLoader.load() }
                .onSuccess { Log.i("OboleApp", "Catalogue : $it") }
                .exceptionOrNull()?.let { "Catalogue illisible : ${it.message}" }
        }
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as OboleApp).container
