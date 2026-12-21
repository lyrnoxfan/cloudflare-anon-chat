package com.lyrnox.qingliao.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.lyrnox.qingliao.core.security.AndroidKeystoreCipher
import com.lyrnox.qingliao.core.security.CredentialCipher

/**
 * 非关系型小字段：`qingliao_app`（契约 DATA-CONTRACT §5.1/§5.5）。
 *
 * - `own_friend_password_enc`、`own_friend_code_enc`、`legacy_backup_raw_enc` 只存
 *   `CredentialCipher` 密文，不落明文；
 * - 旧明文键 `own_friend_password` / `own_friend_code` / `legacy_backup_raw` 仅在读取时
 *   迁移为密文，写入成功后才删除旧键；
 * - `explicit_sign_out` 独立持久化：true 时冷启动 restore 不得自动续期/自动登录。
 */
class AppPreferences(
    context: Context,
    val cipher: CredentialCipher = AndroidKeystoreCipher(context.applicationContext),
) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        const val PREFS_NAME = "qingliao_app"
        const val KEY_NICKNAME = "nickname"
        const val KEY_IDENTITY = "identity"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_OWN_FRIEND_ROOM_ID = "own_friend_room_id"
        const val KEY_OWN_FRIEND_NAME = "own_friend_name"
        const val KEY_OWN_FRIEND_PASSWORD_ENC = "own_friend_password_enc"
        const val KEY_OWN_FRIEND_CODE_ENC = "own_friend_code_enc"
        const val KEY_LEGACY_MIGRATION_STATE = "legacy_migration_state"
        const val KEY_LEGACY_BACKUP_RAW_ENC = "legacy_backup_raw_enc"
        const val KEY_EXPLICIT_SIGN_OUT = "explicit_sign_out"
        const val KEY_AVATAR_PATH = "avatar_path"
        const val KEY_ACCOUNT_USERNAME = "account_username"
        const val KEY_ACCOUNT_NICKNAME = "account_nickname"
        const val KEY_ACCOUNT_SALT = "account_salt"
        const val KEY_ACCOUNT_HASH = "account_hash"
        const val KEY_ACCOUNT_COOKIE_ENC = "account_cookie_enc"
        const val KEY_ACCOUNT_SERVER_BOUND = "account_server_bound"

        /** 旧明文键（仅用于一次性迁移，不得写入）。 */
        const val LEGACY_KEY_OWN_FRIEND_PASSWORD = "own_friend_password"
        const val LEGACY_KEY_OWN_FRIEND_CODE = "own_friend_code"
        const val LEGACY_KEY_LEGACY_BACKUP_RAW = "legacy_backup_raw"
    }

    private fun string(key: String): String = try {
        prefs.getString(key, "") ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun hasKey(key: String): Boolean = try {
        prefs.contains(key)
    } catch (_: Exception) {
        false
    }

    private fun commitOrThrow(editor: SharedPreferences.Editor) {
        if (!editor.commit()) throw IllegalStateException("prefs_commit_failed")
    }

    /**
     * 读取密文字段；若新键不存在但旧明文键存在，则先加密写入新键，成功后删除旧键；
     * 加密/写入失败保留旧键并返回旧明文（便于重试），解密失败返回 null。
     */
    private fun readEncrypted(encKey: String, legacyKey: String): String? {
        val enc = try {
            prefs.getString(encKey, null)
        } catch (_: Exception) {
            null
        }
        if (!enc.isNullOrEmpty()) {
            return try {
                cipher.decrypt(enc)
            } catch (_: Exception) {
                null
            }
        }
        val plain = string(legacyKey)
        if (plain.isEmpty()) return null
        return try {
            val newEnc = cipher.encrypt(plain)
            val written = prefs.edit().putString(encKey, newEnc).commit()
            if (written) {
                prefs.edit().remove(legacyKey).commit()
                plain
            } else {
                plain
            }
        } catch (_: Exception) {
            plain
        }
    }

    /** 先加密并 commit 新密文键，成功后再删除旧明文键；空值表示移除。 */
    private fun writeEncrypted(encKey: String, legacyKey: String, value: String?) {
        if (value.isNullOrEmpty()) {
            commitOrThrow(prefs.edit().remove(encKey).remove(legacyKey))
            return
        }
        val encrypted = cipher.encrypt(value)
        commitOrThrow(prefs.edit().putString(encKey, encrypted))
        prefs.edit().remove(legacyKey).commit()
    }

    fun nickname(): String = string(KEY_NICKNAME)

    fun setNickname(value: String) {
        prefs.edit().putString(KEY_NICKNAME, value).commit()
    }

    fun identity(): String = string(KEY_IDENTITY)

    /** 只写 identity，不改 explicit_sign_out；登录/恢复成功由调用方显式 setExplicitSignOut(false)。 */
    fun setIdentity(value: String) {
        prefs.edit().putString(KEY_IDENTITY, value).commit()
    }

    fun explicitSignOut(): Boolean = try {
        prefs.getBoolean(KEY_EXPLICIT_SIGN_OUT, false)
    } catch (_: Exception) {
        false
    }

    fun setExplicitSignOut(value: Boolean) {
        prefs.edit().putBoolean(KEY_EXPLICIT_SIGN_OUT, value).commit()
    }

    /** 主动退出：清空 identity 并置 explicit_sign_out=true，保留 nickname 供预填。 */
    fun signOut() {
        prefs.edit()
            .putString(KEY_IDENTITY, "")
            .putBoolean(KEY_EXPLICIT_SIGN_OUT, true)
            .commit()
    }

    /** 登录/会话恢复成功：清除 explicit_sign_out。 */
    fun markSignedIn() {
        prefs.edit().putBoolean(KEY_EXPLICIT_SIGN_OUT, false).commit()
    }

    fun themeMode(): Int = try {
        prefs.getInt(KEY_THEME_MODE, 0).coerceIn(0, 2)
    } catch (_: Exception) {
        0
    }

    fun setThemeMode(value: Int) {
        prefs.edit().putInt(KEY_THEME_MODE, value.coerceIn(0, 2)).commit()
    }

    fun avatarPath(): String = string(KEY_AVATAR_PATH)

    fun setAvatarPath(value: String) {
        prefs.edit().putString(KEY_AVATAR_PATH, value).commit()
    }

    fun accountUsername(): String = string(KEY_ACCOUNT_USERNAME)

    /** 2.0.0-alpha2 及更早版本把账号哈希/会话 cookie 存在本机；升级到服务端账号后清理这些旧字段。 */
    fun migrateLegacyLocalAccountIfNeeded() {
        val legacy = hasKey(KEY_ACCOUNT_HASH) || hasKey(KEY_ACCOUNT_SALT) || hasKey(KEY_ACCOUNT_COOKIE_ENC)
        if (legacy) {
            prefs.edit()
                .remove(KEY_ACCOUNT_NICKNAME)
                .remove(KEY_ACCOUNT_SALT)
                .remove(KEY_ACCOUNT_HASH)
                .remove(KEY_ACCOUNT_COOKIE_ENC)
                .commit()
        }
    }

    fun setAccountUsername(value: String) {
        val editor = prefs.edit().putString(KEY_ACCOUNT_USERNAME, value)
        if (value.isBlank()) editor.remove(KEY_ACCOUNT_SERVER_BOUND) else editor.putBoolean(KEY_ACCOUNT_SERVER_BOUND, true)
        editor.commit()
    }
    fun accountNickname(): String = string(KEY_ACCOUNT_NICKNAME)
    fun accountSalt(): String = string(KEY_ACCOUNT_SALT)
    fun accountHash(): String = string(KEY_ACCOUNT_HASH)

    fun setAccount(username: String, nickname: String, salt: String, hash: String) {
        prefs.edit()
            .putString(KEY_ACCOUNT_USERNAME, username)
            .putString(KEY_ACCOUNT_NICKNAME, nickname)
            .putString(KEY_ACCOUNT_SALT, salt)
            .putString(KEY_ACCOUNT_HASH, hash)
            .commit()
    }

    fun setAccountSessionCookie(cookie: String) {
        if (cookie.isBlank()) {
            prefs.edit().remove(KEY_ACCOUNT_COOKIE_ENC).commit()
            return
        }
        val encrypted = try { cipher.encrypt(cookie) } catch (_: Throwable) { "" }
        if (encrypted.isNotBlank()) {
            prefs.edit().putString(KEY_ACCOUNT_COOKIE_ENC, encrypted).commit()
        }
    }

    fun accountSessionCookie(): String? {
        val enc = prefs.getString(KEY_ACCOUNT_COOKIE_ENC, null) ?: return null
        if (enc.isBlank()) return null
        return try { cipher.decrypt(enc) } catch (_: Throwable) { null }
    }

    fun clearAccount() {
        prefs.edit()
            .remove(KEY_ACCOUNT_USERNAME)
            .remove(KEY_ACCOUNT_NICKNAME)
            .remove(KEY_ACCOUNT_SALT)
            .remove(KEY_ACCOUNT_HASH)
            .remove(KEY_ACCOUNT_COOKIE_ENC)
            .commit()
    }

    fun ownFriendRoomId(): String = string(KEY_OWN_FRIEND_ROOM_ID)

    fun setOwnFriendRoomId(value: String) {
        prefs.edit().putString(KEY_OWN_FRIEND_ROOM_ID, value).commit()
    }

    fun ownFriendName(): String = string(KEY_OWN_FRIEND_NAME)

    fun setOwnFriendName(value: String) {
        prefs.edit().putString(KEY_OWN_FRIEND_NAME, value).commit()
    }

    fun ownFriendPassword(): String? = readEncrypted(
        KEY_OWN_FRIEND_PASSWORD_ENC,
        LEGACY_KEY_OWN_FRIEND_PASSWORD,
    )

    fun setOwnFriendPassword(value: String?) {
        writeEncrypted(
            KEY_OWN_FRIEND_PASSWORD_ENC,
            LEGACY_KEY_OWN_FRIEND_PASSWORD,
            value,
        )
    }

    fun ownFriendCode(): String? = readEncrypted(
        KEY_OWN_FRIEND_CODE_ENC,
        LEGACY_KEY_OWN_FRIEND_CODE,
    )

    fun setOwnFriendCode(value: String?) {
        writeEncrypted(
            KEY_OWN_FRIEND_CODE_ENC,
            LEGACY_KEY_OWN_FRIEND_CODE,
            value,
        )
    }

    /** 加密写入自己的好友房四元组；口令与好友码不落明文。 */
    fun setOwnFriend(roomId: String, name: String, password: String, code: String) {
        val passwordEnc = if (password.isEmpty()) null else cipher.encrypt(password)
        val codeEnc = if (code.isEmpty()) null else cipher.encrypt(code)
        val editor = prefs.edit()
            .putString(KEY_OWN_FRIEND_ROOM_ID, roomId)
            .putString(KEY_OWN_FRIEND_NAME, name)
            .remove(LEGACY_KEY_OWN_FRIEND_PASSWORD)
            .remove(LEGACY_KEY_OWN_FRIEND_CODE)
        if (passwordEnc == null) editor.remove(KEY_OWN_FRIEND_PASSWORD_ENC)
        else editor.putString(KEY_OWN_FRIEND_PASSWORD_ENC, passwordEnc)
        if (codeEnc == null) editor.remove(KEY_OWN_FRIEND_CODE_ENC)
        else editor.putString(KEY_OWN_FRIEND_CODE_ENC, codeEnc)
        commitOrThrow(editor)
    }

    fun legacyMigrationState(): String {
        val raw = string(KEY_LEGACY_MIGRATION_STATE)
        return raw.ifEmpty { LegacyMigrationState.NOT_STARTED.name }
    }

    fun migrationState(): LegacyMigrationState = LegacyMigrationState.from(legacyMigrationState())

    fun setLegacyMigrationState(state: String) {
        commitOrThrow(prefs.edit().putString(KEY_LEGACY_MIGRATION_STATE, state))
    }

    fun setLegacyMigrationState(state: LegacyMigrationState) {
        setLegacyMigrationState(state.name)
    }

    fun legacyBackupRaw(): String? = readEncrypted(
        KEY_LEGACY_BACKUP_RAW_ENC,
        LEGACY_KEY_LEGACY_BACKUP_RAW,
    )

    /** 加密保存损坏旧 JSON 原始串；null/空串表示清除。 */
    fun setLegacyBackupRaw(raw: String?) {
        writeEncrypted(KEY_LEGACY_BACKUP_RAW_ENC, LEGACY_KEY_LEGACY_BACKUP_RAW, raw)
    }

    fun clearLegacyBackupRaw() {
        try {
            prefs.edit()
                .remove(KEY_LEGACY_BACKUP_RAW_ENC)
                .remove(LEGACY_KEY_LEGACY_BACKUP_RAW)
                .commit()
        } catch (_: Exception) {
        }
    }

    /**
     * 迁移/重试时幂等合并非关系型字段：只填当前为空/未设置的项，
     * 不覆盖 DEGRADED/FAILED 后用户已产生的新昵称、身份、主题或好友码。
     */
    fun mergeLegacyIfAbsent(
        nickname: String,
        identity: String,
        themeMode: Int,
        ownRoomId: String,
        ownName: String,
        ownPassword: String,
        ownCode: String,
    ) {
        if (nickname().isEmpty() && nickname.isNotEmpty()) setNickname(nickname)
        if (!explicitSignOut() && identity().isEmpty() && identity.isNotEmpty()) setIdentity(identity)
        if (!hasKey(KEY_THEME_MODE)) setThemeMode(themeMode)
        val ownExists = hasKey(KEY_OWN_FRIEND_ROOM_ID) ||
            hasKey(KEY_OWN_FRIEND_NAME) ||
            hasKey(KEY_OWN_FRIEND_PASSWORD_ENC) ||
            hasKey(KEY_OWN_FRIEND_CODE_ENC)
        if (!ownExists && (ownRoomId.isNotEmpty() || ownCode.isNotEmpty() || ownPassword.isNotEmpty())) {
            setOwnFriend(ownRoomId, ownName, ownPassword, ownCode)
        }
    }
}
