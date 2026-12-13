package fr.obole.app.data.eurik

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.OboleDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Contrôle local sur MES exports Eurik (data/eurik, non versionné) : ignoré ailleurs, notamment en CI.
 * Écrit les cellules lues (app/build/eurik-real/) pour comparaison avec xlrd, et le bilan de l'import contre le
 * catalogue livré dans l'APK. Aucune donnée de ma collection n'entre dans le dépôt.
 */
@RunWith(RobolectricTestRunner::class)
class RealEurikFilesTest {
    private val directory = File("../../data/eurik")
    private val out = File("build/eurik-real").apply { mkdirs() }

    private fun escape(text: String) = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\r", "\\r").replace("\n", "\\n")

    private fun latest(prefix: String) =
        directory.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(".xls") }?.maxByOrNull { it.name }

    @Test
    fun `mes exports se lisent et s'importent`() = runBlocking {
        val files = listOfNotNull(latest("RegCoins_"), latest("CommCoins_"))
        assumeTrue("pas d'exports Eurik dans ${directory.absolutePath}", files.size == 2)

        for (file in files) {
            val sheet = XlsReader.readFirstSheet(file.readBytes())
            File(out, "${file.nameWithoutExtension}.tsv").writeText(
                sheet.joinToString("\n") { row -> row.joinToString("\t") { escape(it?.toString() ?: "") } },
            )
        }

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()
        try {
            CatalogLoader(db) { context.assets.open(CatalogLoader.ASSET).reader() }.load()
            val importer = EurikImporter(db, CollectionRepository(db))
            val parser = importer.parser()
            val plan = importer.plan(files.map { parser.parse(it.name, it.readBytes()) })
            val report = buildString {
                appendLine("lignes reconnues : ${plan.changes.size}, à créer : ${plan.new.size}, pièces : ${plan.piecesToAdd}")
                appendLine("inconnues (${plan.unknown.size}) :")
                plan.unknown.forEach { appendLine("  $it") }
                appendLine("ignorées (${plan.skipped.size}) :")
                plan.skipped.groupingBy { it.reason }.eachCount().forEach { (reason, n) -> appendLine("  $n × $reason") }
            }
            File(out, "import-plan.txt").writeText(report)
            println(report)
            assertTrue(plan.changes.isNotEmpty())
        } finally {
            db.close()
        }
    }
}
