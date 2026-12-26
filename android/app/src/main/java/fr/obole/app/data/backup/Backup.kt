package fr.obole.app.data.backup

import androidx.room.withTransaction
import fr.obole.app.data.db.CoinNoteEntity
import fr.obole.app.data.db.EurikImportEntity
import fr.obole.app.data.db.ItemEntity
import fr.obole.app.data.db.NumistaLinkEntity
import fr.obole.app.data.db.NumistaSpecsEntity
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.PhotoEntity
import fr.obole.app.data.objects.PhotoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/*
 * Sauvegarde complète (phase A6) : un ZIP avec backup.json (ma collection et mes réglages, hors clé Numista) et
 * photos/. Le catalogue n'y est pas : il vient de l'APK. Les pièces y sont désignées par leur clé du catalogue,
 * stable, et non par leur id, qui dépend de l'installation.
 */

@Serializable
data class BackupItem(
    val id: Long,
    val quantity: Int,
    @SerialName("euro_coin_key") val euroCoinKey: String? = null,
    @SerialName("mint_mark") val mintMark: String? = null,
    @SerialName("euro_type_key") val euroTypeKey: String? = null,
    @SerialName("object_type") val objectType: String,
    val country: String? = null,
    @SerialName("issuer_code") val issuerCode: String? = null,
    val denomination: String? = null,
    val currency: String? = null,
    val year: Int? = null,
    @SerialName("numista_id") val numistaId: Long? = null,
    @SerialName("numista_title") val numistaTitle: String? = null,
    @SerialName("numista_url") val numistaUrl: String? = null,
    @SerialName("obverse_thumb") val obverseThumb: String? = null,
    @SerialName("reverse_thumb") val reverseThumb: String? = null,
    val condition: String? = null,
    @SerialName("acquired_date") val acquiredDate: String? = null,
    @SerialName("acquired_price") val acquiredPrice: Double? = null,
    @SerialName("estimated_value") val estimatedValue: Double? = null,
    @SerialName("storage_location") val storageLocation: String? = null,
    val notes: String? = null,
    val tags: String? = null,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class BackupPhoto(@SerialName("item_id") val itemId: Long, val side: String, val path: String, @SerialName("created_at") val createdAt: Long)

@Serializable
data class BackupCoinNote(
    @SerialName("coin_key") val coinKey: String,
    val condition: String? = null,
    val notes: String? = null,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class BackupEurik(val key: String, val quantity: Int, @SerialName("imported_at") val importedAt: Long)

/** Fiche Numista choisie à la main pour une pièce du catalogue (synchro Numista, A7). */
@Serializable
data class BackupNumistaLink(
    @SerialName("coin_key") val coinKey: String,
    @SerialName("numista_type_id") val numistaTypeId: Long,
    val title: String? = null,
    @SerialName("created_at") val createdAt: Long,
)

/** Caractéristiques lues sur une fiche Numista (une requête du quota chacune). */
@Serializable
data class BackupNumistaSpecs(
    @SerialName("numista_type_id") val numistaTypeId: Long,
    val weight: Double? = null,
    val diameter: Double? = null,
    val composition: String? = null,
    @SerialName("fetched_at") val fetchedAt: Long,
)

@Serializable
data class BackupSettings(@SerialName("include_variants") val includeVariants: Boolean = false)

@Serializable
data class BackupJson(
    val format: Int,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("catalog_version") val catalogVersion: String? = null,
    val settings: BackupSettings = BackupSettings(),
    val items: List<BackupItem> = emptyList(),
    val photos: List<BackupPhoto> = emptyList(),
    @SerialName("coin_notes") val coinNotes: List<BackupCoinNote> = emptyList(),
    @SerialName("eurik_import") val eurikImport: List<BackupEurik> = emptyList(),
    @SerialName("numista_links") val numistaLinks: List<BackupNumistaLink> = emptyList(),
    @SerialName("numista_specs") val numistaSpecs: List<BackupNumistaSpecs> = emptyList(),
)

/** Ce que contient une sauvegarde, montré avant de restaurer. */
data class RestorePlan(
    val backup: BackupJson,
    /** Exemplaires (somme des quantités) qui seront restaurés. */
    val pieces: Int,
    /** Photos présentes dans le ZIP. */
    val photoFiles: Int,
    /** Objets ou notes de pièces absentes du catalogue de cette version de l'appli : non restaurés. */
    val unknownCoins: Int,
)

/** Sauvegarde illisible ou refusée, avec un message lisible. */
class BackupException(message: String, cause: Throwable? = null) : IOException(message, cause)

class Backup(
    private val db: OboleDatabase,
    private val photos: PhotoStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao get() = db.exportDao()

    /** Écrit la sauvegarde dans [out] ; renvoie le nombre de photos incluses. Les photos manquantes sont sautées. */
    suspend fun write(out: OutputStream, settings: BackupSettings, appVersion: String): Int = withContext(Dispatchers.IO) {
        // Lecture dans une transaction : un instantané cohérent même si j'ajoute une pièce pendant ce temps
        val backup = db.withTransaction {
            val coinKeys = db.catalogDao().coinIds().associate { it.id to it.key }
            BackupJson(
                format = FORMAT,
                createdAt = now(),
                appVersion = appVersion,
                catalogVersion = db.catalogDao().version(),
                settings = settings,
                items = dao.items().map { it.item.toBackup(it.item.euroCoinId?.let(coinKeys::get)) },
                photos = dao.photos().map { BackupPhoto(it.itemId, it.side, it.path, it.createdAt) },
                coinNotes = dao.coinNotes().map { BackupCoinNote(it.coinKey, it.condition, it.notes, it.updatedAt) },
                eurikImport = dao.eurikImport().map { BackupEurik(it.key, it.quantity, it.importedAt) },
                numistaLinks = db.numistaDao().links().map { BackupNumistaLink(it.coinKey, it.numistaTypeId, it.title, it.createdAt) },
                numistaSpecs = db.numistaDao().allSpecs().map { BackupNumistaSpecs(it.typeId, it.weight, it.diameter, it.composition, it.fetchedAt) },
            )
        }
        var written = 0
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(JSON_ENTRY))
            zip.write(json.encodeToString(BackupJson.serializer(), backup).toByteArray())
            zip.closeEntry()
            for (path in backup.photos.map { it.path }.distinct()) {
                val file = photos.file(path).takeIf { safePhotoPath(path) && it.isFile } ?: continue
                zip.putNextEntry(ZipEntry(path))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                written++
            }
        }
        written
    }

    /** Lit la sauvegarde (sans rien changer) : contenu et lignes qui ne pourront pas être restaurées. */
    suspend fun plan(open: () -> InputStream?): RestorePlan = withContext(Dispatchers.IO) {
        var backup: BackupJson? = null
        var photoFiles = 0
        readZip(open) { name, stream ->
            when {
                name == JSON_ENTRY -> backup = parse(stream)
                safePhotoPath(name) -> photoFiles++
            }
        }
        val parsed = backup ?: throw BackupException("Ce fichier n'est pas une sauvegarde Obole (backup.json absent).")
        val known = db.catalogDao().coinIds().mapTo(HashSet()) { it.key }
        val unknown = parsed.items.count { it.euroCoinKey != null && it.euroCoinKey !in known } +
            parsed.coinNotes.count { it.coinKey !in known }
        RestorePlan(parsed, parsed.items.sumOf { it.quantity }, photoFiles, unknown)
    }

    /**
     * Remplace toute ma collection par la sauvegarde : objets, photos, états et notes, suivi de l'import Eurik,
     * fiches Numista choisies à la main ; les caractéristiques de fiches Numista sont ajoutées à celles déjà lues.
     * Les photos sont d'abord extraites (noms uniques) ; si la base ne peut pas être écrite, rien n'a changé pour
     * elle et les fichiers extraits seront effacés comme orphelins. Renvoie la sauvegarde restaurée.
     */
    suspend fun restore(open: () -> InputStream?): BackupJson = withContext(Dispatchers.IO) {
        var backup: BackupJson? = null
        readZip(open) { name, stream ->
            when {
                name == JSON_ENTRY -> backup = parse(stream)
                safePhotoPath(name) -> {
                    val target = photos.file(name)
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, "${target.name}.part")
                    tmp.outputStream().use { stream.copyTo(it) }
                    if (!tmp.renameTo(target)) throw BackupException("Photo impossible à écrire : $name")
                }
            }
        }
        val parsed = backup ?: throw BackupException("Ce fichier n'est pas une sauvegarde Obole (backup.json absent).")
        val previousPaths = db.objectDao().photoPaths()
        db.withTransaction {
            val ids = db.catalogDao().coinIds().associate { it.key to it.id }
            val items = parsed.items.mapNotNull { item ->
                val coinId = item.euroCoinKey?.let { ids[it] ?: return@mapNotNull null }
                item.toEntity(coinId)
            }
            val itemIds = items.mapTo(HashSet()) { it.id }
            dao.clearPhotos()
            dao.clearItems()
            dao.clearCoinNotes()
            dao.clearEurikImport()
            dao.insertItems(items)
            dao.insertPhotos(
                parsed.photos.filter { it.itemId in itemIds && safePhotoPath(it.path) && photos.file(it.path).isFile }
                    .distinctBy { it.itemId to it.side }
                    .map { PhotoEntity(itemId = it.itemId, side = it.side, path = it.path, createdAt = it.createdAt) },
            )
            dao.insertCoinNotes(
                parsed.coinNotes.mapNotNull { note ->
                    ids[note.coinKey]?.let { CoinNoteEntity(it, note.condition, note.notes, note.updatedAt) }
                },
            )
            dao.insertEurikImport(parsed.eurikImport.map { EurikImportEntity(it.key, it.quantity, it.importedAt) })
            db.numistaDao().clearLinks()
            db.numistaDao().insertLinks(parsed.numistaLinks.map { NumistaLinkEntity(it.coinKey, it.numistaTypeId, it.title, it.createdAt) })
            // Cache par fiche, indépendant de la collection : ajouté à celui du téléphone, jamais vidé
            db.numistaDao().putSpecs(parsed.numistaSpecs.map { NumistaSpecsEntity(it.numistaTypeId, it.weight, it.diameter, it.composition, it.fetchedAt) })
        }
        // Photos de la collection remplacée, que la sauvegarde ne reprend pas
        val kept = db.objectDao().photoPaths().toSet()
        previousPaths.filter { it !in kept }.forEach(photos::delete)
        parsed
    }

    private fun parse(stream: InputStream): BackupJson {
        val backup = try {
            json.decodeFromString(BackupJson.serializer(), stream.readBytes().decodeToString())
        } catch (e: SerializationException) {
            throw BackupException("Sauvegarde illisible (backup.json).", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException("Sauvegarde illisible (backup.json).", e)
        }
        if (backup.format > FORMAT) throw BackupException("Sauvegarde faite par une version plus récente d'Obole : mets l'appli à jour.")
        return backup
    }

    /** Parcourt le ZIP ; [onEntry] lit l'entrée courante. Les autres entrées sont ignorées. */
    private inline fun readZip(open: () -> InputStream?, onEntry: (String, InputStream) -> Unit) {
        val input = open() ?: throw BackupException("Fichier illisible.")
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) onEntry(entry.name, zip)
                    zip.closeEntry()
                }
            }
        } catch (e: java.util.zip.ZipException) {
            throw BackupException("Ce fichier n'est pas un ZIP valide.", e)
        }
    }

    companion object {
        const val FORMAT = 1
        const val JSON_ENTRY = "backup.json"
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

        /** « photos/<nom>.jpg » seulement : jamais un chemin qui sortirait du dossier des photos. */
        private val PHOTO_PATH = Regex("""${PhotoStore.DIR}/[A-Za-z0-9_-][A-Za-z0-9._-]*\.jpg""")

        fun safePhotoPath(path: String) = PHOTO_PATH.matches(path) && ".." !in path
    }
}

private fun ItemEntity.toBackup(coinKey: String?) = BackupItem(
    id = id, quantity = quantity, euroCoinKey = coinKey, mintMark = mintMark, euroTypeKey = euroTypeKey,
    objectType = objectType, country = country, issuerCode = issuerCode, denomination = denomination,
    currency = currency, year = year, numistaId = numistaId, numistaTitle = numistaTitle, numistaUrl = numistaUrl,
    obverseThumb = obverseThumb, reverseThumb = reverseThumb, condition = condition, acquiredDate = acquiredDate,
    acquiredPrice = acquiredPrice, estimatedValue = estimatedValue, storageLocation = storageLocation, notes = notes,
    tags = tags, createdAt = createdAt, updatedAt = updatedAt,
)

private fun BackupItem.toEntity(coinId: Long?) = ItemEntity(
    id = id, quantity = quantity, euroCoinId = coinId, mintMark = mintMark, euroTypeKey = euroTypeKey,
    objectType = objectType, country = country, issuerCode = issuerCode, denomination = denomination,
    currency = currency, year = year, numistaId = numistaId, numistaTitle = numistaTitle, numistaUrl = numistaUrl,
    obverseThumb = obverseThumb, reverseThumb = reverseThumb, condition = condition, acquiredDate = acquiredDate,
    acquiredPrice = acquiredPrice, estimatedValue = estimatedValue, storageLocation = storageLocation, notes = notes,
    tags = tags, createdAt = createdAt, updatedAt = updatedAt,
)
