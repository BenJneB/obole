package fr.obole.app

import android.app.Application
import android.content.Context
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.util.concurrent.TimeUnit
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.settings.AppSettings
import fr.obole.app.data.settings.settingsDataStore
import fr.obole.app.data.settings.Secrets
import fr.obole.app.data.settings.secretsDataStore
import fr.obole.app.data.numista.NumistaClient
import fr.obole.app.data.numista.RoomNumistaCache
import fr.obole.app.data.numista.NumistaSync
import fr.obole.app.data.stats.WorldMap
import fr.obole.app.data.backup.Backup
import fr.obole.app.data.export.CollectionExport
import fr.obole.app.data.objects.ObjectRepository
import fr.obole.app.data.objects.PhotoStore
import java.time.YearMonth
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.eurik.EurikDbImporter
import fr.obole.app.data.eurik.EurikImporter
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Application : porte le petit conteneur de dépendances et charge le catalogue au démarrage. */
class OboleApp : Application(), SingletonImageLoader.Factory {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.loadCatalog()
        container.cleanPhotos()
    }

    /**
     * Vignettes Numista : gardées dans un cache disque dédié (hors sauvegarde Android), relues sans réseau une fois
     * téléchargées. 750 commémos ≈ 10 Mo ; la limite laisse de la place aux pièces courantes, aux autres objets et
     * aux photos originales ouvertes en grand dans les panneaux (~0,5 Mo chacune).
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.httpClient })) }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("thumbnails").toOkioPath()).maxSizeBytes(THUMBNAILS_CACHE).build() }
        .build()

    private companion object {
        const val THUMBNAILS_CACHE = 200L * 1024 * 1024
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
    /** Client HTTP partagé, construit au premier usage (hors du thread principal). */
    val httpClient by lazy { OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build() }
    val settings = AppSettings(context.settingsDataStore)
    val collection = CollectionRepository(database, settings.includeVariants)
    val eurikImporter = EurikImporter(database, collection)
    val eurikDbImporter = EurikDbImporter(database, collection)
    val secrets = Secrets(context.secretsDataStore, BuildConfig.NUMISTA_API_KEY)
    val photos = PhotoStore(context.filesDir, context.cacheDir)
    val objects = ObjectRepository(database, photos)
    val export = CollectionExport(database)
    val backup = Backup(database, photos)
    val numista = NumistaClient(
        http = { httpClient },
        apiKey = secrets::numistaKeyNow,
        onRequest = { settings.countNumistaRequest(currentMonth()) },
        cache = RoomNumistaCache(database.numistaDao()),
    )
    val numistaSync = NumistaSync(database, numista)
    /** Carte du monde de l'écran Stats (~360 Ko), lue au premier usage, hors du thread principal. */
    val worldMap: Deferred<WorldMap> by lazy {
        appScope.async { context.assets.open(WorldMap.ASSET).reader().use { WorldMap.parse(it.readText()) } }
    }
    private val catalogLoader = CatalogLoader(database) {
        context.assets.open(CatalogLoader.ASSET).reader()
    }

    /** Erreur du dernier chargement du catalogue (affichée par l'onglet Euro), null si tout va bien. */
    private val _catalogError = MutableStateFlow<String?>(null)
    val catalogError: StateFlow<String?> = _catalogError

    /** Photos abandonnées (saisie interrompue) : effacées en fond. */
    fun cleanPhotos() {
        appScope.launch(Dispatchers.IO) {
            objects.deleteOrphanPhotos().takeIf { it > 0 }?.let { Log.i("OboleApp", "$it photo(s) orpheline(s) effacée(s)") }
        }
    }

    /** Chargement du catalogue en cours ou fini : la restauration l'attend (pièces désignées par leur clé). */
    private var catalogJob: Job? = null

    fun loadCatalog() {
        catalogJob = appScope.launch(Dispatchers.IO) {
            _catalogError.value = runCatching { catalogLoader.load() }
                .onSuccess { Log.i("OboleApp", "Catalogue : $it") }
                .exceptionOrNull()?.let { "Catalogue illisible : ${it.message}" }
        }
    }

    suspend fun awaitCatalog() {
        catalogJob?.join()
    }
}

/** Mois courant (AAAA-MM), unité du quota Numista. */
fun currentMonth(): String = YearMonth.now().toString()

val Context.appContainer: AppContainer
    get() = (applicationContext as OboleApp).container
