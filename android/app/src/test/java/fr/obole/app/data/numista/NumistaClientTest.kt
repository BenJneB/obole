package fr.obole.app.data.numista

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Client Numista sur un faux serveur (intercepteur OkHttp) : requêtes envoyées, réponses lues, erreurs. */
class NumistaClientTest {
    private val requests = mutableListOf<Request>()
    private var counted = 0

    private fun client(code: Int = 200, body: String = "{}", key: String? = "secret", fail: Boolean = false, cache: NumistaCache? = null): NumistaClient {
        val http = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                requests += chain.request()
                if (fail) throw IOException("hors ligne")
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                    .body(body.toResponseBody("application/json".toMediaType())).build()
            },
        ).build()
        return NumistaClient(http = { http }, apiKey = { key }, onRequest = { counted++ }, cache = cache, pause = { pauses += it })
    }

    private val pauses = mutableListOf<Long>()

    private class MemoryCache : NumistaCache {
        val entries = mutableMapOf<String, String>()
        override suspend fun get(key: String, maxAge: Long) = entries[key]
        override suspend fun put(key: String, json: String) { entries[key] = json }
    }

    @Test
    fun `recherche et fiche deja lues - aucune requete`() = runBlocking {
        val c = client(body = """{"id":42,"title":"x","types":[{"id":1}]}""", cache = MemoryCache())
        assertEquals(1L, c.search("5 Francs", NumistaObjectType.COINS).single().id)
        assertEquals(1L, c.search(" 5  francs ", NumistaObjectType.COINS).single().id)
        assertEquals(1, counted)
        assertEquals("5 Francs", requests.single().url.queryParameter("q")) // envoyée telle que saisie
        c.search("5 francs", NumistaObjectType.BANKNOTES) // autre catégorie : autre recherche
        assertEquals(2, counted)
        c.type(42)
        assertEquals("x", c.type(42).title)
        assertEquals(3, counted)
    }

    @Test
    fun `cache - reponse illisible jamais gardee, entree illisible relue`() = runBlocking {
        val cache = MemoryCache()
        try { client(body = "<html>", cache = cache).type(42); fail("exception attendue") } catch (_: NumistaException.Unreadable) { }
        try { client(code = 500, cache = cache).type(42); fail("exception attendue") } catch (_: NumistaException.Http) { }
        assertTrue(cache.entries.isEmpty())

        val c = client(body = """{"id":42}""", cache = cache)
        c.type(42)
        cache.entries.keys.toList().forEach { cache.entries[it] = "<html>" }
        assertEquals(42L, c.type(42).id)
        assertEquals("""{"id":42}""", cache.entries.values.single())
    }

    @Test
    fun `recherche sans resultat - relancee sur Numista`() = runBlocking {
        val c = client(body = """{"count":0,"types":[]}""", cache = MemoryCache())
        repeat(2) { assertTrue(c.search("rare", NumistaObjectType.COINS).isEmpty()) }
        assertEquals(2, counted)
    }

    @Test
    fun `lecture abandonnee - annulee, ne bloque pas la suivante`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val http = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                if (chain.request().url.encodedPath.endsWith("/1")) {
                    started.complete(Unit)
                    release.await(20, TimeUnit.SECONDS)
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("x")
                    .body("""{"id":2}""".toResponseBody("application/json".toMediaType())).build()
            },
        ).build()
        val c = NumistaClient(http = { http }, apiKey = { "secret" }, pause = {})
        try {
            val slow = launch { c.type(1) }
            started.await()
            slow.cancel()
            assertEquals(2L, withTimeout(5_000) { c.type(2) }.id)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `requetes espacees, pas la premiere`() = runBlocking {
        val c = client(body = """{"id":42}""")
        c.type(42)
        assertTrue(pauses.isEmpty())
        c.type(42)
        assertTrue(pauses.single() in 1..NumistaClient.PAUSE_MS)
    }

    @Test
    fun `recherche - parametres, cle, champs inconnus ignores`() = runBlocking {
        val body = """
            {"count":1,"types":[{"id":10498,"title":"5 Francs","object_type":{"id":3,"name":"x"},
             "issuer":{"code":"suisse","name":"Suisse"},"min_year":1974,"max_year":1974,
             "obverse_thumbnail":"https://o","reverse_thumbnail":null,"category":"coin"}]}
        """.trimIndent()
        val result = client(body = body).search(" 5 francs ", NumistaObjectType.COINS)

        val type = result.single()
        assertEquals(10498L, type.id)
        assertEquals("Suisse", type.issuer!!.name)
        assertEquals(1974, type.minYear)
        assertNull(type.reverseThumbnail)
        val url = requests.single().url
        assertEquals("/v3/types", url.encodedPath)
        assertEquals("5 francs", url.queryParameter("q"))
        assertEquals("147", url.queryParameter("object_type"))
        assertEquals("fr", url.queryParameter("lang"))
        assertEquals("secret", requests.single().header("Numista-API-Key"))
        assertEquals(1, counted)
    }

    @Test
    fun `detail d'une fiche`() = runBlocking {
        val body = """
            {"id":42,"url":"https://fr.numista.com/catalogue/billets42.html","title":"100 Francs","issuer":{"code":"france","name":"France"},
             "value":{"text":"100 Francs","numeric_value":100,"currency":{"id":1,"name":"Franc","full_name":"Franc (1795-2001)"}},
             "obverse":{"thumbnail":"https://t","picture":"https://p"},"reverse":{}}
        """.trimIndent()
        val detail = client(body = body).type(42)
        assertEquals("Franc", detail.value!!.currency!!.name)
        assertEquals("https://t", detail.obverse!!.thumbnail)
        assertNull(detail.reverse!!.thumbnail)
        assertEquals("/v3/types/42", requests.single().url.encodedPath)
    }

    @Test
    fun `erreurs lisibles, aucune requete sans cle`() = runBlocking {
        suspend fun error(c: NumistaClient): NumistaException =
            try { c.search("x", NumistaObjectType.BANKNOTES); fail("exception attendue"); throw AssertionError() } catch (e: NumistaException) { e }

        assertTrue(error(client(key = null)) is NumistaException.NoKey)
        assertTrue(requests.isEmpty())
        assertEquals(0, counted)
        assertTrue(error(client(code = 401)) is NumistaException.InvalidKey)
        assertTrue(error(client(code = 429)) is NumistaException.Quota)
        assertTrue(error(client(code = 500)) is NumistaException.Http)
        assertTrue(error(client(fail = true)) is NumistaException.Network)
        assertTrue(error(client(body = "<html>")) is NumistaException.Unreadable)
    }
}
