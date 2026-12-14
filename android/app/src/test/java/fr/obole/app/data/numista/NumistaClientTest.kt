package fr.obole.app.data.numista

import kotlinx.coroutines.runBlocking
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

/** Client Numista sur un faux serveur (intercepteur OkHttp) : requêtes envoyées, réponses lues, erreurs. */
class NumistaClientTest {
    private val requests = mutableListOf<Request>()
    private var counted = 0

    private fun client(code: Int = 200, body: String = "{}", key: String? = "secret", fail: Boolean = false): NumistaClient {
        val http = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                requests += chain.request()
                if (fail) throw IOException("hors ligne")
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                    .body(body.toResponseBody("application/json".toMediaType())).build()
            },
        ).build()
        return NumistaClient(http = { http }, apiKey = { key }, onRequest = { counted++ })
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
