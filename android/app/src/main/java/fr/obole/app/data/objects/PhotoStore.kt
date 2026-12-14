package fr.obole.app.data.objects

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Photos des objets : fichiers JPEG dans filesDir/photos/ (exclu de la sauvegarde Android : backup_rules.xml),
 * désignés par leur chemin relatif à filesDir (« photos/<uuid>.jpg »), comme dans Obole v1.
 * Une photo prise ou choisie est réduite à [MAX_SIDE] px et redressée d'après l'EXIF : quelques centaines de Ko
 * au lieu de plusieurs Mo.
 */
class PhotoStore(private val filesDir: File, private val cacheDir: File, private val now: () -> Long = System::currentTimeMillis) {

    fun file(path: String): File = File(filesDir, path)

    /** Fichier où l'appareil photo écrit la prise de vue (partagé par FileProvider, res/xml/file_paths.xml). */
    fun captureFile(): File = File(cacheDir, CAPTURE_DIR).apply { mkdirs() }.resolve("capture.jpg")

    /**
     * Enregistre une image lue par [open] (appelé plusieurs fois : dimensions, EXIF, image) ; renvoie son chemin
     * relatif. IOException si l'image est illisible.
     */
    fun save(open: () -> InputStream?): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Image illisible")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw IOException("Image illisible")
        val rotation = open()?.use { ExifInterface(it).rotationDegrees } ?: 0
        val scale = min(1f, MAX_SIDE.toFloat() / max(decoded.width, decoded.height))
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotation.toFloat())
        }
        val bitmap = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        val path = "$DIR/${UUID.randomUUID()}.jpg"
        val target = file(path)
        target.parentFile?.mkdirs()
        target.outputStream().use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)) throw IOException("Écriture impossible") }
        return path
    }

    fun delete(path: String) {
        // Seulement dans photos/ : un chemin venu d'ailleurs (sauvegarde restaurée, A6) ne doit rien effacer d'autre
        if (path.startsWith("$DIR/") && ".." !in path) file(path).delete()
    }

    /**
     * Supprime les photos qu'aucun objet n'utilise (prises pendant une saisie abandonnée, appli tuée...). Seulement
     * celles de plus d'un jour : une saisie en cours garde les siennes.
     */
    fun deleteOrphans(used: Set<String>): Int {
        val limit = now() - ORPHAN_AGE_MS
        return File(filesDir, DIR).listFiles().orEmpty()
            .filter { it.isFile && "$DIR/${it.name}" !in used && it.lastModified() < limit }
            .count { it.delete() }
    }

    companion object {
        const val DIR = "photos"
        const val CAPTURE_DIR = "camera"
        const val MAX_SIDE = 1600
        private const val QUALITY = 85
        private const val ORPHAN_AGE_MS = 24L * 3600 * 1000
    }
}
