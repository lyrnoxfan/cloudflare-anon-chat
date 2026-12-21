package com.lyrnox.qingliao.data

import android.util.Base64
import com.lyrnox.qingliao.core.storage.AppPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 本地账号与密码：后端没有账号体系，这里把用户名/密码哈希与本机匿名会话绑定。
 * 密码只保存 PBKDF2-SHA256 加盐哈希，绝不落明文；账号数据仅保存在本机。
 */
class LocalAccountRepository(private val prefs: AppPreferences) {
    private val random = SecureRandom()

    fun hasAccount(): Boolean = prefs.accountUsername().isNotBlank() && prefs.accountHash().isNotBlank()

    fun username(): String = prefs.accountUsername()

    fun nickname(): String = prefs.accountNickname()

    fun validate(rawUsername: String, password: String): String? {
        val username = rawUsername.trim().lowercase()
        if (!username.matches(Regex("[a-z0-9_.-]{3,24}"))) {
            return "账号需为 3–24 位字母、数字、下划线、点或连字符"
        }
        if (password.length < 6 || password.length > 64) return "密码长度需为 6–64 位"
        return null
    }

    fun setAccount(rawUsername: String, password: String): Result<Unit> {
        validate(rawUsername, password)?.let { return Result.failure(IllegalArgumentException(it)) }
        val username = rawUsername.trim().lowercase()
        val nickname = prefs.nickname().trim()
        if (nickname.isEmpty()) return Result.failure(IllegalArgumentException("请先设置昵称"))
        val saltBytes = ByteArray(16).also { random.nextBytes(it) }
        val salt = Base64.encodeToString(saltBytes, Base64.NO_WRAP)
        val hash = derive(password, salt)
        prefs.setAccount(username, nickname, salt, hash)
        return Result.success(Unit)
    }

    fun verify(rawUsername: String, password: String): Boolean {
        val username = rawUsername.trim().lowercase()
        if (username.isEmpty() || username != prefs.accountUsername()) return false
        val salt = prefs.accountSalt()
        val expected = prefs.accountHash()
        if (salt.isEmpty() || expected.isEmpty()) return false
        val actual = derive(password, salt)
        return MessageDigest.isEqual(actual.toByteArray(), expected.toByteArray())
    }

    fun sessionCookie(): String? = prefs.accountSessionCookie()

    fun updateSessionCookie(cookie: String?) {
        if (hasAccount()) prefs.setAccountSessionCookie(cookie.orEmpty())
    }

    fun clearAccount() {
        prefs.clearAccount()
    }

    private fun derive(password: String, salt: String): String {
        val spec = PBEKeySpec(password.toCharArray(), salt.toByteArray(Charsets.UTF_8), 120_000, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return Base64.encodeToString(factory.generateSecret(spec).encoded, Base64.NO_WRAP)
    }
}
