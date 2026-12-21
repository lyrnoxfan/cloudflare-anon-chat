package com.lyrnox.qingliao.data

import com.lyrnox.qingliao.core.storage.AppPreferences

/**
 * 服务端账号与密码：客户端只保存上次登录的用户名用于回填，
 * 密码哈希与账号数据都在后端 D1（Cloudflare Worker）。
 */
class AccountRepository(
    private val prefs: AppPreferences,
    private val auth: AuthRepository,
) {
    fun username(): String = prefs.accountUsername()

    fun hasAccount(): Boolean = username().isNotBlank()

    fun setAccountUsername(value: String) = prefs.setAccountUsername(value)

    fun validate(username: String, password: String): String? {
        val u = username.trim().lowercase()
        if (!u.matches(Regex("[a-z0-9_.-]{3,24}"))) {
            return "账号需为 3–24 位字母、数字、下划线、点或连字符"
        }
        if (password.length < 6 || password.length > 64) return "密码长度需为 6–64 位"
        return null
    }

    suspend fun register(username: String, password: String, nickname: String): Result<Unit> {
        validate(username, password)?.let { return Result.failure(IllegalArgumentException(it)) }
        return auth.registerAccount(username.trim().lowercase(), password, nickname).map { }
    }

    suspend fun login(username: String, password: String): Result<Unit> {
        val u = username.trim().lowercase()
        if (u.isEmpty()) return Result.failure(IllegalArgumentException("请填写账号"))
        if (password.isEmpty()) return Result.failure(IllegalArgumentException("请填写密码"))
        return auth.loginAccount(u, password).map { }
    }

    suspend fun changePassword(current: String, next: String): Result<Unit> {
        if (current.isEmpty()) return Result.failure(IllegalArgumentException("请填写当前密码"))
        if (next.length < 6 || next.length > 64) {
            return Result.failure(IllegalArgumentException("新密码长度需为 6–64 位"))
        }
        return auth.changePassword(current, next)
    }
}
