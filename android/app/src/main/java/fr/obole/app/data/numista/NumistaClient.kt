package fr.obole.app.data.numista

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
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
)

/** Échec d'un appel Numista, avec un message lisible. */
sealed class NumistaException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NoKey : NumistaException("Aucune clé Numista : saisis-la dans Réglages.")
    class InvalidKey : NumistaException("Clé Numista refusée : vérifie-la dans Réglages.")
    class Quota : NumistaException("Numista refuse pour l'instant (quota du mois atteint ou trop de requêtes) : réessaie plus tard.")
    class Http(code: Int) : NumistaException("Numista a répondu $code.")
    class Network(cause: IOException) : NumistaException("Numista injoignable (réseau ?).", cause)
    class Unreadable(cause: Throwable) : NumistaException("Réponse Numista illisible.", cause)
}

/**
 * API Numista v3, depuis le téléphone : recherche de fiches et détail d'une fiche (onglets Pièces et Billets).
 * Une requête = une unité du quota mensuel (partagé avec les scripts PC qui utilisent la même clé) : jamais
 * d'appel automatique, seulement sur une action ; [onRequest] les compte.
 */
class NumistaClient(
    private val http: () -> OkHttpClient,
    private val apiKey: suspend () -> String?,
    private val onRequest: suspend () -> Unit = {},
    private val baseUrl: HttpUrl = BASE_URL.toHttpUrl(),
) {
    suspend fun search(query: String, objectType: Int, count: Int = SEARCH_COUNT): List<NumistaType> {
        val url = baseUrl.newBuilder().addPathSegment("types")
            .addQueryParameter("q", query.trim())
            .addQueryParameter("object_type", objectType.toString())
            .addQueryParameter("count", count.toString())
            .addQueryParameter("lang", LANG)
            .build()
        return get(url, SearchResponse.serializer()).types
    }

    suspend fun type(id: Long): NumistaTypeDetail {
        val url = baseUrl.newBuilder().addPathSegment("types").addPathSegment(id.toString())
            .addQueryParameter("lang", LANG).build()
        return get(url, NumistaTypeDetail.serializer())
    }

    private suspend fun <T> get(url: HttpUrl, deserializer: kotlinx.serialization.DeserializationStrategy<T>): T {
        val key = apiKey()?.takeIf { it.isNotBlank() } ?: throw NumistaException.NoKey()
        val request = Request.Builder().url(url).header("Numista-API-Key", key).build()
        onRequest()
        val body = withContext(Dispatchers.IO) {
            try {
                http().newCall(request).execute().use { response ->
                    when (response.code) {
                        in 200..299 -> response.body.string()
                        401, 403 -> throw NumistaException.InvalidKey()
                        429 -> throw NumistaException.Quota()
                        else -> throw NumistaException.Http(response.code)
                    }
                }
            } catch (e: IOException) {
                throw NumistaException.Network(e)
            }
        }
        return try {
            json.decodeFromString(deserializer, body)
        } catch (e: SerializationException) {
            throw NumistaException.Unreadable(e)
        } catch (e: IllegalArgumentException) {
            throw NumistaException.Unreadable(e)
        }
    }

    companion object {
        const val BASE_URL = "https://api.numista.com/v3"
        const val SEARCH_COUNT = 25
        private const val LANG = "fr"
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
