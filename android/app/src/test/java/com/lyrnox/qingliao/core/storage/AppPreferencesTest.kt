package com.lyrnox.qingliao.core.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.lyrnox.qingliao.core.security.CredentialCipherException
import com.lyrnox.qingliao.core.security.FakeCredentialCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config

/**
 * AppPreferences 加密与显式退出契约测试（Keystore 失败路径用 FakeCredentialCipher 注入）。
 * 真实 AndroidKeyStore 的生成/往返/密钥失效需真机或模拟器仪器测试验证。
 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppPreferencesTest {

    private lateinit var context: Context
    private lateinit var cipher: FakeCredentialCipher
    private lateinit var prefs: AppPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).edit().clear().commit()
        cipher = FakeCredentialCipher()
        prefs = AppPreferences(context, cipher)
    }

    private fun raw() = context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).all

    @Test
    fun secretsAreEncryptedAtRest_andRoundTrip() {
        prefs.setOwnFriend("r1", "我的好友房", "pw-secret", "QLF1.SECRET")
        val all = raw()
        val pwEnc = all[AppPreferences.KEY_OWN_FRIEND_PASSWORD_ENC] as String
        val codeEnc = all[AppPreferences.KEY_OWN_FRIEND_CODE_ENC] as String
        assertTrue(pwEnc.startsWith("v1:"))
        assertTrue(codeEnc.startsWith("v1:"))
        assertFalse(pwEnc.contains("pw-secret"))
        assertFalse(codeEnc.contains("QLF1.SECRET"))
        assertFalse(all.containsKey(AppPreferences.LEGACY_KEY_OWN_FRIEND_PASSWORD))
        assertFalse(all.containsKey(AppPreferences.LEGACY_KEY_OWN_FRIEND_CODE))
        assertEquals("pw-secret", prefs.ownFriendPassword())
        assertEquals("QLF1.SECRET", prefs.ownFriendCode())
        assertEquals("r1", prefs.ownFriendRoomId())
        assertEquals("我的好友房", prefs.ownFriendName())
    }

    @Test
    fun emptySecretRemovesCiphertext() {
        prefs.setOwnFriendPassword("pw")
        assertEquals("pw", prefs.ownFriendPassword())
        prefs.setOwnFriendPassword(null)
        assertNull(prefs.ownFriendPassword())
        assertFalse(raw().containsKey(AppPreferences.KEY_OWN_FRIEND_PASSWORD_ENC))
        prefs.setOwnFriendCode("code")
        prefs.setOwnFriendCode("")
        assertNull(prefs.ownFriendCode())
        assertFalse(raw().containsKey(AppPreferences.KEY_OWN_FRIEND_CODE_ENC))
    }

    @Test
    fun legacyPlaintext_isMigratedOnRead_andRemovedAfterEncrypt() {
        context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).edit()
            .putString(AppPreferences.LEGACY_KEY_OWN_FRIEND_PASSWORD, "legacy-pw")
            .putString(AppPreferences.LEGACY_KEY_OWN_FRIEND_CODE, "QLF1.LEGACY")
            .commit()
        assertEquals("legacy-pw", prefs.ownFriendPassword())
        assertEquals("QLF1.LEGACY", prefs.ownFriendCode())
        val all = raw()
        assertFalse(all.containsKey(AppPreferences.LEGACY_KEY_OWN_FRIEND_PASSWORD))
        assertFalse(all.containsKey(AppPreferences.LEGACY_KEY_OWN_FRIEND_CODE))
        assertTrue((all[AppPreferences.KEY_OWN_FRIEND_PASSWORD_ENC] as String).startsWith("v1:"))
        assertTrue((all[AppPreferences.KEY_OWN_FRIEND_CODE_ENC] as String).startsWith("v1:"))
    }

    @Test
    fun encryptFailure_onReadLegacy_keepsPlaintextKeyAndReturnsValue() {
        context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).edit()
            .putString(AppPreferences.LEGACY_KEY_OWN_FRIEND_PASSWORD, "legacy-pw")
            .commit()
        cipher.failEncrypt = true
        assertEquals("legacy-pw", prefs.ownFriendPassword())
        val all = raw()
        assertTrue(all.containsKey(AppPreferences.LEGACY_KEY_OWN_FRIEND_PASSWORD))
        assertFalse(all.containsKey(AppPreferences.KEY_OWN_FRIEND_PASSWORD_ENC))
    }

    @Test
    fun encryptFailure_onWrite_throwsAndNeverStoresPlaintext() {
        prefs.setOwnFriendPassword("old-pw")
        cipher.failEncrypt = true
        try {
            prefs.setOwnFriendPassword("new-pw")
            fail("应抛出 CredentialCipherException")
        } catch (e: CredentialCipherException) {
            assertFalse(e.message.orEmpty().contains("new-pw"))
        }
        // 旧密文仍可读，新明文未落盘
        cipher.failEncrypt = false
        assertEquals("old-pw", prefs.ownFriendPassword())
        val all = raw().values.filterIsInstance<String>().joinToString("|")
        assertFalse(all.contains("new-pw"))
    }

    @Test
    fun decryptFailure_returnsNullInsteadOfCiphertext() {
        prefs.setOwnFriendPassword("pw")
        prefs.setOwnFriendCode("code")
        cipher.failDecrypt = true
        assertNull(prefs.ownFriendPassword())
        assertNull(prefs.ownFriendCode())
        // 密文仍保留，不破坏可恢复性
        assertTrue(raw().containsKey(AppPreferences.KEY_OWN_FRIEND_PASSWORD_ENC))
    }

    @Test
    fun legacyBackupRaw_isEncryptedAndClearable() {
        prefs.setLegacyBackupRaw("{\"broken\":")
        val stored = raw()[AppPreferences.KEY_LEGACY_BACKUP_RAW_ENC] as String
        assertTrue(stored.startsWith("v1:"))
        assertFalse(stored.contains("broken"))
        assertEquals("{\"broken\":", prefs.legacyBackupRaw())
        prefs.clearLegacyBackupRaw()
        assertNull(prefs.legacyBackupRaw())
        assertFalse(raw().containsKey(AppPreferences.KEY_LEGACY_BACKUP_RAW_ENC))
    }

    @Test
    fun explicitSignOut_semantics() {
        prefs.setNickname("小明")
        prefs.setIdentity("sid-1")
        prefs.markSignedIn()
        assertFalse(prefs.explicitSignOut())

        prefs.signOut()
        assertTrue(prefs.explicitSignOut())
        assertEquals("", prefs.identity())
        assertEquals("小明", prefs.nickname())

        // 只写 identity 不会清除显式退出标志，必须显式 markSignedIn
        prefs.setIdentity("sid-2")
        assertTrue(prefs.explicitSignOut())
        prefs.markSignedIn()
        assertFalse(prefs.explicitSignOut())
    }

    @Test
    fun themeModeAndMigrationState() {
        assertEquals(0, prefs.themeMode())
        prefs.setThemeMode(-3)
        assertEquals(0, prefs.themeMode())
        prefs.setThemeMode(9)
        assertEquals(2, prefs.themeMode())
        prefs.setThemeMode(1)
        assertEquals(1, prefs.themeMode())

        assertEquals(LegacyMigrationState.NOT_STARTED, prefs.migrationState())
        prefs.setLegacyMigrationState(LegacyMigrationState.FAILED)
        assertEquals(LegacyMigrationState.FAILED, prefs.migrationState())
        context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).edit()
            .putString(AppPreferences.KEY_LEGACY_MIGRATION_STATE, "garbage").commit()
        assertEquals(LegacyMigrationState.NOT_STARTED, prefs.migrationState())
    }

    @Test
    fun mergeLegacyIfAbsent_doesNotOverwriteExistingOrRestoreAfterExplicitSignOut() {
        prefs.setNickname("新昵称")
        prefs.setThemeMode(1)
        prefs.signOut() // explicit_sign_out=true, identity=""
        prefs.setOwnFriend("own-new", "新好友房", "newpw", "QLF1.NEW")

        prefs.mergeLegacyIfAbsent(
            nickname = "旧昵称",
            identity = "old-sid",
            themeMode = 2,
            ownRoomId = "own-old",
            ownName = "旧好友房",
            ownPassword = "oldpw",
            ownCode = "QLF1.OLD",
        )
        assertEquals("新昵称", prefs.nickname())
        assertEquals(1, prefs.themeMode())
        // 显式退出后不恢复旧 identity
        assertEquals("", prefs.identity())
        assertTrue(prefs.explicitSignOut())
        assertEquals("own-new", prefs.ownFriendRoomId())
        assertEquals("newpw", prefs.ownFriendPassword())
        assertEquals("QLF1.NEW", prefs.ownFriendCode())
    }

    @Test
    fun mergeLegacyIfAbsent_fillsEmptyFields() {
        prefs.mergeLegacyIfAbsent(
            nickname = "旧昵称",
            identity = "old-sid",
            themeMode = 2,
            ownRoomId = "own-1",
            ownName = "好友房",
            ownPassword = "pw",
            ownCode = "QLF1.C",
        )
        assertEquals("旧昵称", prefs.nickname())
        assertEquals("old-sid", prefs.identity())
        assertEquals(2, prefs.themeMode())
        assertEquals("own-1", prefs.ownFriendRoomId())
        assertEquals("pw", prefs.ownFriendPassword())
        assertEquals("QLF1.C", prefs.ownFriendCode())
    }
}
