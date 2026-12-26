package fr.obole.app.data.numista

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Ma collection Numista : jeton OAuth, lecture, ajout, millésimes d'une fiche (faux serveur). */
class NumistaCollectionTest {
    private val requests = mutableListOf<Request>()
    private var counted = 0
    private var clock = 0L

    /** [answer] : (code, corps[, Retry-After]) pour une requête. */
    private fun client(answer: (Request) -> Triple<Int, String, String?>): NumistaClient {
        val http = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                requests += chain.request()
                val (code, body, retryAfter) = answer(chain.request())
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                    .apply { retryAfter?.let { header("Retry-After", it) } }
                    .body(body.toResponseBody("application/json".toMediaType())).build()
            },
        ).build()
        return NumistaClient(http = { http }, apiKey = { "secret" }, onRequest = { counted++ }, now = { clock }, pause = {})
    }

    private fun ok(body: String) = Triple(200, body, null)

    private val token = """{"access_token":"jeton","token_type":"bearer","expires_in":3600,"user_id":77}"""

    private fun Request.bodyText(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Test
    fun `jeton puis lecture de la collection, jeton reutilise`() = runBlocking {
        val c = client { request ->
            when (request.url.encodedPath) {
                "/v3/oauth_token" -> ok(token)
                else -> ok(
                    """
                    {"item_count":3,"items":[
                      {"id":1,"quantity":2,"type":{"id":112,"title":"2 Euro"},"issue":{"id":775,"year":2002},"grade":"xf"},
                      {"id":2,"type":{"id":68396,"title":"x"}},
                      {"id":3,"quantity":"?","type":{"title":"sans id"}}]}
                    """.trimIndent(),
                )
            }
        }
        val first = c.collectedItems()
        assertEquals(listOf(CollectedItem(112, 775, 2), CollectedItem(68396, null, 1)), first.items)
        assertEquals(3, first.declaredCount)
        assertEquals(1, first.unreadable)

        val oauth = requests.first().url
        assertEquals("client_credentials", oauth.queryParameter("grant_type"))
        assertEquals("view_collection,edit_collection", oauth.queryParameter("scope"))
        val read = requests[1]
        assertEquals("/v3/users/77/collected_items", read.url.encodedPath)
        assertEquals("Bearer jeton", read.header("Authorization"))
        assertEquals("secret", read.header("Numista-API-Key"))

        c.collectedItems()
        assertEquals(3, requests.size) // pas de nouveau jeton avant expiration
        clock += 3_600_000
        c.collectedItems()
        assertEquals("/v3/oauth_token", requests[3].url.encodedPath) // expiré : renouvelé
        assertEquals(5, counted)
    }

    @Test
    fun `ajout - corps JSON, jeton refuse renouvele une fois`() = runBlocking {
        var refused = true
        val c = client { request ->
            when {
                request.url.encodedPath == "/v3/oauth_token" -> ok(token)
                refused -> { refused = false; Triple(401, """{"error_message":"expired"}""", null) }
                else -> Triple(201, """{"id":9}""", null)
            }
        }
        c.addCollectedItem(NewCollectedItem(typeId = 112, issueId = 775, quantity = 2, grade = "xf"))
        c.addCollectedItem(NewCollectedItem(typeId = 68396, issueId = null, quantity = 1, grade = null))

        val posts = requests.filter { it.method == "POST" }
        assertEquals(3, posts.size)
        assertEquals("""{"type":112,"issue":775,"quantity":2,"grade":"xf"}""", posts[1].bodyText())
        assertEquals("""{"type":68396,"quantity":1}""", posts[2].bodyText())
        assertTrue(posts[0].body!!.contentType().toString().startsWith("application/json"))
        assertEquals(2, requests.count { it.url.encodedPath == "/v3/oauth_token" })
    }

    @Test
    fun `erreur de Numista lisible, 429 bref reessaye une fois`() = runBlocking {
        var calls = 0
        val c = client { request ->
            when {
                request.url.encodedPath == "/v3/oauth_token" -> ok(token)
                calls++ == 0 -> Triple(429, "", "0")
                else -> Triple(400, """{"error_message":"Invalid issue"}""", null)
            }
        }
        try {
            c.addCollectedItem(NewCollectedItem(1, 2, 1, null))
            fail("exception attendue")
        } catch (e: NumistaException.Http) {
            assertEquals("Numista a répondu 400 : Invalid issue", e.message)
        }
        assertEquals(3, requests.size)
    }

    @Test
    fun `millesimes d'une fiche`() = runBlocking {
        val body = """[{"id":5076,"is_dated":true,"year":2002,"gregorian_year":2002,"mint_letter":"D","mintage":1},{"id":775,"year":2002}]"""
        val c = client { ok(body) }
        val json = c.issuesJson(112)
        assertEquals("/v3/types/112/issues", requests.single().url.encodedPath)
        val issues = NumistaClient.parseIssues(json)
        assertEquals(NumistaIssue(5076, 2002, 2002, "D"), issues[0])
        assertNull(issues[1].mintLetter)
    }
}
