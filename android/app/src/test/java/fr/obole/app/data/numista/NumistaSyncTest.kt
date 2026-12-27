package fr.obole.app.data.numista

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.obole.app.data.catalog.CatalogLoader
import fr.obole.app.data.collection.CollectionRepository
import fr.obole.app.data.db.ItemEntity
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.db.OboleDatabase
import fr.obole.app.data.db.SyncRow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.int
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Synchro Obole → Numista sur une base en mémoire et un faux Numista qui garde ce qu'on lui envoie. */
@RunWith(RobolectricTestRunner::class)
class NumistaSyncTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, OboleDatabase::class.java).allowMainThreadQueries().build()

    /** Ma collection sur le faux Numista : (fiche, millésime, quantité). */
    private val remote = mutableListOf<Triple<Long, Long?, Int>>()
    private val paths = mutableListOf<String>()
    private var declaredExtra = 0

    private val http = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            paths += "${request.method} $path"
            val body = when {
                path == "/v3/oauth_token" -> """{"access_token":"t","expires_in":3600,"user_id":1}"""
                path == "/v3/types/7/issues" ->
                    """[{"id":70,"year":2006,"gregorian_year":2006,"mint_letter":"A"},{"id":71,"year":2006,"gregorian_year":2006,"mint_letter":"D"}]"""
                path.endsWith("/issues") -> "[]"
                request.method == "POST" -> {
                    val sent = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
                    remote += Triple(sent.getValue("type").jsonPrimitive.long, sent["issue"]?.jsonPrimitive?.longOrNull, sent.getValue("quantity").jsonPrimitive.int)
                    """{"id":${remote.size}}"""
                }
                else -> remote.mapIndexed { i, (type, issue, quantity) ->
                    """{"id":$i,"quantity":$quantity,"type":{"id":$type,"title":"x"}""" + (issue?.let { ""","issue":{"id":$it}""" } ?: "") + "}"
                }.joinToString(",", """{"item_count":${remote.size + declaredExtra},"items":[""", "]}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        },
    ).build()
    private val sync = NumistaSync(db, NumistaClient(http = { http }, apiKey = { "k" }, pause = {}), now = { 5L })

    @After
    fun tearDown() = db.close()

    private fun fill() = runBlocking {
        CatalogLoader(db) {
            """
            {"format":1,"version":"t","countries":[{"code":"DE","name":"Allemagne","numista_issuer":"allemagne","order":0}],
             "series":[{"key":"DE:2002","country":"DE","label":"Aigle","year_from":2002,"year_to":2002,"variant":false}],
             "coins":[
              {"key":"R:DE:2002:2002:200","kind":"regular","country":"DE","year":2002,"cents":200,"series":"DE:2002","numista_type_id":112,
               "mints":[{"mark":"A","numista_issue_id":775},{"mark":"D","numista_issue_id":5076}]},
              {"key":"R:DE:2002:2002:100","kind":"regular","country":"DE","year":2002,"cents":100,"series":"DE:2002","numista_type_id":111,"numista_issue_id":774},
              {"key":"C:DE:2006:sh","kind":"commemorative","country":"DE","year":2006,"cents":200,"title":"Schleswig","numista_type_id":7},
              {"key":"C:DE:2013:mb","kind":"commemorative","country":"DE","year":2013,"cents":200,"title":"Maulbronn"}]}
            """.trimIndent().reader()
        }.load()
        val euro = CollectionRepository(db, now = { 0L })
        fun id(key: String) = runBlocking { db.catalogDao().coin(key)!!.id }
        euro.adjust(id("R:DE:2002:2002:200"), "A", 2)
        euro.setCondition(id("R:DE:2002:2002:200"), "SUP")
        euro.adjust(id("R:DE:2002:2002:200"), null, 1)
        euro.adjust(id("R:DE:2002:2002:100"), null, 1)
        euro.adjust(id("C:DE:2006:sh"), "D", 1)
        euro.adjust(id("C:DE:2006:sh"), null, 1)
        euro.adjust(id("C:DE:2013:mb"), null, 1)
        db.exportDao().insertItems(
            listOf(
                ItemEntity(quantity = 1, objectType = ObjectType.BANKNOTE, numistaId = 42, numistaTitle = "100 Francs", condition = "TTB", createdAt = 0, updatedAt = 0),
                ItemEntity(quantity = 1, country = "Suisse", denomination = "5 francs", createdAt = 0, updatedAt = 0),
            ),
        )
    }

    private fun PushPlan.keys() = lines.map { Triple(it.typeId, it.issueId, it.quantity) to it.grade }.toSet()

    @Test
    fun `plan, envoi complet, puis relance qui n'envoie rien`() = runBlocking {
        fill()
        val cost = sync.prepareCost()
        assertTrue(paths.isEmpty()) // estimer ne coûte rien
        val plan = sync.prepare()
        assertEquals(paths.size, cost)
        assertEquals(2, sync.prepareCost()) // millésimes lus : jeton et collection seulement
        assertEquals(
            setOf(
                Triple(112L, 775L, 2) to "xf", // atelier A connu, état de la pièce
                Triple(112L, null, 1) to "xf", // lettre inconnue alors que Numista distingue les ateliers
                Triple(111L, 774L, 1) to null, // pièce sans atelier : son millésime
                Triple(7L, 71L, 1) to null, // commémo : millésime de son année et de sa lettre
                Triple(7L, null, 1) to null, // commémo sans lettre, plusieurs ateliers ce millésime-là
                Triple(42L, null, 1) to "vf", // billet avec N#
            ),
            plan.keys(),
        )
        assertEquals(listOf(UnlinkedReason.NO_TYPE, UnlinkedReason.NO_NUMISTA_ID), plan.unlinked.map { it.reason })
        assertEquals("C:DE:2013:mb", plan.unlinked.first().coinKey)
        assertEquals("Maulbronn", plan.unlinked.first().query)
        assertEquals(7, plan.pieces)
        assertEquals(2, plan.withoutIssue)
        assertEquals(
            listOf("GET /v3/types/112/issues", "GET /v3/types/7/issues", "GET /v3/oauth_token", "GET /v3/users/1/collected_items"),
            paths,
        )

        plan.lines.forEach { sync.send(it) }
        paths.clear()
        val again = sync.prepare()
        assertTrue(again.lines.isEmpty())
        assertEquals(7, again.already)
        assertEquals(0, again.onlyOnNumista)
        assertEquals(listOf("GET /v3/users/1/collected_items"), paths) // millésimes en cache, jeton gardé
    }

    @Test
    fun `envoi partiel puis relance - seulement le reste`() = runBlocking {
        fill()
        val plan = sync.prepare()
        val first = plan.lines.first { it.typeId == 112L && it.issueId == 775L }
        sync.send(first)
        remote += Triple(999L, null, 3) // ajouté sur le site : gardé
        val again = sync.prepare()
        assertEquals(plan.lines.size - 1, again.lines.size)
        assertEquals(2, again.already)
        assertEquals(3, again.onlyOnNumista)
    }

    @Test
    fun `piece reliee a la main par une recherche`() = runBlocking {
        fill()
        sync.link("C:DE:2013:mb", 99, "Maulbronn")
        val plan = sync.prepare()
        assertTrue(Triple(99L, null, 1) to null in plan.keys())
        assertEquals(listOf(UnlinkedReason.NO_NUMISTA_ID), plan.unlinked.map { it.reason })
        assertTrue("GET /v3/types/99/issues" in paths)
    }

    @Test
    fun `liste Numista incomplete - envoi bloque`() = runBlocking {
        fill()
        remote += Triple(1L, null, 1)
        declaredExtra = 5
        try {
            sync.prepare()
            fail("SyncBlocked attendu")
        } catch (e: SyncBlocked) {
            assertTrue(e.message!!.contains("annonce 6"))
        }
    }

    @Test
    fun `choix du millesime - frappes hors circulation ecartees, sans lettre prefere`() {
        fun issue(id: Long, year: Int, letter: String? = null, comment: String? = null) = NumistaIssue(id, year, year, letter, comment)
        val gr2002 = listOf(
            issue(789, 2002), issue(133550, 2002, comment = "Brillant Universel"), issue(133551, 2002, comment = "BU (erreur; Dutch Mint)"),
            issue(9850, 2002, "S", "\"S\" dans l'étoile à 6h."), issue(797, 2003),
        )
        assertEquals(789L, pickIssue(gr2002, 2002, null)) // Athènes, sans lettre
        assertEquals(9850L, pickIssue(gr2002, 2002, "S"))
        assertEquals(797L, pickIssue(gr2002, 2003, null))
        assertEquals(null, pickIssue(gr2002, 2010, null))
        val de = listOf("A", "D", "F", "G", "J").mapIndexed { i, l -> issue(i.toLong(), 2015, l) } + issue(9, 2015, "A", "Belle Épreuve")
        assertEquals(null, pickIssue(de, 2015, null)) // lettre inconnue : ambigu
        assertEquals(0L, pickIssue(de, 2015, "a"))
        val frOnlySets = listOf(issue(1, 2015, comment = "Brillant Universel"), issue(2, 2015, comment = "Belle Épreuve"))
        assertEquals(null, pickIssue(frOnlySets, 2015, null)) // pas de frappe courante sur Numista
        val mt = listOf(issue(9901, 2008, "F", "\"F\" dans l'étoile à 6h."), issue(133924, 2008, "F", "BU - \"F\" dans l'étoile à 6h."))
        assertEquals(9901L, pickIssue(mt, 2008, null))
    }

    @Test
    fun `frappes hors circulation - meme regle que le catalogue PC`() {
        listOf("Brillant Universel", "BU Uniquement", "Coffret UNC", "(en) UNC set", "en set uniquement", "Holland coincard", "UNC - Blister Maastricht")
            .forEach { assertTrue(it, isSpecialIssue(it)) }
        listOf(null, "", "(en) Type B", "(en) Circulation", "Dont 10 000 en set FDC", "Les 6 000 séries de pièces circulantes correspondent aux 2 000 starterkits + 4 000 séries hors coffrets.")
            .forEach { assertFalse(it.toString(), isSpecialIssue(it)) }
    }

    @Test
    fun `etats Obole vers Numista`() {
        assertEquals(listOf("unc", "xf", "vf", "f", "vg", null, null), listOf("FDC", "SUP", "TTB", "TB", "B", "", null).map(::gradeOf))
    }

    private fun piece(issue: Long?, unknownIssue: Boolean = false, label: String = "10 F") = OwnedPiece(77, issue, 1, null, label, unknownIssue)
    private fun onNumista(issue: Long?, quantity: Int = 1) = CollectedItem(77, issue, quantity)

    @Test
    fun `annee ajoutee apres envoi - pas renvoyee, millesime a completer`() {
        val plan = planPush(listOf(piece(1971, label = "10 F 1971")), listOf(onNumista(null)))
        assertTrue(plan.lines.isEmpty())
        assertEquals(1, plan.already)
        assertEquals(0, plan.onlyOnNumista)
        assertEquals(listOf(YearToFill(77, 1971, 1, listOf("10 F 1971"))), plan.yearsToFill)
    }

    @Test
    fun `deux annees pour un seul exemplaire Numista sans annee - un seul envoi`() {
        val plan = planPush(listOf(piece(1971), piece(1978)), listOf(onNumista(null)))
        assertEquals(1, plan.already)
        assertEquals(1, plan.yearsToFill.sumOf { it.quantity })
        assertEquals(1, plan.pieces)
    }

    @Test
    fun `millesime identique prioritaire sur le rapprochement`() {
        val plan = planPush(listOf(piece(1971), piece(null)), listOf(onNumista(1971), onNumista(null)))
        assertTrue(plan.lines.isEmpty())
        assertTrue(plan.yearsToFill.isEmpty())
        assertEquals(2, plan.already)
    }

    @Test
    fun `exemplaire Numista avec millesime couvre une piece Obole sans annee, pas une a atelier inconnu`() {
        val noYear = planPush(listOf(piece(null)), listOf(onNumista(1971)))
        assertTrue(noYear.lines.isEmpty())
        assertEquals(0, noYear.onlyOnNumista)
        val unknownMint = planPush(listOf(piece(null, unknownIssue = true)), listOf(onNumista(1971)))
        assertEquals(1, unknownMint.pieces)
        assertEquals(1, unknownMint.onlyOnNumista)
    }

    @Test
    fun `objet de l'onglet Pieces avec annee - millesime choisi dans la fiche`() {
        val row = SyncRow(
            id = 1, quantity = 1, mintMark = null, objectType = ObjectType.COIN, country = "Belgique", denomination = "10 francs",
            year = 1971, numistaId = 77, numistaTitle = "10 francs - Baudouin Ier", condition = null, coinKey = null, coinKind = null,
            coinCountry = null, coinYear = null, coinCents = null, coinTitle = null, coinType = null, coinIssue = null, mintIssue = null,
            hasMints = false, linkType = null, typeKey = null, typeCountry = null, typeCents = null, typeNumista = null, noteCondition = null,
        )
        assertEquals(77L, issuesType(row))
        val issues = mapOf(77L to listOf(NumistaIssue(500, 1971, 1971), NumistaIssue(501, 1978, 1978)))
        assertEquals(OwnedPiece(77, 500, 1, null, "10 francs - Baudouin Ier 1971"), resolve(row, issues))
        assertEquals(OwnedPiece(77, null, 1, null, "10 francs - Baudouin Ier", unknownIssue = false), resolve(row.copy(year = null), issues))
        assertEquals(null, issuesType(row.copy(year = null)))
        assertTrue((resolve(row.copy(year = 1990), issues) as OwnedPiece).unknownIssue)
    }
}
