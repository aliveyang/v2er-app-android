package me.ghui.v2er.v4.engine.discourse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import kotlin.jvm.JvmName

/**
 * 外部浏览器完成 Discourse User API Key 授权（`scopes=one_time_password`）的结果。
 * 标注 `@Serializable` 以便命中 `app/proguard-rules.pro` 的 keep 规则：`:app` 通过反射读取字段。
 */
@Serializable
data class DiscourseUserApiKeyAuthResult(
    val success: Boolean,
    val message: String,
)

/**
 * Discourse User API Key 外部浏览器授权通道。
 *
 * 流程：
 * 1. [buildAuthorizeUrl] 生成一次性 RSA-2048 密钥对与随机 nonce，拼接 `/user-api-key/new` 授权地址；
 *    私钥与 nonce 仅驻内存，不落盘。
 * 2. 用户在系统浏览器完成授权后，Discourse 携带加密的 `payload` 与 `oneTimePassword` 回调应用。
 * 3. [handleAuthRedirect] 单次消费并校验 pending（TTL、sessionGen、nonce），解密得到 API Key 与一次性密码；
 *    通过 `DiscourseHttpClient` 获取 CSRF，再以关闭重定向/重试的派生客户端 `POST /session/otp/:token`
 *    建立会话（`Set-Cookie: _t` 由 CookieJar 持久化），最后尽力吊销 API Key（用完即焚）。
 *
 * 所有网络调用均为阻塞调用，调用方应在后台线程执行。
 */
@Serializable(with = DiscourseUserApiKeyAuthServiceKeepSerializer::class)
class DiscourseUserApiKeyAuthService(
    private val siteId: SiteId,
    baseUrl: String,
    private val http: DiscourseHttpClient,
    baseOkHttpClient: OkHttpClient,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val baseUrl: String = baseUrl.trimEnd('/')
    private val secureRandom = SecureRandom()
    private val pendingAuth = AtomicReference<PendingAuth?>(null)

    // 派生客户端：关闭重定向与连接失败重试，确保一次性密码不会被重复消费。
    private val otpClient: OkHttpClient by lazy {
        baseOkHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }

    private data class PendingAuth(
        val siteId: SiteId,
        val privateKey: PrivateKey,
        val nonce: String,
        val createdAtMs: Long,
        val sessionGen: Long,
    )

    /**
     * 生成外部浏览器授权地址并保存本次授权的临时私钥/nonce。
     * 重复调用会覆盖上一次未完成的授权。
     *
     * [SiteId] 为 value class，`@JvmName` 避免 JVM 方法名被 mangling，便于 `:app` 反射调用。
     */
    @JvmName("buildAuthorizeUrl")
    fun buildAuthorizeUrl(
        siteId: SiteId,
        baseUrl: String,
        applicationName: String,
        authRedirect: String,
        sessionGen: Long,
    ): String {
        val generator = KeyPairGenerator.getInstance(RSA_ALGORITHM)
        generator.initialize(RSA_KEY_SIZE, secureRandom)
        val keyPair = generator.generateKeyPair()
        val publicKeyPem = buildPublicKeyPem(keyPair.public.encoded)
        val nonce = randomHex(NONCE_BYTES)
        val clientId = randomHex(CLIENT_ID_BYTES)
        pendingAuth.set(
            PendingAuth(
                siteId = siteId,
                privateKey = keyPair.private,
                nonce = nonce,
                createdAtMs = clock(),
                sessionGen = sessionGen,
            ),
        )
        val query = listOf(
            "application_name" to applicationName,
            "client_id" to clientId,
            "scopes" to ONE_TIME_PASSWORD_SCOPE,
            "public_key" to publicKeyPem,
            "nonce" to nonce,
            "auth_redirect" to authRedirect,
        ).joinToString("&") { (name, value) ->
            "$name=${urlEncode(value)}"
        }
        return "${baseUrl.trimEnd('/')}/user-api-key/new?$query"
    }

    /** 清理内存中的临时私钥与 nonce（例如取消登录或退出登录时）。 */
    fun cancel() {
        pendingAuth.set(null)
    }

    /**
     * 处理 Discourse 授权回调。pending 一经取出即销毁（防重放），无论校验或后续步骤是否成功。
     */
    fun handleAuthRedirect(
        redirectUrl: String,
        currentSessionGen: Long,
    ): DiscourseUserApiKeyAuthResult {
        // 先校验回调参数完整性再原子消费 pending，避免空参回调 DoS 打断合法授权流程。
        val params = parseCallbackParams(redirectUrl)
        val encryptedPayload = params["payload"]?.takeIf { it.isNotBlank() }
            ?: return DiscourseUserApiKeyAuthResult(false, "授权回调缺少 payload")
        val encryptedOneTimePassword = params["oneTimePassword"]?.takeIf { it.isNotBlank() }
            ?: return DiscourseUserApiKeyAuthResult(false, "授权回调缺少 oneTimePassword")
        if (!isEncryptedPayload(encryptedPayload) || !isEncryptedPayload(encryptedOneTimePassword)) {
            return DiscourseUserApiKeyAuthResult(false, "授权回调参数格式非法")
        }

        val pending = pendingAuth.getAndSet(null)
            ?: return DiscourseUserApiKeyAuthResult(false, "授权请求不存在或已处理")
        if (pending.siteId != siteId) {
            return DiscourseUserApiKeyAuthResult(false, "授权站点不匹配")
        }
        if (currentSessionGen != pending.sessionGen) {
            return DiscourseUserApiKeyAuthResult(false, "当前会话状态已变化，请重新发起授权")
        }
        if (clock() - pending.createdAtMs > TTL_MS) {
            return DiscourseUserApiKeyAuthResult(false, "授权已超时，请重新发起授权")
        }

        var apiKeyToRevoke: String? = null
        try {
            val payloadJson = try {
                decryptToString(encryptedPayload, pending.privateKey)
            } catch (_: Exception) {
                return DiscourseUserApiKeyAuthResult(false, "授权回调解密失败")
            }
            val payloadObject = runCatching {
                DiscourseJson.parseToJsonElement(payloadJson).jsonObject
            }.getOrNull() ?: return DiscourseUserApiKeyAuthResult(false, "授权回调内容解析失败")

            val returnedNonce = (payloadObject["nonce"] as? JsonPrimitive)?.contentOrNull?.trim()
            if (returnedNonce != pending.nonce) {
                return DiscourseUserApiKeyAuthResult(false, "授权校验失败（nonce 不匹配）")
            }
            val apiKey = (payloadObject["key"] as? JsonPrimitive)?.contentOrNull?.trim()
            if (apiKey.isNullOrEmpty()) {
                return DiscourseUserApiKeyAuthResult(false, "授权回调缺少 API Key")
            }
            apiKeyToRevoke = apiKey

            val oneTimePassword = try {
                decryptToString(encryptedOneTimePassword, pending.privateKey).trim()
            } catch (_: Exception) {
                return DiscourseUserApiKeyAuthResult(false, "一次性密码解密失败")
            }
            if (!OTP_REGEX.matches(oneTimePassword)) {
                return DiscourseUserApiKeyAuthResult(false, "一次性密码格式非法")
            }

            val csrfToken = try {
                runBlocking { http.ensureCsrfToken(forceRefresh = true) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                return DiscourseUserApiKeyAuthResult(false, "无法获取 CSRF 令牌")
            }

            val otpResponse = try {
                postOneTimePassword(oneTimePassword, csrfToken)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                return DiscourseUserApiKeyAuthResult(false, "一次性登录请求失败")
            }
            if (isCloudflareChallenge(otpResponse)) {
                return DiscourseUserApiKeyAuthResult(false, "需要 Cloudflare 安全验证")
            }
            if (otpResponse.code !in OTP_SUCCESS_CODES) {
                return DiscourseUserApiKeyAuthResult(false, "一次性登录失败（HTTP ${otpResponse.code}）")
            }
            if (otpResponse.code in 300..303 && isLoginRedirectLocation(otpResponse.location)) {
                return DiscourseUserApiKeyAuthResult(false, "一次性登录已失效，请重新授权")
            }
            // 建立新登录态后清除登录前缓存的匿名 CSRF，避免后续首次写操作携带旧匿名令牌触发 403。
            http.clearCsrfToken()
            return DiscourseUserApiKeyAuthResult(true, "登录成功")
        } finally {
            apiKeyToRevoke?.let { revokeApiKeyQuietly(it) }
        }
    }

    private data class OtpHttpResponse(
        val code: Int,
        val location: String?,
        val headers: Map<String, String>,
        val body: String,
    )

    private fun postOneTimePassword(oneTimePassword: String, csrfToken: String): OtpHttpResponse {
        val request = Request.Builder()
            .url("$baseUrl/session/otp/$oneTimePassword")
            .post(EMPTY_JSON_BODY.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Discourse-Present", "true")
            .header("X-CSRF-Token", csrfToken)
            .build()
        return otpClient.newCall(request).execute().use { response ->
            val headers = response.headers.toMultimap()
                .mapValues { (_, values) -> values.firstOrNull().orEmpty() }
            OtpHttpResponse(
                code = response.code,
                location = response.header("Location"),
                headers = headers,
                body = response.body?.string().orEmpty(),
            )
        }
    }

    private fun isCloudflareChallenge(response: OtpHttpResponse): Boolean {
        val mitigated = response.headers.entries
            .firstOrNull { it.key.equals("cf-mitigated", ignoreCase = true) }
            ?.value
            .orEmpty()
        if (mitigated.contains("challenge", ignoreCase = true)) return true
        val lowerBody = response.body.lowercase(java.util.Locale.ROOT)
        return lowerBody.contains("cf-challenge") ||
            lowerBody.contains("just a moment...") ||
            lowerBody.contains("/cdn-cgi/challenge-platform")
    }

    private fun isLoginRedirectLocation(location: String?): Boolean {
        val raw = location?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val path = raw.substringBefore('?').substringBefore('#').trimEnd('/').lowercase(java.util.Locale.ROOT)
        return path == "/login" || path.endsWith("/login") || path == "/session/new" || path.endsWith("/session/new")
    }

    private fun revokeApiKeyQuietly(apiKey: String) {
        runCatching {
            val request = Request.Builder()
                .url("$baseUrl/user-api-key/revoke")
                .post(EMPTY_JSON_BODY.toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("X-Requested-With", "XMLHttpRequest")
                .header("User-Api-Key", apiKey)
                .build()
            otpClient.newCall(request).execute().use { }
        }
    }

    private fun decryptToString(encoded: String, privateKey: PrivateKey): String {
        val cipherBytes = Base64.getMimeDecoder().decode(encoded.trim())
        val cipher = Cipher.getInstance(RSA_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, privateKey)
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }

    private fun isEncryptedPayload(encoded: String): Boolean {
        val bytes = runCatching { Base64.getMimeDecoder().decode(encoded.trim()) }.getOrNull()
            ?: return false
        return bytes.size == RSA_KEY_SIZE / 8
    }

    private fun parseCallbackParams(rawUrl: String): Map<String, String> {
        val queryStart = rawUrl.indexOf('?')
        if (queryStart < 0) return emptyMap()
        val rawQuery = rawUrl.substring(queryStart + 1).substringBefore('#')
        val params = LinkedHashMap<String, String>()
        // 兼容 Discourse 直接在已有查询串的 auth_redirect 末尾拼接 `?payload=...` 的情况。
        rawQuery.split('&', '?').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val separator = pair.indexOf('=')
            if (separator <= 0) return@forEach
            val name = urlDecode(pair.substring(0, separator))
            val value = urlDecode(pair.substring(separator + 1))
            if (!params.containsKey(name)) {
                params[name] = value
            }
        }
        return params
    }

    private fun buildPublicKeyPem(encoded: ByteArray): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray(Charsets.US_ASCII))
            .encodeToString(encoded)
        return "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----"
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString(separator = "") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun urlDecode(value: String): String {
        // 保留未转义的 Base64 '+' 号，避免 URLDecoder 将 '+' 误转为空格导致 RSA 密文解密失败。
        val preservedPlus = value.replace("+", "%2B")
        return runCatching { URLDecoder.decode(preservedPlus, Charsets.UTF_8.name()) }
            .getOrDefault(value)
    }

    companion object {
        const val TTL_MS: Long = 5 * 60_000L
        private const val ONE_TIME_PASSWORD_SCOPE = "one_time_password"
        private const val RSA_ALGORITHM = "RSA"
        private const val RSA_KEY_SIZE = 2048
        private const val RSA_TRANSFORMATION = "RSA/ECB/PKCS1Padding"
        private const val NONCE_BYTES = 16
        private const val CLIENT_ID_BYTES = 16
        private const val EMPTY_JSON_BODY = "{}"
        private val OTP_REGEX = Regex("^[0-9a-fA-F]+$")
        private val OTP_SUCCESS_CODES = 200..303
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * 仅用于复用 `app/proguard-rules.pro` 中 `@Serializable` 类的 keep 规则：
 * `:app` 通过反射调用 [DiscourseUserApiKeyAuthService]，R8 需保留类名与方法名。
 */
object DiscourseUserApiKeyAuthServiceKeepSerializer :
    KSerializer<DiscourseUserApiKeyAuthService> {

    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(
        "DiscourseUserApiKeyAuthService",
        PrimitiveKind.STRING,
    )

    override fun serialize(encoder: Encoder, value: DiscourseUserApiKeyAuthService) {
        throw UnsupportedOperationException("DiscourseUserApiKeyAuthService is not serializable")
    }

    override fun deserialize(decoder: Decoder): DiscourseUserApiKeyAuthService {
        throw UnsupportedOperationException("DiscourseUserApiKeyAuthService is not serializable")
    }
}

/**
 * 仅用于复用 `app/proguard-rules.pro` 中 `@Serializable` 类的 keep 规则：
 * `:app` 通过反射读取 [DiscourseForumSite.userApiKeyAuth]，R8 需保留类名与成员名。
 */
object DiscourseForumSiteKeepSerializer : KSerializer<DiscourseForumSite> {

    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(
        "DiscourseForumSite",
        PrimitiveKind.STRING,
    )

    override fun serialize(encoder: Encoder, value: DiscourseForumSite) {
        throw UnsupportedOperationException("DiscourseForumSite is not serializable")
    }

    override fun deserialize(decoder: Decoder): DiscourseForumSite {
        throw UnsupportedOperationException("DiscourseForumSite is not serializable")
    }
}
