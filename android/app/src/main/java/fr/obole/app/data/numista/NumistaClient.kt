package fr.obole.app.data.numista

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Catégories Numista (GET /object_types) cherchées depuis l'appli. */
object NumistaObjectType {
    const val COINS = 147
    const val BANKNOTES = 148
}

@Serializable
data class NumistaIssuer(val code: String = "", val name: String = "")

/** Une fiche du résultat de recherche (GET /types). */
@Serializable
data class NumistaType(
    val id: Long,
    val title: String = "",
    val issuer: NumistaIssuer? = null,
    @SerialName("min_year") val minYear: Int? = null,
    @SerialName("max_year") val maxYear: Int? = null,
    @SerialName("obverse_thumbnail") val obverseThumbnail: String? = null,
    @SerialName("reverse_thumbnail") val reverseThumbnail: String? = null,
)

@Serializable
private data class SearchResponse(val count: Int = 0, val types: List<NumistaType> = emptyList())

@Serializable
data class NumistaCurrency(val name: String = "", @SerialName("full_name") val fullName: String? = null)

@Serializable
data class NumistaValue(val text: String? = null, val currency: NumistaCurrency? = null)

@Serializable
data class NumistaSide(val thumbnail: String? = null)

/** Détail d'une fiche (GET /types/{id}) : seulement ce que l'appli reprend. */
@Serializable
data class NumistaTypeDetail(
    val id: Long,
    val url: String? = null,
    val title: String = "",
    val issuer: NumistaIssuer? = null,
    @SerialName("min_year") val minYear: Int? = null,
    @SerialName("max_year") val maxYear: Int? = null,
    val value: NumistaValue? = null,
    val obverse: NumistaSide? = null,
    val reverse: NumistaSide? = null,
    /** Poids (g) et diamètre ou taille (mm) ; métal : [NumistaComposition.text]. */
    val weight: Double? = null,
    val size: Double? = null,
    val composition: NumistaComposition? = null,
)

@Serializable
data class NumistaComposition(val text: String? = null)

/** Un millésime d'une fiche (GET /types/{id}/issues) : seulement ce qui sert à le reconnaître. */
@Serializable
data class NumistaIssue(
    val id: Long,
    val year: Int? = null,
    @SerialName("gregorian_year") val gregorianYear: Int? = null,
    @SerialName("mint_letter") val mintLetter: String? = null,
    /** « Belle Épreuve », « Brillant Universel », « Coincard »… ; absent pour la frappe courante. */
    val comment: String? = null,
)

/** Un objet de ma collection Numista, réduit à ce que la synchro compare. */
data class CollectedItem(val typeId: Long, val issueId: Long?, val quantity: Int)

/**
 * Ma collection Numista (GET /users/{id}/collected_items). [declaredCount] : total annoncé par Numista
 * (`item_count`), pour vérifier que la liste reçue est complète.
 */
data class CollectedItems(val items: List<CollectedItem>, val declaredCount: Int?, val unreadable: Int)

/** Ajout à ma collection Numista (POST) : fiche, millésime si connu, quantité, état (g … unc) si connu. */
data class NewCollectedItem(val typeId: Long, val issueId: Long?, val quantity: Int, val grade: String?)

@Serializable
private data class OAuthToken(
    @SerialName("access_token") val accessToken: String,
    @SerialName("user_id") val userId: Long,
    @SerialName("expires_in") val expiresIn: Long? = null,
)

/** Échec d'un appel Numista, avec un message lisible. */
sealed class NumistaException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NoKey : NumistaException("Aucune clé Numista : saisis-la dans Réglages.")
    class InvalidKey : NumistaException("Clé Numista refusée : vérifie-la dans Réglages.")
    class Quota : NumistaException("Numista refuse pour l'instant (quota du mois atteint ou trop de requêtes) : réessaie plus tard.")
    class Http(val code: Int, detail: String? = null) : NumistaException("Numista a répondu $code" + (detail?.let { " : $it" } ?: "."))
    class Network(cause: IOException) : NumistaException("Numista injoignable (réseau ?).", cause)
    class Unreadable(cause: Throwable?) : NumistaException("Réponse Numista illisible.", cause)
}

/**
 * API Numista v3, depuis le téléphone : recherche et détail de fiches (onglets Pièces et Billets), millésimes d'une
 * fiche et ma collection (synchro, A7). Une requête = une unité du quota mensuel (partagé avec les scripts PC qui
 * utilisent la même clé) : jamais d'appel automatique, seulement sur une action ; [onRequest] les compte.
 *
 * Ma collection : jeton OAuth « client_credentials » obtenu avec la clé (accès à la collection du propriétaire de
 * la clé), gardé en mémoire jusqu'à son expiration. Formats d'après le forum Numista et le client PC : lus sans
 * supposer qu'un champ est présent.
 */
class NumistaClient(
    private val http: () -> OkHttpClient,
    private val apiKey: suspend () -> String?,
    private val onRequest: suspend () -> Unit = {},
    private val baseUrl: HttpUrl = BASE_URL.toHttpUrl(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val tokenLock = Mutex()
    private var token: Token? = null

    /** [key] : clé Numista qui a obtenu le jeton ; une autre clé saisie dans Réglages en demande un nouveau. */
    private data class Token(val value: String, val userId: Long, val expiresAt: Long, val key: String?)

    suspend fun search(query: String, objectType: Int, count: Int = SEARCH_COUNT): List<NumistaType> {
        val url = api("types")
            .addQueryParameter("q", query.trim())
            .addQueryParameter("object_type", objectType.toString())
            .addQueryParameter("count", count.toString())
            .addQueryParameter("lang", LANG)
            .build()
        return decode(send(get(url)), SearchResponse.serializer()).types
    }

    suspend fun type(id: Long): NumistaTypeDetail =
        decode(send(get(api("types", id.toString()).addQueryParameter("lang", LANG).build())), NumistaTypeDetail.serializer())

    /** Comme [type], mais null si la fiche a disparu (404) ; les autres erreurs passent. */
    suspend fun typeOrNull(id: Long): NumistaTypeDetail? =
        try {
            type(id)
        } catch (e: NumistaException.Http) {
            if (e.code != 404) throw e
            null
        }

    /** Millésimes d'une fiche, JSON brut (gardé en cache tel quel par la synchro) ; voir [parseIssues]. */
    suspend fun issuesJson(typeId: Long): String =
        send(get(api("types", typeId.toString(), "issues").addQueryParameter("lang", LANG).build())).also { parseIssues(it) }

    suspend fun collectedItems(): CollectedItems {
        val body = collection { userId, bearer ->
            get(api("users", userId.toString(), "collected_items").addQueryParameter("lang", LANG).build(), bearer)
        }
        return parseCollectedItems(body)
    }

    suspend fun addCollectedItem(item: NewCollectedItem) {
        val payload = buildJsonObject {
            put("type", item.typeId)
            item.issueId?.let { put("issue", it) }
            put("quantity", item.quantity)
            item.grade?.let { put("grade", it) }
        }.toString()
        collection { userId, bearer ->
            Request.Builder().url(api("users", userId.toString(), "collected_items").build())
                .post(payload.toRequestBody(JSON_TYPE)).auth(bearer)
        }
    }

    private fun api(vararg segments: String): HttpUrl.Builder =
        baseUrl.newBuilder().apply { segments.forEach { addPathSegment(it) } }

    private fun get(url: HttpUrl, bearer: String? = null): Request.Builder = Request.Builder().url(url).auth(bearer)

    private fun Request.Builder.auth(bearer: String?): Request.Builder =
        apply { if (bearer != null) header("Authorization", "Bearer $bearer") }

    /** Requête sur ma collection ; un jeton refusé (expiré) est renouvelé une fois. */
    private suspend fun collection(request: (userId: Long, bearer: String) -> Request.Builder): String {
        val first = token()
        return try {
            send(request(first.userId, first.value))
        } catch (e: NumistaException.InvalidKey) {
            tokenLock.withLock { if (token == first) token = null }
            val fresh = token()
            send(request(fresh.userId, fresh.value))
        }
    }

    private suspend fun token(): Token = tokenLock.withLock {
        val key = apiKey()
        token?.takeIf { it.expiresAt > now() && it.key == key } ?: run {
            val url = api("oauth_token")
                .addQueryParameter("grant_type", "client_credentials")
                .addQueryParameter("scope", COLLECTION_SCOPES)
                .build()
            val data = decode(send(get(url)), OAuthToken.serializer())
            val lifetime = (data.expiresIn ?: DEFAULT_TOKEN_SECONDS).coerceAtLeast(120) - 60
            Token(data.accessToken, data.userId, now() + lifetime * 1000, key).also { token = it }
        }
    }

    /** Envoie (avec la clé) et renvoie le corps d'une réponse 2xx. Un 429 avec un court Retry-After est réessayé une fois. */
    private suspend fun send(builder: Request.Builder): String {
        val key = apiKey()?.takeIf { it.isNotBlank() } ?: throw NumistaException.NoKey()
        val request = builder.header("Numista-API-Key", key).build()
        repeat(2) { attempt ->
            onRequest()
            val (code, body, retryAfter) = withContext(Dispatchers.IO) {
                try {
                    http().newCall(request).execute().use { Triple(it.code, it.body.string(), it.header("Retry-After")?.toLongOrNull()) }
                } catch (e: IOException) {
                    throw NumistaException.Network(e)
                }
            }
            when (code) {
                in 200..299 -> return body
                401, 403 -> throw NumistaException.InvalidKey()
                429 -> if (attempt == 0 && retryAfter != null && retryAfter <= MAX_RETRY_AFTER) delay(retryAfter * 1000) else throw NumistaException.Quota()
                else -> throw NumistaException.Http(code, errorMessage(body))
            }
        }
        throw NumistaException.Quota()
    }

    companion object {
        const val BASE_URL = "https://api.numista.com/v3"
        const val SEARCH_COUNT = 25
        private const val LANG = "fr"
        // Les deux sont nécessaires, même pour écrire (forum Numista : edit_collection seul -> refusé)
        private const val COLLECTION_SCOPES = "view_collection,edit_collection"
        private const val DEFAULT_TOKEN_SECONDS = 3600L
        private const val MAX_RETRY_AFTER = 60L
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        /** [block] qui lit une réponse : JSON invalide ou inattendu → [NumistaException.Unreadable]. */
        private inline fun <T> readable(block: () -> T): T = try {
            block()
        } catch (e: SerializationException) {
            throw NumistaException.Unreadable(e)
        } catch (e: IllegalArgumentException) {
            throw NumistaException.Unreadable(e)
        }

        private fun <T> decode(body: String, deserializer: DeserializationStrategy<T>): T =
            readable { json.decodeFromString(deserializer, body) }

        fun parseIssues(body: String): List<NumistaIssue> = decode(body, ListSerializer(NumistaIssue.serializer()))

        /** Message d'erreur de Numista (`error_message`), sinon le début du corps. */
        private fun errorMessage(body: String): String? {
            val parsed = runCatching { json.parseToJsonElement(body).jsonObject["error_message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            return parsed ?: body.trim().take(200).ifEmpty { null }
        }

        private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
        private fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.longOrNull

        fun parseCollectedItems(body: String): CollectedItems {
            val root = readable { json.parseToJsonElement(body).jsonObject }
            val raw = (root["items"] ?: root["collected_items"]) as? JsonArray
                ?: throw NumistaException.Unreadable(null)
            var unreadable = 0
            val items = raw.mapNotNull { element ->
                val item = element.obj()
                val typeId = item?.get("type").obj()?.get("id").long()
                if (item == null || typeId == null) {
                    unreadable++
                    return@mapNotNull null
                }
                val quantity = (item["quantity"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: 1
                CollectedItem(typeId, item["issue"].obj()?.get("id").long(), quantity)
            }
            val declared = (root["item_count"] as? JsonPrimitive)?.intOrNull
            return CollectedItems(items, declared, unreadable)
        }
    }
}
