package fr.obole.app.data.objects

import androidx.room.withTransaction
import fr.obole.app.data.db.ItemEntity
import fr.obole.app.data.db.ObjectRow
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.PhotoEntity
import fr.obole.app.data.numista.NumistaClient
import fr.obole.app.data.db.NumistaSpecsEntity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Ce qu'on sait déjà d'une fiche Numista avant de l'ajouter : objets existants, pièce du catalogue euro. */
data class NumistaMatches(val existing: List<ItemEntity>, val catalogKind: String?)

/**
 * Autres pièces et billets (onglets Pièces et Billets) : seul point d'écriture de ces objets et de leurs photos.
 * Les fichiers des photos remplacées ou supprimées sont effacés après l'écriture en base.
 */
class ObjectRepository(
    private val db: OboleDatabase,
    private val photos: PhotoStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao get() = db.objectDao()
    private val numista get() = db.numistaDao()

    fun objects(objectType: String): Flow<List<ObjectRow>> = dao.objects(objectType)

    /** Tags déjà utilisés pour cette nature d'objet, triés (suggestions de l'éditeur, filtre). */
    fun tags(objectType: String): Flow<List<String>> = dao.tags(objectType).map { rows ->
        rows.flatMap(::splitTags).distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
    }

    /** La fiche d'un objet enregistré, avec ses photos ; null s'il n'existe plus. */
    suspend fun draft(id: Long): ObjectDraft? {
        val item = dao.item(id) ?: return null
        return ObjectDraft.from(item, dao.photos(id).associate { it.side to it.path }, item.numistaId?.let { numista.specs(it) })
    }

    /**
     * Enregistre la fiche (création si id = 0) et ses photos ; renvoie l'id. [original] : photos enregistrées à
     * l'ouverture de la fiche, dont les fichiers remplacés ou retirés sont effacés.
     */
    suspend fun save(draft: ObjectDraft, original: Map<String, String> = emptyMap()): Long {
        val time = now()
        val id = db.withTransaction {
            val id = if (draft.id == 0L) {
                dao.insert(draft.toEntity(createdAt = time, updatedAt = time))
            } else {
                dao.update(draft.toEntity(createdAt = dao.item(draft.id)?.createdAt ?: time, updatedAt = time))
                draft.id
            }
            draft.specs?.let { numista.putSpecs(listOf(it)) }
            val stored = dao.photos(id).associateBy { it.side }
            for (side in ObjectDraft.SIDES) {
                val path = draft.photos[side]
                val previous = stored[side]
                when {
                    path == null -> dao.deletePhoto(id, side)
                    // Remplacement : même ligne (index unique itemId + side)
                    previous?.path != path -> dao.upsertPhoto(PhotoEntity(previous?.id ?: 0, id, side, path, time))
                }
            }
            id
        }
        original.values.filter { it !in draft.photos.values }.forEach(photos::delete)
        return id
    }

    /** Saisie abandonnée : efface les photos prises pendant la saisie, garde celles déjà enregistrées. */
    fun discard(draft: ObjectDraft, original: Map<String, String> = emptyMap()) {
        draft.photos.values.filter { it !in original.values }.forEach(photos::delete)
    }

    /** Supprime l'objet, ses photos en base (cascade) et leurs fichiers. */
    suspend fun delete(id: Long) {
        val paths = db.withTransaction {
            val paths = dao.photos(id).map { it.path }
            dao.delete(id)
            paths
        }
        paths.forEach(photos::delete)
    }

    suspend fun addCopy(id: Long) = dao.addCopy(id, now())

    /** Doublons d'une fiche Numista : objets déjà reliés, et pièce du catalogue euro de même N#. */
    suspend fun matches(numistaId: Long) = NumistaMatches(dao.byNumistaId(numistaId), dao.catalogKind(numistaId))

    /** Fiches Numista dont le poids et le diamètre restent à lire (bouton « Compléter » de l'écran Stats). */
    fun specsMissing() = dao.specsMissing()

    /**
     * Lit sur Numista le poids, le diamètre et le métal de chaque fiche de [numistaIds] (une requête chacune) et les
     * enregistre par fiche, par lots de [SPECS_BATCH] (appli tuée en route : peu de perdu). Fiche disparue (404) : lue
     * sans caractéristiques. S'arrête à la première
     * autre erreur (quota, réseau) : ce qui est lu reste enregistré, la suite se fera plus tard. [onProgress] (fait,
     * total).
     */
    suspend fun fillSpecs(numistaIds: List<Long>, client: NumistaClient, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        val read = mutableListOf<NumistaSpecsEntity>()
        // Par lots : chaque écriture fait recalculer les écrans ouverts. Même après une erreur ou une annulation
        suspend fun store() = withContext(NonCancellable) {
            if (read.isNotEmpty()) numista.putSpecs(read.toList())
            read.clear()
        }
        try {
            numistaIds.forEachIndexed { index, id ->
                onProgress(index, numistaIds.size)
                // Fiche disparue (404) : marquée lue, sans caractéristiques, pour ne pas bloquer les suivantes
                read += NumistaSpecsEntity.of(id, client.typeOrNull(id), now())
                if (read.size >= SPECS_BATCH) store()
            }
            onProgress(numistaIds.size, numistaIds.size)
        } finally {
            store()
        }
    }

    /** Photos sans objet, de plus d'un jour : effacées (au démarrage). */
    suspend fun deleteOrphanPhotos(): Int = photos.deleteOrphans(dao.photoPaths().toSet())

    private companion object {
        const val SPECS_BATCH = 10
    }
}
