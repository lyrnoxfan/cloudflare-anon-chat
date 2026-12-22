package com.lyrnox.qingliao.feature.media

import com.lyrnox.qingliao.core.network.ApiEvent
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
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MediaCacheTest {
    private class FakeApi : QingliaoApi {
        override val events: SharedFlow<ApiEvent> = MutableSharedFlow()
        val resolveThreads = mutableListOf<String>()
        val downloadThreads = mutableListOf<String>()
        var failure: Throwable? = null

        override suspend fun resolveDownloadUrl(roomId: String, messageId: String): String {
            resolveThreads += Thread.currentThread().name
            failure?.let { throw it }
            return "https://example.test/audio"
        }

        override suspend fun download(
            url: String,
            dest: File,
            range: LongRange?,
            onProgress: (Long) -> Unit,
        ): File {
            downloadThreads += Thread.currentThread().name
            dest.parentFile?.mkdirs()
            dest.writeBytes(byteArrayOf(1, 2, 3, 4))
            return dest
        }

        override suspend fun getSession(): ApiSession? = error("unused")
        override suspend fun createSession(nickname: String): ApiSession = error("unused")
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
        override fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket = error("unused")
        override fun clearAuth() = Unit
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun downloadAndCacheAlwaysRunOffMainThread() = runTest {
        val root = kotlin.io.path.createTempDirectory("media-cache-test").toFile()
        val api = FakeApi()
        val loader = CachedMediaFileLoader(api, root)

        val result = loader.ensureCached("lobby", "message-1", "audio")

        assertTrue(result.isSuccess)
        assertEquals(4L, result.getOrThrow().length())
        assertTrue(api.resolveThreads.single().startsWith("DefaultDispatcher-worker"))
        assertTrue(api.downloadThreads.single().startsWith("DefaultDispatcher-worker"))
        root.deleteRecursively()
    }

    @Test
    fun failureKeepsRealCauseInsteadOfGenericMediaMessage() = runTest {
        val root = kotlin.io.path.createTempDirectory("media-cache-test").toFile()
        val api = FakeApi().apply { failure = IllegalStateException("root-cause") }
        val loader = CachedMediaFileLoader(api, root)

        val result = loader.ensureCached("lobby", "message-2", "audio")

        assertTrue(result.isFailure)
        assertEquals("root-cause", result.exceptionOrNull()?.message)
        root.deleteRecursively()
    }
}
