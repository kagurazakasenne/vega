package com.vega.media.core

import android.annotation.SuppressLint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import okhttp3.ConnectionSpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URLEncoder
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

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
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
        const val COOKIE = "vega_session"
        const val KEY = "session_cookie"
    }
}

data class ProbeResult(val health: HealthInfo, val fingerprint: String)

@Serializable
private data class LoginBody(val username: String, val password: String)

@Serializable
private data class ProgressBody(val positionMs: Long, val durationMs: Long, val completed: Boolean)

@Serializable
private data class ChangePasswordBody(val currentPassword: String, val newPassword: String)

@Serializable
private data class CreateUserBody(val username: String, val password: String, val displayName: String, val role: String)

class VegaApi(val config: ServerConfig, store: SecureStore) {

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
            if (req.method != "GET" && req.method != "HEAD") b.header("X-Requested-With", "vega")
            chain.proceed(b.build())
        }
        .build()

    fun streamUrl(mediaId: Long): String = "$baseUrl/api/media/$mediaId/stream"

    /** Absolute URL for a server-relative path such as /api/images/12.jpg or /api/media/1/thumb. */
    fun absoluteUrl(path: String?): String? = joinUrl(baseUrl, path)

    // ---------------------------------------------------------------- auth

    suspend fun health(): HealthInfo = get("/api/health")

    suspend fun authStatus(): AuthStatus = get("/api/auth/status")

    suspend fun login(username: String, password: String): User {
        val raw = send("POST", "/api/auth/login", ApiJson.json.encodeToString(LoginBody(username, password)))
        return ApiJson.json.decodeFromString<Map<String, User>>(raw)["user"] ?: User()
    }

    suspend fun logout() {
        send("POST", "/api/auth/logout", "{}", allowEmpty = true)
        cookieJar.clear()
    }

    suspend fun me(): MeResponse = get("/api/auth/me")

    suspend fun changePassword(current: String, next: String) {
        send("POST", "/api/auth/change-password", ApiJson.json.encodeToString(ChangePasswordBody(current, next)), allowEmpty = true)
    }

    // ---------------------------------------------------------------- library

    suspend fun home(): HomeResponse = get("/api/home")

    suspend fun roam(library: String = "all", exclude: String = ""): RoamResponse {
        val qs = StringBuilder("library=").append(enc(library))
        if (exclude.isNotEmpty()) qs.append("&exclude=").append(enc(exclude))
        return get("/api/roam?$qs")
    }

    suspend fun browse(library: String, path: String = ""): BrowseResponse =
        get("/api/browse?library=${enc(library)}&path=${enc(path)}")

    suspend fun playlist(library: String, path: String): PlaylistResponse =
        get("/api/playlist?library=${enc(library)}&path=${enc(path)}")

    suspend fun mediaDetail(id: Long): MediaDetail = get("/api/media/$id")

    suspend fun prepare(id: Long): PlayInfo = decode(send("POST", "/api/media/$id/prepare", "{}"))

    suspend fun prepareStatus(id: Long): PlayInfo = get("/api/media/$id/prepare")

    suspend fun cancelPrepare(id: Long) {
        send("DELETE", "/api/media/$id/prepare", null, allowEmpty = true)
    }

    suspend fun saveProgress(id: Long, positionMs: Long, durationMs: Long, completed: Boolean) {
        val body = ApiJson.json.encodeToString(ProgressBody(positionMs, durationMs, completed))
        send("PUT", "/api/media/$id/progress", body, allowEmpty = true)
    }

    // ---------------------------------------------------------------- subtitles

    suspend fun subtitleVtt(mediaId: Long, sid: Long): String = send("GET", "/api/media/$mediaId/subtitles/$sid", null)

    suspend fun uploadSubtitle(mediaId: Long, fileName: String, bytes: ByteArray): Subtitle {
        val part = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        val raw = sendRequest("POST", "/api/media/$mediaId/subtitles", part)
        return ApiJson.json.decodeFromString<SubtitleUploadResponse>(raw).subtitle
    }

    suspend fun deleteSubtitle(mediaId: Long, sid: Long) {
        send("DELETE", "/api/media/$mediaId/subtitles/$sid", null, allowEmpty = true)
    }

    // ---------------------------------------------------------------- admin

    suspend fun scanStatus(): ScanStatus = get("/api/scan/status")

    suspend fun startScan(library: String = "all"): ScanStatus =
        decode(send("POST", "/api/scan", ApiJson.json.encodeToString(mapOf("library" to library))))

    suspend fun cacheStatus(): CacheStatus = get("/api/cache/status")

    suspend fun users(): List<User> = decode<UsersResponse>(send("GET", "/api/users", null)).users

    suspend fun createUser(username: String, password: String, displayName: String, role: String): User {
        val raw = send("POST", "/api/users", ApiJson.json.encodeToString(CreateUserBody(username, password, displayName, role)))
        return ApiJson.json.decodeFromString<Map<String, User>>(raw)["user"] ?: User()
    }

    suspend fun deleteUser(id: Long) {
        send("DELETE", "/api/users/$id", null, allowEmpty = true)
    }

    // ---------------------------------------------------------------- blocking helpers (player threads)

    /**
     * Starts (or joins) stream preparation for [mediaId] and blocks until the
     * stream is ready. Used by the ExoPlayer data source so auto-advancing to
     * the next episode works without any UI involvement.
     */
    fun prepareBlocking(mediaId: Long, onProgress: ((PlayInfo) -> Unit)? = null, maxWaitMs: Long = 20 * 60_000L): PlayInfo {
        var info: PlayInfo = decode(sendRequest("POST", "/api/media/$mediaId/prepare", EMPTY_JSON))
        var waited = 0L
        while (true) {
            onProgress?.invoke(info)
            if (info.status == "ready") return info
            if (info.status == "error") throw ApiException(503, info.message.ifBlank { "播放流准备失败" })
            if (Thread.currentThread().isInterrupted) throw NetworkException("已取消准备")
            if (waited >= maxWaitMs) throw ApiException(504, "准备播放流超时，请稍后重试")
            try {
                Thread.sleep(700)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw NetworkException("已取消准备")
            }
            waited += 700
            if (Thread.currentThread().isInterrupted) throw NetworkException("已取消准备")
            info = decode(sendRequest("GET", "/api/media/$mediaId/prepare", null))
        }
    }

    // ---------------------------------------------------------------- transport

    private inline fun <reified T> decode(raw: String): T = ApiJson.json.decodeFromString(raw)

    private suspend inline fun <reified T> get(path: String): T = withContext(Dispatchers.IO) {
        decode<T>(sendRequest("GET", path, null))
    }

    private suspend fun send(method: String, path: String, body: String?, allowEmpty: Boolean = false): String =
        withContext(Dispatchers.IO) {
            sendRequest(method, path, body?.toRequestBody(JSON), allowEmpty)
        }

    private fun sendRequest(method: String, path: String, body: RequestBody?, allowEmpty: Boolean = false): String {
        val builder = Request.Builder().url(baseUrl + path)
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> if (body != null) builder.delete(body) else builder.delete()
            else -> builder.method(method, body ?: EMPTY_JSON)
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
        private val EMPTY_JSON: RequestBody = "{}".toRequestBody(JSON)

        private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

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
                    if (health.status != "ok") throw NetworkException("该地址不是 Vega 服务器")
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
