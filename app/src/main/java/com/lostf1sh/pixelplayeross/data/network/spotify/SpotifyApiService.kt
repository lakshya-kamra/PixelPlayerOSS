package com.lostf1sh.pixelplayeross.data.network.spotify

import com.lostf1sh.pixelplayeross.data.spotify.SpotifyAuthConfig
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spotify Accounts and Web API client. Stateless: callers pass the tokens in.
 *
 * API reference: https://developer.spotify.com/documentation/web-api
 */
@Singleton
class SpotifyApiService @Inject constructor(
    baseOkHttpClient: OkHttpClient
) {
    private companion object {
        private const val TAG = "SpotifyApi"
        private const val API_HOST = "api.spotify.com"
    }

    private val okHttpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun exchangeAuthorizationCode(
        clientId: String,
        code: String,
        codeVerifier: String
    ): Result<SpotifyTokens> = requestTokens(
        FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", SpotifyAuthConfig.REDIRECT_URI)
            .add("client_id", clientId)
            .add("code_verifier", codeVerifier)
            .build()
    )

    suspend fun refreshAccessToken(clientId: String, refreshToken: String): Result<SpotifyTokens> =
        requestTokens(
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", clientId)
                .build()
        )

    private suspend fun requestTokens(form: FormBody): Result<SpotifyTokens> =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(SpotifyAuthConfig.TOKEN_URL)
                    .post(form)
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    val body = response.body.string()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            SpotifyTokenException(
                                errorCode = SpotifyResponseParser.parseTokenErrorCode(body),
                                message = SpotifyResponseParser.parseErrorMessage(body)
                                    ?: "HTTP ${response.code}"
                            )
                        )
                    }
                    val tokens = SpotifyResponseParser.parseTokens(JSONObject(body))
                        ?: return@withContext Result.failure(
                            SpotifyTokenException(null, "Spotify returned no access token")
                        )
                    Result.success(tokens)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.w(e, "$TAG: Token request failed")
                Result.failure(e)
            }
        }

    /**
     * GETs a Web API resource. [url] is absolute because paged listings hand back the full
     * address of their next page; anything outside the Web API host is refused so the access
     * token is never sent elsewhere.
     */
    suspend fun getJson(url: String, accessToken: String): SpotifyApiResult =
        withContext(Dispatchers.IO) {
            val httpUrl = url.toHttpUrlOrNull()
            if (httpUrl == null || !httpUrl.isHttps || httpUrl.host != API_HOST) {
                return@withContext SpotifyApiResult.Failure(0, "Refused non-Spotify URL")
            }
            try {
                val request = Request.Builder()
                    .url(httpUrl)
                    .header("Authorization", "Bearer $accessToken")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    val body = response.body.string()
                    when {
                        response.isSuccessful -> SpotifyApiResult.Success(JSONObject(body))
                        response.code == 401 -> SpotifyApiResult.Unauthorized
                        response.code == 403 -> SpotifyApiResult.Forbidden
                        response.code == 429 -> SpotifyApiResult.RateLimited(
                            retryAfterSeconds = response.header("Retry-After")?.trim()?.toLongOrNull()
                        )
                        else -> SpotifyApiResult.Failure(
                            code = response.code,
                            message = SpotifyResponseParser.parseErrorMessage(body)
                                ?: "HTTP ${response.code}"
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.w(e, "$TAG: Request failed for ${httpUrl.encodedPath}")
                SpotifyApiResult.Failure(0, e.message ?: "Network error")
            }
        }
}

sealed interface SpotifyApiResult {
    data class Success(val json: JSONObject) : SpotifyApiResult

    /** The access token was rejected; refresh it and retry. */
    data object Unauthorized : SpotifyApiResult

    /** The account may not read this resource, e.g. a playlist it only follows. */
    data object Forbidden : SpotifyApiResult

    data class RateLimited(val retryAfterSeconds: Long?) : SpotifyApiResult

    /** [code] is the HTTP status, or 0 when the request never got a response. */
    data class Failure(val code: Int, val message: String) : SpotifyApiResult
}

class SpotifyTokenException(
    /** OAuth error code from the Accounts service, e.g. `invalid_grant`. */
    val errorCode: String?,
    message: String
) : Exception(message) {
    /** The refresh token or authorization code is expired, revoked or already used. */
    val requiresReauthorization: Boolean
        get() = errorCode == "invalid_grant"
}
