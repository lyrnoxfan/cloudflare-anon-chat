package com.lyrnox.qingliao

import android.app.Application
import android.content.ContentValues
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 1.0.0 全新架构：单一 ViewModel 管全部界面状态。 */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    val store = Store(app)
    val api = QingliaoApi(app)

    var nickname by mutableStateOf(store.nickname())
    var identity by mutableStateOf(store.identity())
    var tab by mutableStateOf(0) // 0 聊天 1 联系人 2 我的
    var conversations by mutableStateOf(store.chats())
    var friends by mutableStateOf(store.friends())
    var archivedCount by mutableStateOf(store.chats(true).size)
    var query by mutableStateOf("")
    var notice by mutableStateOf<String?>(null)
    var signedIn by mutableStateOf(store.nickname().isNotBlank())
    var pendingJoinRoom by mutableStateOf<String?>(null)
    var themeMode by mutableStateOf(store.themeMode())

    // 聊天页
    var chat by mutableStateOf<Conversation?>(null)
    val messages = mutableStateListOf<ChatMessage>()
    var chatStatus by mutableStateOf("")
    var chatMembers by mutableStateOf(0)
    var chatTyping by mutableStateOf("")
    var chatLoading by mutableStateOf(false)
    var chatError by mutableStateOf<String?>(null)
    var chatInput by mutableStateOf("")
    var chatSending by mutableStateOf(false)
    var chatUploading by mutableStateOf(false)
    var recording by mutableStateOf(false)
    var recordSeconds by mutableStateOf(0)
    var chatHasMore by mutableStateOf(false)
    val chatMemberNames = mutableStateListOf<String>()
    private var chatNext: String? = null
    private var socket: WebSocket? = null
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0
    private var needsResync = false
    private var socketGeneration = 0
    private val drafts = HashMap<String, String>()
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var recordTickJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val s = api.getSession()
                if (s != null && s.nickname.isNotBlank()) {
                    store.setNickname(s.nickname); store.setIdentity(s.id); signedIn = true
                    refresh()
                } else {
                    val savedName = store.nickname().trim()
                    if (savedName.isNotEmpty()) {
                        try {
                            val renewed = api.createSession(savedName)
                            store.setNickname(renewed.nickname.ifBlank { savedName })
                            store.setIdentity(renewed.id)
                            signedIn = true
                            refresh()
                        } catch (_: Exception) {
                            signedIn = false
                        }
                    } else {
                        signedIn = false
                    }
                }
            } catch (_: Exception) {
                // 离线时保留本地昵称对应的已登录状态，先展示缓存的会话；网络恢复后可继续用。
                signedIn = store.nickname().isNotBlank()
            }
            store.repairLegacyFriendRooms()
            refresh()
        }
    }

    fun switchTab(index: Int) {
        if (tab != index) { tab = index; query = "" }
    }

    fun refresh() {
        conversations = store.chats()
        friends = store.friends()
        archivedCount = store.chats(true).size
        nickname = store.nickname()
        identity = store.identity()
    }

    fun changeThemeMode(mode: Int) {
        val m = mode.coerceIn(0, 2)
        store.setThemeMode(m); themeMode = m
    }

    fun toast(s: String) { notice = s }
    fun clearNotice() { notice = null }

    private fun authExpired() {
        signedIn = false
        closeChat()
        toast("会话已过期，请重新输入昵称")
    }

    // ------------------------------------------------ session

    fun signIn(name: String, done: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val s = api.createSession(name)
                store.setNickname(s.nickname.ifBlank { name }); store.setIdentity(s.id)
                signedIn = true
                refresh()
                done(null)
            } catch (e: Exception) { done(e.message ?: "登录失败") }
        }
    }

    fun signOut() {
        api.clearAuth()
        store.setIdentity("")
        closeChat()
        pendingJoinRoom = null
        signedIn = false
        toast("已退出当前身份")
    }

    fun saveNickname(name: String, done: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val s = api.createSession(name)
                store.setNickname(s.nickname.ifBlank { name }); store.setIdentity(s.id)
                refresh(); done(null)
            } catch (e: Exception) { done(e.message ?: "修改昵称失败") }
        }
    }

    // ------------------------------------------------ friend code & rooms

    fun myFriendCode(done: (String?, String?) -> Unit) {
        val existing = store.ownFriendCode()
        if (existing.isNotEmpty()) { done(existing, null); return }
        val nick = store.nickname().trim()
        if (nick.isEmpty()) { done(null, "请先设置昵称"); return }
        viewModelScope.launch {
            try {
                val roomName = "$nick 的好友房"
                val pwd = randomPassword(16)
                val r = api.createRoom(roomName, pwd)
                if (r.id.isEmpty()) throw Exception("服务器没有返回房号")
                store.setOwnFriendCode(r.id, nick, pwd)
                store.touchRoom(r.id, roomName, pwd)
                refresh()
                done(FriendCode.encode(r.id, nick, pwd), null)
            } catch (e: Exception) { done(null, e.message ?: "生成好友码失败") }
        }
    }

    fun addFriend(raw: String, done: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val p = FriendCode.parse(raw)
                api.joinRoom(p.roomId, p.password)
                store.addFriend(p.roomId, p.name, p.password)
                store.touchRoom(p.roomId, p.name, p.password)
                refresh(); done(null)
            } catch (e: Exception) { done(e.message ?: "添加好友失败") }
        }
    }

    fun createRoom(name: String, password: String, customRoomId: String? = null, done: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val r = api.createRoom(name, password, customRoomId)
                store.touchRoom(r.id, r.name.ifBlank { name }, password)
                refresh(); openChat(Conversation(r.id, r.name.ifBlank { name }, "room", password = password))
                done(null)
            } catch (e: Exception) { done(e.message ?: "创建房间失败") }
        }
    }

    fun joinRoom(roomId: String, password: String, done: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val r = api.joinRoom(roomId, password)
                store.touchRoom(roomId, r.name.ifBlank { "私密房间" }, password)
                refresh(); openChat(Conversation(roomId, r.name.ifBlank { "私密房间" }, "room", password = password))
                done(null)
            } catch (e: Exception) { done(e.message ?: "加入房间失败") }
        }
    }

    // ------------------------------------------------ conversation management

    fun setPinned(c: Conversation, v: Boolean) { store.setPinned(c.roomId, v); refresh() }
    fun setMuted(c: Conversation, v: Boolean) { store.setMuted(c.roomId, v); refresh() }
    fun setArchived(c: Conversation, v: Boolean) { store.setArchived(c.roomId, v); refresh() }
    fun removeConversation(c: Conversation) { store.removeConversation(c.roomId); refresh() }
    fun markRead(c: Conversation) { store.markRead(c.roomId); refresh() }
    fun markUnread(c: Conversation) { store.markUnread(c.roomId); refresh() }
    fun markAllRead() { store.markAllRead(); refresh() }
    fun clearMediaCache() {
        api.clearMediaCache()
        toast("已清除图片缓存")
    }

    fun clearLocalRooms() {
        for (c in store.chats(false)) if (c.kind == "room") store.removeConversation(c.roomId)
        for (c in store.chats(true)) if (c.kind == "room") store.removeConversation(c.roomId)
        refresh()
    }
    fun setFriendNote(roomId: String, note: String) { store.setFriendNote(roomId, note); refresh() }
    fun removeFriend(roomId: String) { store.removeFriend(roomId); refresh() }

    // ------------------------------------------------ chat screen

    fun openChat(c: Conversation) {
        closeChat()
        chat = c
        chatInput = drafts[c.roomId] ?: ""
        messages.clear()
        chatNext = null
        chatHasMore = false
        chatLoading = true
        chatError = null
        chatStatus = "正在连接…"
        chatTyping = ""
        chatMembers = 0
        chatMemberNames.clear()
        viewModelScope.launch {
            try {
                val state: RoomInfo = try {
                    api.roomState(c.roomId)
                } catch (e: ApiException) {
                    if (e.code == 403 && c.password.isNotEmpty()) {
                        api.joinRoom(c.roomId, c.password)
                        api.roomState(c.roomId)
                    } else throw e
                }
                if (chat?.roomId == c.roomId) {
                    val name = state.name.ifBlank { c.name }
                    chat = c.copy(name = name)
                    if (state.name.isNotBlank()) store.touchRoom(c.roomId, state.name, c.password)
                    chatStatus = "已连接"
                }
                val page = api.history(c.roomId)
                if (chat?.roomId != c.roomId) return@launch
                messages.clear(); messages.addAll(page.messages)
                chatNext = page.next
                chatHasMore = !page.next.isNullOrBlank()
                for (m in page.messages) store.updatePreview(c.roomId, m.preview(), m.created, m.id)
                store.markRead(c.roomId); refresh()
                chatLoading = false
                connectSocket(c.roomId)
            } catch (e: Exception) {
                if (e is ApiException && e.code == 401) { authExpired(); return@launch }
                if (chat?.roomId != c.roomId) return@launch
                chatLoading = false
                chatError = e.message ?: "加载失败"
                chatStatus = "连接失败"
            }
        }
    }

    private fun connectSocket(roomId: String, resync: Boolean = false) {
        reconnectJob?.cancel(); reconnectJob = null
        pingJob?.cancel(); pingJob = null
        if (!resync) reconnectAttempt = 0
        needsResync = resync
        socketGeneration++
        val gen = socketGeneration
        socket?.close(1000, "换房")
        socket = api.openSocket(roomId, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                viewModelScope.launch {
                    if (chat?.roomId != roomId || gen != socketGeneration) return@launch
                    chatStatus = "已连接"
                    reconnectAttempt = 0
                    reconnectJob?.cancel(); reconnectJob = null
                    pingJob?.cancel()
                    pingJob = viewModelScope.launch {
                        while (true) { delay(25000); try { webSocket.send("ping") } catch (_: Exception) {} }
                    }
                    if (needsResync) {
                        needsResync = false
                        resyncHistory(roomId)
                    }
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                viewModelScope.launch { if (chat?.roomId == roomId && gen == socketGeneration) handleEvent(text) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                viewModelScope.launch {
                    if (chat?.roomId != roomId || gen != socketGeneration) return@launch
                    chatStatus = "已断开，正在重连…"
                    scheduleReconnect(roomId, gen)
                }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                viewModelScope.launch {
                    if (chat?.roomId != roomId || gen != socketGeneration) return@launch
                    if (code == 1000) return@launch
                    chatStatus = "已断开，正在重连…"
                    scheduleReconnect(roomId, gen)
                }
            }
        })
    }

    fun reconnectNow() {
        val roomId = chat?.roomId ?: return
        reconnectJob?.cancel(); reconnectJob = null
        reconnectAttempt = 0
        chatStatus = "正在重连…"
        connectSocket(roomId, resync = true)
    }

    private fun scheduleReconnect(roomId: String, gen: Int) {
        if (reconnectJob?.isActive == true) return
        val delayMs = when (reconnectAttempt) {
            0 -> 1000L
            1 -> 2000L
            2 -> 4000L
            3 -> 8000L
            else -> 15000L
        }
        if (reconnectAttempt < 4) reconnectAttempt++
        needsResync = true
        reconnectJob = viewModelScope.launch {
            delay(delayMs)
            reconnectJob = null
            if (chat?.roomId == roomId && gen == socketGeneration) connectSocket(roomId, resync = true)
        }
    }

    private fun resyncHistory(roomId: String) {
        viewModelScope.launch {
            try {
                val page = api.history(roomId)
                if (chat?.roomId != roomId) return@launch
                val known = HashSet<String>()
                for (m in messages) if (m.id.isNotEmpty()) known.add(m.id)
                val fresh = page.messages.filter { it.id.isNotEmpty() && known.add(it.id) }
                if (fresh.isNotEmpty()) {
                    messages.addAll(fresh)
                    for (m in fresh) store.updatePreview(roomId, m.preview(), m.created, m.id)
                }
                store.markRead(roomId); refresh()
            } catch (_: Exception) {}
        }
    }

    private fun handleEvent(text: String) {
        try {
            val e = JSONObject(text)
            when (e.optString("type")) {
                "message" -> {
                    val o = e.optJSONObject("message") ?: return
                    val m = messageOf(o)
                    if (messages.none { it.id == m.id }) messages.add(m)
                    store.noteMessage(chat?.roomId ?: "", m.preview(), m.created, !m.mine, m.id)
                    store.markRead(chat?.roomId ?: ""); refresh()
                }
                "presence" -> {
                    chatMembers = e.optInt("count", e.optJSONArray("members")?.length() ?: 0)
                    val arr = e.optJSONArray("members")
                    chatMemberNames.clear()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i)
                            val nick = if (o != null) o.optString("nickname", "") else arr.optString(i)
                            if (nick.isNotBlank() && !chatMemberNames.contains(nick)) chatMemberNames.add(nick)
                        }
                    }
                }
                "deleted" -> {
                    val id = e.optString("id")
                    val idx = messages.indexOfFirst { it.id == id }
                    if (idx >= 0) messages[idx] = messages[idx].copy(deleted = true, text = "")
                }
                "typing" -> {
                    chatTyping = e.optString("nickname") + " 正在输入…"
                    viewModelScope.launch { delay(3000); if (chatTyping.startsWith(e.optString("nickname"))) chatTyping = "" }
                }
                "ready" -> { chatStatus = "已连接" }
            }
        } catch (_: Exception) {}
    }

    private fun messageOf(o: JSONObject): ChatMessage = ChatMessage(
        id = o.optString("id"), nickname = o.optString("nickname"),
        authorId = o.optString("authorId", o.optString("author")),
        kind = o.optString("kind", "text"), text = o.optString("text", ""),
        mine = o.optBoolean("mine", false), created = o.optLong("created", 0L),
        deleted = o.optInt("deleted", 0) != 0 || o.optBoolean("deleted", false),
        filename = o.optString("filename", ""), mime = o.optString("mime", ""),
        size = o.optLong("size", 0L), duration = o.optDouble("duration", 0.0)
    )

    fun loadMore() {
        val c = chat ?: return
        val next = chatNext ?: return
        if (chatLoading) return
        chatLoading = true
        viewModelScope.launch {
            try {
                val page = api.history(c.roomId, next)
                val known = messages.mapTo(HashSet<String>()) { it.id }
                val older = page.messages.filter { it.id.isEmpty() || known.add(it.id) }
                messages.addAll(0, older)
                chatNext = page.next
                chatHasMore = !page.next.isNullOrBlank()
            } catch (e: Exception) { chatError = e.message }
            chatLoading = false
        }
    }

    fun sendMessage() {
        val c = chat ?: return
        val text = chatInput.trim()
        if (text.isEmpty() || chatSending) return
        chatError = null
        chatInput = ""
        chatSending = true
        viewModelScope.launch {
            try {
                val m = api.sendMessage(c.roomId, text)
                drafts.remove(c.roomId)
                if (m.id.isNotEmpty() && messages.none { it.id == m.id }) messages.add(m)
                store.noteMessage(c.roomId, m.preview(), m.created, false, m.id)
                refresh()
            } catch (e: Exception) {
                if (e is ApiException && e.code == 401) { authExpired(); return@launch }
                if (chat?.roomId == c.roomId) {
                    chatError = e.message ?: "发送失败"
                    chatInput = text
                }
            }
            chatSending = false
        }
    }

    fun toggleRecording() {
        if (recording) stopRecordingAndSend() else startRecording()
    }

    @Suppress("DEPRECATION")
    private fun startRecording() {
        val app = getApplication<Application>()
        val f = File(app.cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        try {
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(app) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64000)
            r.setAudioSamplingRate(44100)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r; recordFile = f; recording = true; recordSeconds = 0
            recordTickJob?.cancel()
            recordTickJob = viewModelScope.launch {
                while (recording) {
                    delay(1000)
                    recordSeconds += 1
                    if (recordSeconds >= 60) { stopRecordingAndSend(); break }
                }
            }
        } catch (e: Exception) {
            try { recorder?.release() } catch (_: Exception) {}
            recorder = null; f.delete()
            chatError = "无法开始录音：${e.message ?: "未知错误"}"
        }
    }

    private fun stopRecordingAndSend() {
        val r = recorder ?: return
        recorder = null
        recordTickJob?.cancel(); recordTickJob = null
        val seconds = recordSeconds.coerceAtLeast(1)
        recording = false
        try { r.stop() } catch (_: Exception) {}
        try { r.release() } catch (_: Exception) {}
        val f = recordFile ?: return
        recordFile = null
        if (f.length() < 500) { f.delete(); chatError = "录音时间太短"; return }
        val c = chat ?: run { f.delete(); return }
        chatUploading = true; chatError = null
        viewModelScope.launch {
            try {
                val m = api.uploadMessage(c.roomId, Uri.fromFile(f), "audio", "语音 ${seconds}s.m4a", "audio/mp4", seconds.toDouble())
                if (m.id.isNotEmpty() && messages.none { it.id == m.id }) messages.add(m)
                store.noteMessage(c.roomId, m.preview(), m.created, false, m.id)
                refresh()
            } catch (e: Exception) {
                if (e is ApiException && e.code == 401) { authExpired(); return@launch }
                chatError = e.message ?: "语音发送失败"
            } finally {
                chatUploading = false
                f.delete()
            }
        }
    }

    private fun cancelRecording() {
        recordTickJob?.cancel(); recordTickJob = null
        recording = false
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        recordFile?.delete(); recordFile = null
    }

    fun sendAttachment(uri: Uri) {
        val c = chat ?: return
        if (chatUploading) return
        chatUploading = true
        chatError = null
        viewModelScope.launch {
            try {
                val m = api.uploadMessage(c.roomId, uri)
                if (m.id.isNotEmpty() && messages.none { it.id == m.id }) messages.add(m)
                store.noteMessage(c.roomId, m.preview(), m.created, false, m.id)
                refresh()
            } catch (e: Exception) {
                if (e is ApiException && e.code == 401) { authExpired(); return@launch }
                chatError = e.message ?: "上传失败"
            } finally {
                chatUploading = false
            }
        }
    }

    fun saveMedia(m: ChatMessage) {
        val roomId = chat?.roomId ?: return
        viewModelScope.launch {
            try {
                val bytes = api.loadMedia(roomId, m.id) ?: throw Exception("下载失败")
                val base = (if (m.filename.isNotBlank()) m.filename else "qingliao-${m.id}")
                    .replace('/', '_').replace('\\', '_').take(80)
                val app = getApplication<Application>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, base)
                        put(MediaStore.MediaColumns.MIME_TYPE, m.mime.ifBlank { "application/octet-stream" })
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Qingliao")
                    }
                    val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw Exception("无法创建文件")
                    val out = app.contentResolver.openOutputStream(uri) ?: throw Exception("无法写入文件")
                    out.use { it.write(bytes) }
                    toast("已保存到 下载/Qingliao/$base")
                } else {
                    val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir
                    if (!dir.exists()) dir.mkdirs()
                    val f = File(dir, base)
                    f.writeBytes(bytes)
                    toast("已保存到 ${f.absolutePath}")
                }
            } catch (e: Exception) { chatError = e.message ?: "下载失败" }
        }
    }

    fun deleteMessage(m: ChatMessage) {
        val c = chat ?: return
        viewModelScope.launch {
            try { api.deleteMessage(c.roomId, m.id); val i = messages.indexOfFirst { it.id == m.id }; if (i >= 0) messages[i] = messages[i].copy(deleted = true, text = "") }
            catch (e: Exception) { chatError = e.message }
        }
    }

    fun closeChat() {
        cancelRecording()
        chat?.let { c ->
            if (chatInput.isNotBlank()) drafts[c.roomId] = chatInput else drafts.remove(c.roomId)
        }
        chatInput = ""
        reconnectJob?.cancel(); reconnectJob = null
        pingJob?.cancel(); pingJob = null
        socketGeneration++
        reconnectAttempt = 0
        needsResync = false
        socket?.close(1000, "离开")
        socket = null
        chat = null
        chatNext = null
        chatHasMore = false
        chatLoading = false
        chatError = null
        chatTyping = ""
        chatMembers = 0
        chatMemberNames.clear()
    }

    fun sendTyping() {
        try { socket?.send("{\"type\":\"typing\"}") } catch (_: Exception) {}
    }

    fun searchMessages(q: String, done: (List<ChatMessage>?, String?) -> Unit) {
        val c = chat
        if (c == null) { done(null, "请先打开房间"); return }
        val query = q.trim()
        if (query.isEmpty()) { done(emptyList(), null); return }
        viewModelScope.launch {
            try { done(api.search(c.roomId, query), null) }
            catch (e: Exception) { done(null, e.message ?: "搜索失败") }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cancelRecording()
        reconnectJob?.cancel()
        pingJob?.cancel()
        socket?.close(1000, "退出")
    }

    private fun randomPassword(len: Int): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val rnd = java.security.SecureRandom()
        return (1..len).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }
}
