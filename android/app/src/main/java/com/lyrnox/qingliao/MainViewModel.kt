package com.lyrnox.qingliao

import android.app.Application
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
    private var chatNext: String? = null
    private var socket: WebSocket? = null
    private var pingJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val s = api.getSession()
                if (s != null && s.nickname.isNotBlank()) {
                    store.setNickname(s.nickname); store.setIdentity(s.id); signedIn = true
                    refresh()
                }
            } catch (_: Exception) {}
            store.repairLegacyFriendRooms()
            refresh()
        }
    }

    fun refresh() {
        conversations = store.chats()
        friends = store.friends()
        archivedCount = store.chats(true).size
        nickname = store.nickname()
        identity = store.identity()
    }

    fun toast(s: String) { notice = s }
    fun clearNotice() { notice = null }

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

    fun createRoom(name: String, password: String, done: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val r = api.createRoom(name, password)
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
    fun markAllRead() { store.markAllRead(); refresh() }
    fun setFriendNote(roomId: String, note: String) { store.setFriendNote(roomId, note); refresh() }
    fun removeFriend(roomId: String) { store.removeFriend(roomId); refresh() }

    // ------------------------------------------------ chat screen

    fun openChat(c: Conversation) {
        closeChat()
        chat = c
        messages.clear()
        chatNext = null
        chatLoading = true
        chatError = null
        chatStatus = "正在连接…"
        chatTyping = ""
        chatMembers = 0
        viewModelScope.launch {
            try {
                val state = api.roomState(c.roomId)
                if (chat?.roomId == c.roomId) {
                    chat = c.copy(name = state.name.ifBlank { c.name })
                    chatStatus = "已连接"
                }
                val page = api.history(c.roomId)
                if (chat?.roomId != c.roomId) return@launch
                messages.clear(); messages.addAll(page.messages)
                chatNext = page.next
                for (m in page.messages) store.updatePreview(c.roomId, m.preview(), m.created, m.id)
                store.markRead(c.roomId); refresh()
                chatLoading = false
                connectSocket(c.roomId)
            } catch (e: Exception) {
                chatLoading = false
                chatError = e.message ?: "加载失败"
                chatStatus = "连接失败"
            }
        }
    }

    private fun connectSocket(roomId: String) {
        socket?.close(1000, "换房")
        pingJob?.cancel()
        socket = api.openSocket(roomId, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                viewModelScope.launch {
                    if (chat?.roomId == roomId) chatStatus = "已连接"
                    pingJob = viewModelScope.launch {
                        while (true) { delay(25000); try { webSocket.send("ping") } catch (_: Exception) {} }
                    }
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                viewModelScope.launch { if (chat?.roomId == roomId) handleEvent(text) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                viewModelScope.launch { if (chat?.roomId == roomId) chatStatus = "已断开，正在重连…" }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                viewModelScope.launch { if (chat?.roomId == roomId && code != 1000) chatStatus = "已断开" }
            }
        })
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
                messages.addAll(0, page.messages)
                chatNext = page.next
            } catch (e: Exception) { chatError = e.message }
            chatLoading = false
        }
    }

    fun sendMessage() {
        val c = chat ?: return
        val text = chatInput.trim()
        if (text.isEmpty() || chatSending) return
        chatInput = ""
        chatSending = true
        viewModelScope.launch {
            try {
                val m = api.sendMessage(c.roomId, text)
                if (m.id.isNotEmpty() && messages.none { it.id == m.id }) messages.add(m)
                store.noteMessage(c.roomId, m.preview(), m.created, false, m.id)
                refresh()
            } catch (e: Exception) { chatError = e.message ?: "发送失败"; chatInput = text }
            chatSending = false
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
        pingJob?.cancel(); pingJob = null
        socket?.close(1000, "离开")
        socket = null
        chat = null
        chatError = null
        chatTyping = ""
    }

    fun sendTyping() {
        try { socket?.send("{\"type\":\"typing\"}") } catch (_: Exception) {}
    }

    override fun onCleared() {
        super.onCleared()
        pingJob?.cancel()
        socket?.close(1000, "退出")
    }

    private fun randomPassword(len: Int): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val rnd = java.security.SecureRandom()
        return (1..len).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }
}
