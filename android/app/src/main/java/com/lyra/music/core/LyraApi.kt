package com.lyra.music.core

import android.annotation.SuppressLint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import okhttp3.ConnectionSpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager

class ApiException(val status: Int, message: String) : Exception(message)
class TlsPinException(val actualFingerprint: String, message: String) : Exception(message)
class NetworkException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** "AB:CD:..." (uppercase, colon separated) SHA-256 of a DER certificate. */
fun fingerprintOf(der: ByteArray): String {
    val d = MessageDigest.getInstance("SHA-256").digest(der)
    val sb = StringBuilder(d.size * 3)
    for (i in d.indices) {
        if (i > 0) sb.append(':')
        val v = d[i].toInt() and 0xFF
        sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
    }
    return sb.toString()
}

fun normalizeFingerprint(s: String): String = s.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }

fun sameFingerprint(a: String, b: String): Boolean {
    val na = normalizeFingerprint(a)
    return na.length == 64 && na == normalizeFingerprint(b)
}

private val HEX = "0123456789ABCDEF".toCharArray()

@OptIn(ExperimentalSerializationApi::class)
object ApiJson {
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        encodeDefaults = false
        namingStrategy = JsonNamingStrategy.SnakeCase
    }
}

/** Verifies the server by comparing the leaf certificate with the pinned fingerprint. */
@SuppressLint("CustomX509TrustManager") // deliberate pinning: trust is anchored to one exact certificate, not a CA
private class PinnedTrustManager(
    private val expected: String,
    private val lastSeen: AtomicReference<String>,
) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val leaf = chain.firstOrNull() ?: throw CertificateException("服务器未提供证书")
        val actual = fingerprintOf(leaf.encoded)
        lastSeen.set(actual)
        if (!sameFingerprint(actual, expected)) throw CertificateException("服务器证书指纹不匹配")
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

private fun sslContext(tm: X509TrustManager): SSLContext =
    SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }

/**
 * Persists only the session cookie, encrypted with the Keystore-backed vault.
 * The decrypted value is cached in memory so cover/stream requests do not hit
 * the Keystore on every call.
 */
class SessionCookieJar(private val store: SecureStore) : CookieJar {

    private class Session(val value: String, val expiresAt: Long)

    @Volatile
    private var cached: Session? = null

    @Volatile
    private var loaded = false

    private fun current(): Session? {
        cached?.let { if (it.expiresAt > System.currentTimeMillis()) return it }
        if (loaded) return null
        loaded = true
        val raw = store.get(KEY) ?: return null
        val sep = raw.lastIndexOf('|')
        if (sep <= 0) return null
        val value = raw.substring(0, sep)
        val expires = raw.substring(sep + 1).toLongOrNull() ?: return null
        if (expires <= System.currentTimeMillis()) {
            store.remove(KEY)
            return null
        }
        return Session(value, expires).also { cached = it }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (c in cookies) {
            if (c.name != COOKIE) continue
            if (c.value.isEmpty() || c.expiresAt <= System.currentTimeMillis()) {
                cached = null
                loaded = true
                store.remove(KEY)
            } else {
                cached = Session(c.value, c.expiresAt)
                loaded = true
                store.put(KEY, c.value + "|" + c.expiresAt)
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val s = current() ?: return emptyList()
        return listOf(
            Cookie.Builder()
                .name(COOKIE).value(s.value)
                .domain(url.host).path("/")
                .secure().httpOnly()
                .expiresAt(s.expiresAt)
                .build()
        )
    }

    fun clear() {
        cached = null
        loaded = true
        store.remove(KEY)
    }

    private companion object {
        const val COOKIE = "lyra_session"
        const val KEY = "session_cookie"
    }
}

data class ProbeResult(val health: HealthInfo, val fingerprint: String)

class LyraApi(val config: ServerConfig, store: SecureStore) {

    val baseUrl: String = config.baseUrl
    private val lastSeen = AtomicReference("")

    /** Invoked when an authenticated request comes back 401 (session expired). */
    var onUnauthorized: (() -> Unit)? = null
    val cookieJar = SessionCookieJar(store)

    private val pinnedTm = PinnedTrustManager(config.fingerprint, lastSeen)

    /** Shared HTTP client: TLS pinned to the server certificate, cookie aware. */
    val client: OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(sslContext(pinnedTm).socketFactory, pinnedTm)
        .hostnameVerifier { _, _ -> true } // identity is proven by the pinned certificate
        .connectionSpecs(listOf(ConnectionSpec.RESTRICTED_TLS))
        .cookieJar(cookieJar)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor { chain ->
            val req = chain.request()
            val b = req.newBuilder()
            if (req.method != "GET" && req.method != "HEAD") b.header("X-Requested-With", "lyra")
            chain.proceed(b.build())
        }
        .build()

    fun streamUrl(trackId: Long): String = "$baseUrl/api/tracks/$trackId/stream"

    /** Absolute URL for a server-relative path such as /api/covers/12. */
    fun absoluteUrl(path: String?): String? {
        if (path.isNullOrBlank()) return null
        return if (path.startsWith("http://") || path.startsWith("https://")) path else baseUrl + path
    }

    // ---------------------------------------------------------------- auth

    suspend fun authStatus(): AuthStatus = get("/api/auth/status")

    suspend fun login(username: String, password: String): User {
        val body = ApiJson.json.encodeToString(mapOf("username" to username, "password" to password))
        val raw = send("POST", "/api/auth/login", body)
        return ApiJson.json.decodeFromString<Map<String, User>>(raw)["user"] ?: User()
    }

    suspend fun logout() {
        send("POST", "/api/auth/logout", "{}", allowEmpty = true)
        cookieJar.clear()
    }

    // ---------------------------------------------------------------- library

    suspend fun home(): HomeResponse = get("/api/home")
    suspend fun roam(limit: Int = 30): RoamResponse = get("/api/roam?limit=$limit")
    suspend fun rootFolder(): FolderDetail = get("/api/folders/root")
    suspend fun folder(id: Long): FolderDetail = get("/api/folders/$id")
    suspend fun folderTracks(id: Long): FolderTracksResponse = get("/api/folders/$id/tracks")
    suspend fun tracks(sort: String = "", limit: Int = 300, offset: Int = 0): TracksResponse =
        get("/api/tracks?sort=$sort&limit=$limit&offset=$offset")
    suspend fun trackDetail(id: Long): TrackDetail = get("/api/tracks/$id")
    suspend fun albums(sort: String = ""): AlbumsResponse = get("/api/albums?limit=500&sort=$sort")
    suspend fun album(id: Long): AlbumDetail = get("/api/albums/$id")
    suspend fun artists(): ArtistsResponse = get("/api/artists?limit=500")
    suspend fun artist(id: Long): ArtistDetail = get("/api/artists/$id")
    suspend fun genres(): GenresResponse = get("/api/genres")
    suspend fun genre(id: Long): GenreDetail = get("/api/genres/$id")
    suspend fun search(q: String): SearchResponse = get("/api/search?q=${java.net.URLEncoder.encode(q, "UTF-8")}")
    suspend fun profile(): ProfileResponse = get("/api/me/profile")
    suspend fun me(): MeResponse = get("/api/auth/me")
    suspend fun favoriteIds(): FavoriteIdsResponse = get("/api/me/favorites/ids")

    /** Hearts [trackId]; a non-null [categoryId] files it in that category in the same call (null/0 = default). */
    suspend fun setFavorite(trackId: Long, favorite: Boolean, categoryId: Long? = null) {
        if (favorite) send("PUT", "/api/tracks/$trackId/favorite", favoriteBody(categoryId), allowEmpty = true)
        else send("DELETE", "/api/tracks/$trackId/favorite", null, allowEmpty = true)
    }

    // ---------------------------------------------------------------- favorites: categories, albums, folders

    suspend fun favoriteCategories(): FavoriteCategoriesResponse = get("/api/me/favorite-categories")

    suspend fun createFavoriteCategory(name: String): FavoriteCategory {
        val body = ApiJson.json.encodeToString(mapOf("name" to name))
        return ApiJson.json.decodeFromString<CategoryResponse>(send("POST", "/api/me/favorite-categories", body)).category
    }

    suspend fun renameFavoriteCategory(id: Long, name: String): FavoriteCategory {
        val body = ApiJson.json.encodeToString(mapOf("name" to name))
        return ApiJson.json.decodeFromString<CategoryResponse>(send("PATCH", "/api/me/favorite-categories/$id", body)).category
    }

    suspend fun deleteFavoriteCategory(id: Long) {
        send("DELETE", "/api/me/favorite-categories/$id", null, allowEmpty = true)
    }

    /** Moves a favorited track / album / folder into [categoryId]; null (or 0) moves it to the default category. */
    suspend fun setFavoriteCategory(kind: String, refId: Long, categoryId: Long?) {
        val body = ApiJson.json.encodeToString(SetFavoriteCategoryRequest(categoryId = categoryId))
        send("PUT", "/api/me/favorites/$kind/$refId/category", body, allowEmpty = true)
    }

    suspend fun setAlbumFavorite(albumId: Long, favorite: Boolean, categoryId: Long? = null) {
        if (favorite) send("PUT", "/api/albums/$albumId/favorite", favoriteBody(categoryId), allowEmpty = true)
        else send("DELETE", "/api/albums/$albumId/favorite", null, allowEmpty = true)
    }

    suspend fun setFolderFavorite(folderId: Long, favorite: Boolean, categoryId: Long? = null) {
        if (favorite) send("PUT", "/api/folders/$folderId/favorite", favoriteBody(categoryId), allowEmpty = true)
        else send("DELETE", "/api/folders/$folderId/favorite", null, allowEmpty = true)
    }

    /** Body for the favorite PUT endpoints: {"category_id": N} for a category, {} for the default category. */
    private fun favoriteBody(categoryId: Long?): String =
        if (categoryId == null || categoryId <= 0) "{}" else ApiJson.json.encodeToString(mapOf("category_id" to categoryId))

    suspend fun recordPlay(trackId: Long) {
        send("POST", "/api/me/recent", ApiJson.json.encodeToString(mapOf("track_id" to trackId)), allowEmpty = true)
    }

    // ---------------------------------------------------------------- admin

    suspend fun scan(): ScanStatus = send("POST", "/api/scan", "{}").let { ApiJson.json.decodeFromString<ScanStatus>(it) }
    suspend fun librarySettings(): LibrarySettings = get("/api/settings/library")
    suspend fun putLibrarySettings(roots: List<RootSetting>): LibrarySettings {
        val body = ApiJson.json.encodeToString(mapOf("roots" to roots))
        return send("PUT", "/api/settings/library", body).let { ApiJson.json.decodeFromString<LibrarySettings>(it) }
    }

    suspend fun cacheStatus(): CacheStatus = get("/api/cache/status")
    suspend fun putCacheSettings(enabled: Boolean?, limitMb: Long? = null): CacheStatus {
        val body = ApiJson.json.encodeToString(CacheSettingsRequest(enabled = enabled, limitMb = limitMb))
        return send("PUT", "/api/settings/cache", body).let { ApiJson.json.decodeFromString<CacheStatus>(it) }
    }

    suspend fun prefetch(scope: String? = null, trackIds: List<Long>? = null): PrefetchResponse {
        val body = ApiJson.json.encodeToString(PrefetchRequest(scope = scope, trackIds = trackIds))
        return send("POST", "/api/cache/prefetch", body).let { ApiJson.json.decodeFromString<PrefetchResponse>(it) }
    }

    // ---------------------------------------------------------------- transport

    private suspend inline fun <reified T> get(path: String): T = withContext(Dispatchers.IO) {
        ApiJson.json.decodeFromString<T>(send("GET", path, null))
    }

    private fun send(method: String, path: String, body: String?, allowEmpty: Boolean = false): String {
        val builder = Request.Builder().url(baseUrl + path)
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> if (body != null) builder.delete(body.toRequestBody(JSON)) else builder.delete()
            else -> builder.method(method, (body ?: "").toRequestBody(JSON))
        }
        val resp: Response = try {
            client.newCall(builder.build()).execute()
        } catch (e: SSLException) {
            val seen = lastSeen.get()
            if (seen.isNotEmpty() && !sameFingerprint(seen, config.fingerprint)) {
                throw TlsPinException(seen, "服务器证书指纹已变更，连接已被阻止")
            }
            throw NetworkException("安全连接失败，无法与服务器建立加密通道", e)
        } catch (e: IOException) {
            throw NetworkException(friendlyNetworkError(e), e)
        }
        resp.use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                if (r.code == 401 && !path.startsWith("/api/auth/")) onUnauthorized?.invoke()
                val msg = try {
                    ApiJson.json.decodeFromString<ErrorBody>(text).error
                } catch (_: Exception) {
                    ""
                }.ifBlank { "请求失败（${r.code}）" }
                throw ApiException(r.code, msg)
            }
            if (text.isEmpty() && !allowEmpty) return "{}"
            return text
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun friendlyNetworkError(e: IOException): String = when (e) {
            is SocketTimeoutException -> "连接服务器超时，请检查网络后重试"
            is UnknownHostException -> "找不到服务器地址，请检查 IP 是否正确"
            is ConnectException -> "无法连接服务器，请确认服务器已启动且在同一局域网"
            is NoRouteToHostException -> "无法到达服务器，请检查 Wi-Fi 与 IP 地址"
            else -> "网络连接失败，请稍后重试"
        }

        /**
         * First contact: fetch /api/health over TLS without pinning yet and report
         * the certificate fingerprint so the user can trust it explicitly.
         */
        @SuppressLint("CustomX509TrustManager") // first-contact probe only; the user confirms the fingerprint before it is pinned
        suspend fun probe(host: String, port: Int): ProbeResult = withContext(Dispatchers.IO) {
            val tm = object : X509TrustManager {
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val probeClient = OkHttpClient.Builder()
                .sslSocketFactory(sslContext(tm).socketFactory, tm)
                .hostnameVerifier { _, _ -> true }
                .connectionSpecs(listOf(ConnectionSpec.RESTRICTED_TLS))
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
            val hostPart = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            val req = Request.Builder().url("https://$hostPart:$port/api/health").get().build()
            try {
                probeClient.newCall(req).execute().use { r ->
                    val leaf = r.handshake?.peerCertificates?.firstOrNull() as? X509Certificate
                        ?: throw NetworkException("服务器没有提供 TLS 证书")
                    val fp = fingerprintOf(leaf.encoded)
                    val text = r.body?.string().orEmpty()
                    if (!r.isSuccessful) throw ApiException(r.code, "服务器响应异常（${r.code}）")
                    val health = ApiJson.json.decodeFromString<HealthInfo>(text)
                    if (health.status != "ok") throw NetworkException("该地址不是 Lyra 服务器")
                    ProbeResult(health, fp)
                }
            } catch (e: SSLException) {
                throw NetworkException("TLS 握手失败：该端口可能未开启 HTTPS（请使用 8443 端口）", e)
            } catch (e: IOException) {
                throw NetworkException(friendlyNetworkError(e), e)
            }
        }
    }
}

@kotlinx.serialization.Serializable
private data class CacheSettingsRequest(val enabled: Boolean? = null, val limitMb: Long? = null)

@kotlinx.serialization.Serializable
private data class PrefetchRequest(val scope: String? = null, val trackIds: List<Long>? = null)

/** A null [categoryId] is omitted from the JSON body, which the server reads as the default category. */
@kotlinx.serialization.Serializable
private data class SetFavoriteCategoryRequest(val categoryId: Long? = null)
