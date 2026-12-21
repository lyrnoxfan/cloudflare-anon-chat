package com.lyrnox.qingliao.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.lyrnox.qingliao.core.network.ApiErrorKind
import com.lyrnox.qingliao.core.network.ApiErrorMessages
import com.lyrnox.qingliao.core.network.ApiEvent
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.ApiHistoryPage
import com.lyrnox.qingliao.core.network.ApiMessage
import com.lyrnox.qingliao.core.network.ApiRoom
import com.lyrnox.qingliao.core.network.ApiSearchHit
import com.lyrnox.qingliao.core.network.ApiSession
import com.lyrnox.qingliao.core.network.ChatSocket
import com.lyrnox.qingliao.core.network.ChatSocketListener
import com.lyrnox.qingliao.core.network.QingliaoApi
import com.lyrnox.qingliao.core.network.UploadRequest
import com.lyrnox.qingliao.core.network.UploadTicket
import com.lyrnox.qingliao.core.security.FakeCredentialCipher
import com.lyrnox.qingliao.core.storage.AppPreferences
import com.lyrnox.qingliao.data.model.AuthState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config
import java.io.File

/** AuthRepository 契约测试：显式退出不自动登录、恢复/续期、401 幂等、昵称规范化。 */
@OptIn(ExperimentalCoroutinesApi::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthRepositoryTest {

    private class FakeApi : QingliaoApi {
        override val events = MutableSharedFlow<ApiEvent>(extraBufferCapacity = 8)
        var getSessionResult: suspend () -> ApiSession? = { null }
        var createSessionResult: suspend (String) -> ApiSession = { ApiSession("new-id", it) }
        var getSessionCalls = 0
        var createSessionCalls = 0
        val createNicknames = mutableListOf<String>()
        var clearAuthCalls = 0

        override suspend fun getSession(): ApiSession? {
            getSessionCalls++
            return getSessionResult()
        }
        override suspend fun createSession(nickname: String): ApiSession {
            createSessionCalls++
            createNicknames.add(nickname)
            return createSessionResult(nickname)
        }
        override fun clearAuth() { clearAuthCalls++ }
        override suspend fun createRoom(name: String, password: String): ApiRoom = error("unused")
        override suspend fun joinRoom(roomId: String, password: String): ApiRoom = error("unused")
        override suspend fun roomState(roomId: String): ApiRoom = error("unused")
        override suspend fun history(roomId: String, before: String?): ApiHistoryPage = error("unused")
        override suspend fun sendMessage(roomId: String, text: String, clientId: String): ApiMessage = error("unused")
        override suspend fun deleteMessage(roomId: String, messageId: String) = error("unused")
        override suspend fun search(roomId: String, query: String): List<ApiSearchHit> = error("unused")
        override suspend fun createUpload(roomId: String, request: UploadRequest): UploadTicket = error("unused")
        override suspend fun putUpload(url: String, file: File, mime: String, size: Long, onProgress: (Long) -> Unit) = error("unused")
        override suspend fun confirmUpload(roomId: String, uploadId: String): ApiMessage = error("unused")
        override suspend fun cancelUpload(roomId: String, uploadId: String) = error("unused")
        override suspend fun resolveDownloadUrl(roomId: String, messageId: String): String = error("unused")
        override suspend fun download(url: String, dest: File, range: LongRange?, onProgress: (Long) -> Unit): File = error("unused")
        override fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket = error("unused")
    }

    private lateinit var context: Context
    private lateinit var prefs: AppPreferences
    private lateinit var api: FakeApi

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = AppPreferences(context, FakeCredentialCipher())
        api = FakeApi()
    }

    @Test
    fun explicitSignOut_coldStartDoesNotAutoLoginOrRenew() = runTest {
        prefs.setNickname("小明")
        prefs.setIdentity("old-sid")
        prefs.signOut() // identity="" + explicit_sign_out=true，nickname 保留
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()

        repo.restore()
        assertTrue(repo.authState.value is AuthState.SignedOut)
        val state = repo.authState.value as AuthState.SignedOut
        assertEquals("小明", state.prefillNickname)
        assertEquals(0, api.getSessionCalls)
        assertEquals(0, api.createSessionCalls)
        assertEquals("", prefs.identity())
        assertTrue(prefs.explicitSignOut())
        assertEquals("小明", prefs.nickname())
    }

    @Test
    fun blankNickname_restoreSignedOutWithoutApi() = runTest {
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        repo.restore()
        assertTrue(repo.authState.value is AuthState.SignedOut)
        assertEquals(0, api.getSessionCalls)
        assertEquals(0, api.createSessionCalls)
    }

    @Test
    fun restore_getSessionSuccess_signsInAndClearsExplicitFlag() = runTest {
        prefs.setNickname("旧名")
        prefs.setExplicitSignOut(true) // 即使显式退出标志残留，也由 restore 提前返回；这里验证正常路径
        prefs.markSignedIn()
        prefs.setIdentity("sid-1")
        api.getSessionResult = { ApiSession("sid-1", "新名", 99L) }
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        repo.restore()
        assertEquals(AuthState.SignedIn(com.lyrnox.qingliao.data.model.SessionProfile("sid-1", "新名")), repo.authState.value)
        assertEquals("新名", prefs.nickname())
        assertEquals("sid-1", prefs.identity())
        assertFalse(prefs.explicitSignOut())
        assertEquals(0, api.createSessionCalls)
        assertEquals("sid-1", repo.currentSessionId())
    }

    @Test
    fun restore_401_renewsOnceWithSavedNickname() = runTest {
        prefs.setNickname("小明")
        prefs.setIdentity("old-sid")
        api.getSessionResult = { null }
        api.createSessionResult = { ApiSession("renewed", it) }
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        repo.restore()
        assertEquals(1, api.getSessionCalls)
        assertEquals(1, api.createSessionCalls)
        assertEquals(listOf("小明"), api.createNicknames)
        assertEquals(AuthState.SignedIn(com.lyrnox.qingliao.data.model.SessionProfile("renewed", "小明")), repo.authState.value)
        assertEquals("renewed", prefs.identity())
        assertEquals("小明", prefs.nickname())
    }

    @Test
    fun restore_networkError_keepsOfflineSignedIn() = runTest {
        prefs.setNickname("小明")
        prefs.setIdentity("sid-1")
        api.getSessionResult = { throw ApiException(0, "网络不可用", ApiErrorKind.NETWORK) }
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        repo.restore()
        assertEquals(AuthState.SignedIn(com.lyrnox.qingliao.data.model.SessionProfile("sid-1", "小明")), repo.authState.value)
        assertEquals(0, api.createSessionCalls)
    }

    @Test
    fun restore_nonRetryableError_signsOutWithNotice() = runTest {
        prefs.setNickname("小明")
        prefs.setIdentity("sid-1")
        api.getSessionResult = { throw ApiException(400, "参数错误", ApiErrorKind.BAD_REQUEST) }
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        repo.restore()
        assertTrue(repo.authState.value is AuthState.SignedOut)
        val s = repo.authState.value as AuthState.SignedOut
        assertEquals("小明", s.prefillNickname)
        assertTrue(!s.notice.isNullOrBlank())
    }

    @Test
    fun signIn_validatesNormalizesAndPersists() = runTest {
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()

        // 空/空白/零宽字符 → 本地失败，不调用 API
        for (bad in listOf("", "   ", "\u200B\uFEFF\u00AD", "a".repeat(33))) {
            val r = repo.signIn(bad)
            assertTrue(r.isFailure)
        }
        assertEquals(0, api.createSessionCalls)

        api.createSessionResult = { ApiSession("sid-9", it) }
        val r = repo.signIn("  Ａ\u200Blice  ")
        assertTrue(r.isSuccess)
        // NFKC Ａ→A，去零宽，trim
        assertEquals(listOf("Alice"), api.createNicknames)
        assertEquals("Alice", prefs.nickname())
        assertEquals("sid-9", prefs.identity())
        assertFalse(prefs.explicitSignOut())
        assertEquals(AuthState.SignedIn(com.lyrnox.qingliao.data.model.SessionProfile("sid-9", "Alice")), repo.authState.value)
    }

    @Test
    fun signIn_failureKeepsExistingSignedInState() = runTest {
        prefs.setNickname("已登录")
        prefs.setIdentity("sid-1")
        prefs.markSignedIn()
        api.getSessionResult = { ApiSession("sid-1", "已登录") }
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        repo.restore()
        api.createSessionResult = { throw ApiException(500, "err", ApiErrorKind.SERVER) }
        val r = repo.changeNickname("新名")
        assertTrue(r.isFailure)
        assertEquals(AuthState.SignedIn(com.lyrnox.qingliao.data.model.SessionProfile("sid-1", "已登录")), repo.authState.value)
        assertEquals("已登录", prefs.nickname())
    }

    @Test
    fun signOut_clearsIdentityKeepsNicknameAndSetsExplicit() = runTest {
        prefs.setNickname("小明")
        prefs.setIdentity("sid-1")
        prefs.markSignedIn()
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        repo.signOut()
        assertEquals(1, api.clearAuthCalls)
        assertEquals("", prefs.identity())
        assertEquals("小明", prefs.nickname())
        assertTrue(prefs.explicitSignOut())
        val s = repo.authState.value as AuthState.SignedOut
        assertEquals("小明", s.prefillNickname)
        assertNull(repo.currentSessionId())
    }

    @Test
    fun expireSession_isIdempotentAndKeepsNickname() = runTest {
        prefs.setNickname("小明")
        prefs.setIdentity("sid-1")
        prefs.markSignedIn()
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        repo.expireSession()
        repo.expireSession()
        repo.expireSession()
        assertEquals(1, api.clearAuthCalls)
        assertEquals("", prefs.identity())
        assertEquals("小明", prefs.nickname())
        assertTrue(prefs.explicitSignOut())
        val s = repo.authState.value as AuthState.SignedOut
        assertEquals(ApiErrorMessages.SESSION_EXPIRED_MESSAGE, s.notice)
        assertEquals("小明", s.prefillNickname)
    }

    @Test
    fun sessionExpiredEvent_triggersExpireSession() = runTest {
        prefs.setNickname("小明")
        prefs.setIdentity("sid-1")
        prefs.markSignedIn()
        val repo = AuthRepository(api, prefs, backgroundScope)
        runCurrent()
        api.events.emit(ApiEvent.SessionExpired)
        runCurrent()
        assertTrue(repo.authState.value is AuthState.SignedOut)
        assertEquals(1, api.clearAuthCalls)
        assertTrue(prefs.explicitSignOut())
        assertEquals("", prefs.identity())
    }

    @Test
    fun normalizeAndValidateNickname_rules() {
        assertEquals("Alice", AuthRepository.normalizeNickname("  Ａ\u200B\u00ADlice  "))
        assertEquals("请填写昵称", AuthRepository.validateNickname(""))
        assertEquals("昵称最多 32 个字符", AuthRepository.validateNickname("a".repeat(33)))
        assertNull(AuthRepository.validateNickname("a".repeat(32)))
        assertNull(AuthRepository.validateNickname("😀".repeat(32)))
        assertEquals("昵称最多 32 个字符", AuthRepository.validateNickname("😀".repeat(33)))
    }
}
