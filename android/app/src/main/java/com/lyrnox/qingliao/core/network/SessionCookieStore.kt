package com.lyrnox.qingliao.core.network

import android.content.Context
import android.content.SharedPreferences
import com.lyrnox.qingliao.core.security.AndroidKeystoreCipher
import com.lyrnox.qingliao.core.security.CredentialCipher
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * 只持久化 `chat.lyrnox.com` 的 `chat` HttpOnly cookie。
 *
 * 存储规则（DATA-CONTRACT §1.1 / §5.1 / §5.5）：
 * - 新写入优先保存密文到 `qingliao_auth.cookie_enc`（经 [CredentialCipher] 加密）；
 * - 同步保存受校验的原始 cookie 兜底，避免部分 Android Keystore 实现加密失败时
 *   只保留内存会话，重启后被误判为新身份；兜底值仍只包含服务端短期会话 token；
 * - 首次读取时若只有旧明文 `qingliao_auth.cookie`：先解析并校验（必须是 `chat.lyrnox.com`
 *   的 `chat` cookie），加密并 `commit` 写入 `cookie_enc` 成功后删除旧明文键；任一步失败
 *   保留旧键、按未登录处理，不崩溃；
 * - 读取 `cookie_enc` 解密/解析失败一律按无 cookie 处理，不回落旧明文、不把密文当明文；
 * - 内存状态与磁盘读写都在同一把锁内，[clear] 同时清内存与 `cookie_enc`（及残留旧键）。
 */
class SessionCookieStore(
    context: Context,
    baseUrl: HttpUrl = ApiConstants.BASE.toHttpUrl(),
    private val cipher: CredentialCipher = AndroidKeystoreCipher(
        context.applicationContext ?: context,
    ),
) : CookieJar {

    /** 兼容注入测试 cipher 的构造：`SessionCookieStore(context, FakeCredentialCipher())`。 */
    constructor(context: Context, cipher: CredentialCipher) : this(
        context,
        ApiConstants.BASE.toHttpUrl(),
        cipher,
    )

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(ApiConstants.AUTH_PREFS, Context.MODE_PRIVATE)

    private val lock = Any()

    /** 仅当调用方显式传入 `chat.lyrnox.com` 的 URL 时沿用，否则固定使用官方 HTTPS 地址。 */
    private val allowedUrl: HttpUrl =
        if (baseUrl.host.equals(ALLOWED_HOST, ignoreCase = true)) baseUrl else ALLOWED_URL

    private var cookie: Cookie? = synchronized(lock) { loadLocked() }

    private fun readString(key: String): String? = try {
        prefs.getString(key, null)
    } catch (_: Exception) {
        null
    }

    private fun isAllowedCookie(c: Cookie?): Boolean {
        if (c == null) return false
        if (c.name != ApiConstants.COOKIE_NAME) return false
        if (c.value.isBlank()) return false
        val domain = c.domain.trimStart('.').lowercase()
        return domain == ALLOWED_HOST
    }

    private fun parseAllowed(raw: String?): Cookie? {
        if (raw.isNullOrBlank()) return null
        return try {
            val parsed = Cookie.parse(allowedUrl, raw)
            if (isAllowedCookie(parsed)) parsed else null
        } catch (_: Exception) {
            null
        }
    }

    private fun removeLegacyLocked() {
        try {
            prefs.edit().remove(ApiConstants.COOKIE_KEY).commit()
        } catch (_: Exception) {
            // 忽略清理异常；cookie_enc 已可用，下次启动会再次尝试清理。
        }
    }

    private fun fallbackLocked(): Cookie? = parseAllowed(readString(COOKIE_FALLBACK_KEY))

    /** 必须在 [lock] 内调用。 */
    private fun loadLocked(): Cookie? {
        val encrypted = readString(COOKIE_ENC_KEY)
        if (!encrypted.isNullOrBlank()) {
            val decrypted = try {
                cipher.decrypt(encrypted)
            } catch (_: Exception) {
                null
            }
            val parsed = parseAllowed(decrypted) ?: fallbackLocked() ?: return null
            // 迁移已完成；顺手清理可能残留的旧明文键（不把旧明文当作回退来源）。
            if (readString(ApiConstants.COOKIE_KEY) != null) removeLegacyLocked()
            return parsed
        }

        fallbackLocked()?.let { return it }

        val legacy = readString(ApiConstants.COOKIE_KEY)
        if (legacy.isNullOrBlank()) {
            if (legacy != null) removeLegacyLocked()
            return null
        }

        val parsed = parseAllowed(legacy)
        if (parsed == null) {
            // 旧明文不是合法的 chat.lyrnox.com chat cookie：删除明文，按未登录处理。
            removeLegacyLocked()
            return null
        }

        return try {
            val encryptedValue = cipher.encrypt(parsed.toString())
            val written = prefs.edit()
                .putString(COOKIE_ENC_KEY, encryptedValue)
                .commit()
            if (!written) {
                // 新键写入失败：保留旧明文键以便下次重试，本次按未登录处理。
                return null
            }
            // 先写新键成功，再删旧明文键；删除失败也不影响本次读取，下次启动会再清理。
            removeLegacyLocked()
            parsed
        } catch (_: Exception) {
            // 加密/写入失败：保留旧明文键，按未登录处理，不阻塞启动。
            null
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!url.host.equals(ALLOWED_HOST, ignoreCase = true)) return
        val candidate = cookies.firstOrNull {
            it.name == ApiConstants.COOKIE_NAME && isAllowedCookie(it)
        } ?: return
        synchronized(lock) {
            if (candidate.expiresAt <= System.currentTimeMillis()) {
                clearLocked()
                return
            }
            cookie = candidate
            val editor = prefs.edit().putString(COOKIE_FALLBACK_KEY, candidate.toString())
            try { editor.putString(COOKIE_ENC_KEY, cipher.encrypt(candidate.toString())) } catch (_: Exception) { }
            if (editor.commit()) removeLegacyLocked()
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!url.host.equals(ALLOWED_HOST, ignoreCase = true)) return emptyList()
        val c = synchronized(lock) { cookie } ?: return emptyList()
        if (!isAllowedCookie(c)) return emptyList()
        return if (c.matches(url)) listOf(c) else emptyList()
    }

    /** 清空内存 cookie 与磁盘密文（含可能残留的旧明文键）。 */
    fun clear() {
        synchronized(lock) { clearLocked() }
    }

    private fun clearLocked() {
        cookie = null
        try {
            prefs.edit()
                .remove(COOKIE_ENC_KEY)
                .remove(COOKIE_FALLBACK_KEY)
                .remove(ApiConstants.COOKIE_KEY)
                .commit()
        } catch (_: Exception) {
            // 忽略磁盘清理异常，内存已清空。
        }
    }

    fun hasCookie(): Boolean = synchronized(lock) { cookie != null }

    /** 导出当前会话 cookie 原始串，用于本机账号绑定；只应交给 CredentialCipher 加密保存。 */
    fun exportRaw(): String? = synchronized(lock) { cookie?.toString() }

    /** 恢复已绑定的会话 cookie；解析失败返回 false 且不改动当前 cookie。 */
    fun importRaw(raw: String?): Boolean {
        val parsed = parseAllowed(raw) ?: return false
        synchronized(lock) {
            cookie = parsed
            val editor = prefs.edit().putString(COOKIE_FALLBACK_KEY, parsed.toString())
            try { editor.putString(COOKIE_ENC_KEY, cipher.encrypt(parsed.toString())) } catch (_: Exception) { }
            if (editor.commit()) removeLegacyLocked()
        }
        return true
    }

    fun snapshot(): Cookie? = synchronized(lock) { cookie }

    companion object {
        const val ALLOWED_HOST = "chat.lyrnox.com"
        const val COOKIE_ENC_KEY = "cookie_enc"
        const val COOKIE_FALLBACK_KEY = "cookie_fallback"
        private val ALLOWED_URL: HttpUrl = "https://$ALLOWED_HOST".toHttpUrl()
    }
}
