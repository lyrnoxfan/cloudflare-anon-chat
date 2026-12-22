# 轻聊 Android 2.0 数据与接口契约

- 适用：T2–T12
- 后端基线：`src/index.ts`、`src/room.ts`、`src/shared.ts`、`src/search.ts`、`migrations/0001_initial.sql`（只读，不改）
- 客户端基线：Android `1.3.3`（`583eb37`）

本文是 2.0 客户端与现有后端的唯一接口说明，以及 Room v1、SharedPreferences 迁移和 Repository 接口的契约。与 [ARCHITECTURE.md](ARCHITECTURE.md) 冲突时，接口字段以本文为准。

---

## 1. HTTP 接口契约（保持不变）

### 1.1 通用约定

- `BASE = "https://chat.lyrnox.com"`；请求/响应均为 UTF-8 JSON（下载内容除外）。
- 除 `GET` 与 WebSocket 外，所有 `/api/**` 请求必须带 `Origin: https://chat.lyrnox.com`；客户端统一为所有 `/api/**` 非 GET 请求和 WebSocket 握手加该头。
- 认证：HttpOnly cookie `chat=<token>`，`SameSite=Strict; Path=/; Max-Age=604800`（HTTPS 下带 `Secure`）。客户端只保留名为 `chat` 的 cookie，经 `CredentialCipher` 加密后存到 `qingliao_auth` 的 `cookie_enc` 键（不写明文 `cookie`；旧明文键首次启动迁移后删除）。
- 本地备份：Manifest 保持 `allowBackup=false`，并配置 `android:dataExtractionRules="@xml/data_extraction_rules"`（API 31+）与 `android:fullBackupContent="@xml/backup_rules"`（API 26–30）；两份 XML 对 `root/file/database/sharedpref/external` 全部 `exclude path="."`，云备份与设备迁移均不带走 cookie、口令、数据库或缓存。
- 请求体上限 64 KiB；JSON 解析失败返回 400。
- 错误响应统一为 `{"error":"<中文提示>"}`；客户端按 HTTP 状态 + `error` 文案映射为 `ApiException`。
- 服务端时间戳为毫秒（`Long`）；消息 `created`、`deleted`、`duration` 等字段可能为 `null`/缺失，解析必须容错。
- 响应头 `Cache-Control: no-store`；客户端不得缓存 API JSON 响应（媒体文件除外）。

### 1.2 接口表

| 方法 | 路径 | 请求体 / 查询 | 成功响应 | 主要错误 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `POST` | `/api/session` | `{"nickname":"..."}` | `200 {"id","nickname","expires","limits","sfu"}` + `Set-Cookie: chat=...` | 400 昵称空/非法；429 限流；503 密钥/HTTPS 配置 | 已带有效 cookie 时更新当前会话昵称并返回同一 `id`；否则新建匿名会话。昵称 NFKC + 去零宽 + trim，长度 1–32。限流 `session:ip` 30 次/小时。 |
| `GET` | `/api/session` | 无 | `200 {"id","nickname","expires","limits","sfu"}` | 401 未登录/过期 | 校验 cookie；客户端 `getSession()` 对 401 返回 `null`。 |
| `POST` | `/api/rooms` | `{"name":"...","password":"..."}` | `201 {"id","name","kind":"private"}` | 400 参数/口令；429 建房限流；503 创建失败 | 服务端口令最小 1、最大 128；客户端创建 UI 仍要求 ≥ 8。`name` trim 后 1–80。房间 `id` 为 10 位数字字符串（兼容旧 UUID）。限流：IP 5 次/小时、会话 5 次/小时。 |
| `POST` | `/api/r/{roomId}/join` | `{"password":"..."}` | `200 {"id","name","kind"}` | 403 口令错误；404 房间不存在；429 限流 | 私房写入/续期 `room_sessions` 授权 2 小时；公共大厅无需口令。限流：IP 40/分钟、IP+房间 10/分钟、会话+房间 10/分钟。 |
| `GET` | `/api/r/{roomId}/state` | 无 | `200 {"room":{"id","name","kind"},"call":...}` | 401；403 授权过期；404 | 2.0 只取 `room`，忽略 `call`。私房需有效授权。 |
| `GET` | `/api/r/{roomId}/history` | `?before=<opaque>`（可选） | `200 {"messages":[ApiMessage...],"next":"<base64>"\|null}` | 400 游标无效；401；403；404 | 每页最多 50 条，`messages` 按 `(created,id)` 升序；`next` 是不透明游标，原样回传；无更多时 `null`。 |
| `POST` | `/api/r/{roomId}/send` | `{"text":"...","clientId":"..."}` | `200 {"message":ApiMessage}` | 400 参数/空文本；401；403；409 clientId 已用于上传；429 | 文本 1–4000 字符；`clientId` 1–80 字符。按 `(room_id, author, client_id)` 幂等：重复请求返回同一消息。限流：会话 40/分钟、IP 100/分钟。 |
| `POST` | `/api/r/{roomId}/delete/{messageId}` | `{}` | `200 {}` | 401；403 非本人会话消息；404 | 只允许删除当前匿名会话（`author == 当前 session.id`）发送的消息；同时广播 `deleted` 事件并清理媒体对象。限流 40/分钟/会话。 |
| `GET` | `/api/r/{roomId}/search` | `?q=<关键词>` | `200 {"query":"...","results":[ApiSearchHit...]}` | 400 空/超长；401；403；429 | 关键词 1–80 字符，最多 50 条；匹配未删除消息的 `text` 或 `filename`，返回片段 `snippet`。限流 30/分钟/会话。 |
| `POST` | `/api/r/{roomId}/upload` | `{"clientId","size","mime","filename","kind?","duration?"}` | `200 {"id","url","mime","expires"}` | 400；401；403；409 clientId 已用于消息；410 上传已过期；413 超限；415 类型不支持；429 | 创建上传票据，`expires` 为当前 + 120 秒。同一 `clientId` 存在未过期 pending 上传时返回同一上传；已取消/已完成/已过期分别 409/409/410。`url` 可能是 R2 预签名地址或同源代理上传地址。 |
| `PUT` | 上传票据 `url` | 原始文件字节 | `200 {}` | 403 授权无效/过期；409 状态变化；413 大小不符；415 类型不符；429 | 必须精确匹配 `Content-Length` 与 `Content-Type`；流式发送；`url` 不落盘、不写日志。 |
| `POST` | `/api/r/{roomId}/confirm-upload/{uploadId}` | `{}` | `200 {"message":ApiMessage}` | 401；403；404；409 上传尚未完成；410 已失效；413 实际内容不符 | 将 staging 对象提交到 final key 并创建消息、广播 `message`；已 complete 时幂等返回同一消息。 |
| `POST` | `/api/r/{roomId}/cancel-upload/{uploadId}` | `{}` | `200 {}` 或 `200 {"message":ApiMessage}` | 401；403；404 | 若上传已 complete，服务端返回 `{"message":...}`（取消竞态输给 confirm），客户端必须按已发送对账，不能删除消息；返回 `{}` 才表示取消成功。失败可忽略，服务端 sweeper 兜底。 |
| `GET` | `/api/r/{roomId}/download/{messageId}` | 可选 `?ticket=...` | 无 ticket：`200 {"url":"...?ticket=..."}`；有 ticket：`200/206` 字节流 | 401；403；404；授权/票据过期 403 | 首次获取 60 秒有效 capability URL；下载目标支持 `Range`。2.0 不把带 ticket URL 落盘/打日志。 |

### 1.3 服务端限额（`src/shared.ts` / `src/search.ts`）

| 项 | 值 | 客户端处理 |
| --- | --- | --- |
| 昵称 | 1–32（NFKC，去 `\u200B-\u200D\uFEFF\u00AD`，trim） | 本地同样规范化并校验；超长就地报错 |
| 房间名 | 1–80 | 本地校验 |
| 房间口令 | 服务端 1–128；客户端创建/加入 8–128 | 本地校验；好友码解析允许 1–128（兼容旧码） |
| 文字 | 1–4000 | 本地校验；空白不发送 |
| 图片 / 语音 | 各 10 MiB | 本地拦截并提示 |
| 视频 | 100 MiB | 本地拦截并提示 |
| 文件 | 50 MiB | 本地拦截并提示 |
| 录音时长 | 服务端 0–7200 秒；客户端录制 60 秒 | 本地限制 |
| 文件名 / MIME / clientId | 180 / 100 / 80 字符 | 本地截断/校验 |
| 房间成员 | 8 | 服务端限制；客户端展示服务端错误 |
| 搜索 | 关键词 80 字符，结果 50 条 | 本地限制 |
| 匿名会话 | 7 天 | 冷启动可自动续期一次；运行期 401 回登录 |
| 私房授权 | 2 小时 | 403 自动用本地口令 rejoin 一次 |
| 上传票据 | 120 秒 | 过期后重新申请；不持久化 URL |
| 上传字节预算 | 会话 200 MiB/小时；IP 500 MiB/小时 | 客户端 Outbox 本地磁盘预算 512 MiB、同时仅 1 个上传任务；429 退避不紧循环 |

### 1.4 媒体类型判定（必须与后端一致）

后端 `mediaKind(mime, requestedKind)`：

1. `requestedKind == "audio"`：MIME 基类型属于 `audio/webm`、`audio/ogg`、`audio/mp4`、`audio/mpeg`、`audio/wav` → `audio`；否则 415。
2. MIME 基类型属于 `image/png`、`image/jpeg`、`image/gif`、`image/webp` → `image`。
3. MIME 基类型属于 `video/mp4`、`video/webm`、`video/ogg`、`video/quicktime` → `video`。
4. 其余 → `file`。

客户端 `MediaRepository.prepareFromUri/prepareRecording` 必须按同一规则计算 `kind`；图片/视频渲染只认上述 MIME，其他按文件展示。

### 1.5 Wire 模型（`core/network/ApiModels.kt`，T2）

```kotlin
data class ApiSession(val id: String, val nickname: String, val expires: Long = 0L)
data class ApiRoom(val id: String, val name: String, val kind: String = "private")

data class ApiMessage(
    val id: String,
    val clientId: String = "",       // 解析 client_id 或 clientId，兼容缺失/null
    val nickname: String = "",
    val authorId: String = "",       // 解析 authorId 或 author
    val kind: String = "text",       // text/system/image/audio/video/file
    val text: String = "",
    val mine: Boolean = false,       // 仅 wire 值；落库/领域模型用 authorId 重新计算
    val created: Long = 0L,
    val deleted: Boolean = false,    // 兼容 0/1 与 true/false
    val filename: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val duration: Double = 0.0,
)

data class ApiHistoryPage(val messages: List<ApiMessage>, val next: String?)
data class ApiSearchHit(
    val id: String, val nickname: String, val authorId: String, val mine: Boolean,
    val kind: String, val snippet: String, val filename: String, val created: Long,
)

data class UploadRequest(
    val clientId: String, val size: Long, val mime: String, val filename: String,
    val kind: String? = null, val duration: Double? = null,
)
data class UploadTicket(val id: String, val url: String, val mime: String, val expires: Long)

enum class ApiErrorKind {
    UNAUTHORIZED, FORBIDDEN, NOT_FOUND, CONFLICT, GONE,
    PAYLOAD_TOO_LARGE, UNSUPPORTED_MEDIA_TYPE, RATE_LIMITED,
    BAD_REQUEST, SERVER, NETWORK, TIMEOUT, PARSE, CANCELLED,
}

class ApiException(
    val status: Int,
    override val message: String,
    val kind: ApiErrorKind,
) : Exception(message) {
    val retryable: Boolean get() = kind in setOf(
        ApiErrorKind.NETWORK, ApiErrorKind.TIMEOUT,
        ApiErrorKind.SERVER, ApiErrorKind.RATE_LIMITED,
    )
}
```

解析容错：

- 消息 `text`/`filename`/`mime` 为 `null` 时转空串；`duration` 为 `null`/NaN/Infinity 时转 `0.0`；`deleted` 同时接受数字和布尔；`clientId` 同时接受 `client_id` 与 `clientId`。
- 未知 `kind` 按 `"text"` 处理；未知 WebSocket `type` 忽略。
- 响应体不是 JSON 或字段类型异常时抛 `ApiException(PARSE)`；不要用 `optString` 把 `null` 变成字符串 `"null"`。

---

## 2. WebSocket 契约（保持不变）

- 地址：`wss://chat.lyrnox.com/api/r/{roomId}/ws`；握手带 cookie 与 `Origin: https://chat.lyrnox.com`。
- 连接前必须已有该房间有效授权（私房 2 小时内）；否则握手失败/关闭。
- 服务端 → 客户端事件（JSON 文本）：

| `type` | 载荷 | 客户端处理 |
| --- | --- | --- |
| `ready` | `{"type":"ready","livePeer":...,"liveLease":...,"liveRelay":...}` | 连接就绪；重置退避；启动心跳；触发 `resyncLatest()`；忽略 live 字段（2.0 不接通话/协作） |
| `presence` | `{"type":"presence","members":[{"id","nickname"}],"count":N,"livePeers":[...]}` | 更新在线人数与成员名列表（去重）；忽略 `livePeers` |
| `message` | `{"type":"message","message":ApiMessage}` | 合并消息、对账 Outbox、更新会话摘要/未读；不重复插入 |
| `deleted` | `{"type":"deleted","id":"<messageId>"}` | 将对应消息标记 `deleted=true`，清空展示 |
| `typing` | `{"type":"typing","id":"<sid>","nickname":"..."}` | 显示“昵称 正在输入…”，3 秒后自动消失；新输入帧重置计时 |
| `pong` | `{"type":"pong"}` | 刷新心跳活跃时间 |

- 客户端 → 服务端：
  - 文本 `ping`：每 25 秒一次（服务端限速 12 次/分钟/会话）。
  - JSON `{"type":"typing"}`：用户输入时发送，服务端每连接至少间隔 1.5 秒广播一次；客户端本地节流到 1.5 秒一次。
  - 其他帧（live 信令）2.0 不发送。
- 关闭码：
  - `1000`：客户端主动离开/换房/退出，不重连。
  - `4003`：服务端“授权过期或消息无效”；客户端先 `GET /api/session` 区分会话过期还是房间授权过期（见 [ARCHITECTURE.md](ARCHITECTURE.md) §4.3），再决定回登录或 rejoin。rejoin 成功后不得立即重开连接：按退避序列（至少 1s，连续授权恢复 2/4/8/15s + 抖动）安排重连；连续自动 rejoin 上限 3 次/60 秒，超过进入 `AccessDenied` 并停止自动重连。
- 限流/容量：房间最多 200 条 WebSocket；单会话连接限速 30 次/分钟；ping 12 次/分钟。退避策略必须低于这些阈值。
- 心跳：`ready` 后每 25 秒发 `ping`；60 秒内没有任何入站帧视为死连接，主动关闭并重连。

---

## 3. 领域模型（`data/model/Models.kt`，T4）

```kotlin
data class SessionProfile(val id: String, val nickname: String)

enum class ConversationKind(val value: String) { LOBBY("lobby"), ROOM("room"), FRIEND("friend") }

data class Conversation(
    val roomId: String,
    val name: String,
    val kind: ConversationKind,
    val preview: String = "",
    val lastMessageAt: Long = 0L,
    val lastMessageId: String = "",
    val unreadCount: Int = 0,
    val password: String = "",     // 仅内存中的解密后口令；落库为 passwordCipher
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val archived: Boolean = false,
    val updatedAt: Long = 0L,
)

data class Friend(
    val roomId: String,
    val name: String,              // 好友码里的原始名称
    val note: String,              // 备注；展示优先 note
    val addedAt: Long,
    val conversation: Conversation? = null,
) {
    val displayName: String get() = note.ifBlank { name.ifBlank { roomId } }
}

enum class DeliveryState { SYNCED, PENDING, UPLOADING, SENDING, FAILED }

data class ChatMessage(
    val id: String,                // 已确认消息为服务端 id；仅 Outbox 的消息为空串
    val clientId: String = "",
    val roomId: String,
    val nickname: String = "",
    val authorId: String = "",
    val kind: String = "text",
    val text: String = "",
    val mine: Boolean = false,     // Repository 用 authorId == currentSessionId 计算
    val createdAt: Long = 0L,
    val deleted: Boolean = false,
    val filename: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val duration: Double = 0.0,
    val delivery: DeliveryState = DeliveryState.SYNCED,
    val localError: String? = null,
)

data class SearchResult(
    val id: String, val nickname: String, val kind: String,
    val snippet: String, val filename: String, val created: Long, val mine: Boolean,
)

data class MediaRef(val roomId: String, val messageId: String, val kind: String)

data class PreparedAttachment(
    val clientId: String,
    val file: File,                // 已复制到 cacheDir/outbox/
    val kind: String,              // text 不使用；image/audio/video/file
    val filename: String,
    val mime: String,
    val size: Long,
    val duration: Double = 0.0,
)

sealed interface AuthState {
    data object Restoring : AuthState
    data class SignedOut(val notice: String? = null, val prefillNickname: String = "") : AuthState
    data object SigningIn : AuthState
    data class SignedIn(val profile: SessionProfile) : AuthState
}

sealed interface LoadMoreResult {
    data class Success(val loaded: Int, val hasMore: Boolean) : LoadMoreResult
    data object NoMore : LoadMoreResult
    data class Error(val message: String, val retryable: Boolean) : LoadMoreResult
}

data class SyncState(
    val resyncing: Boolean = false,
    val gap: Boolean = false,       // 重连补偿达到上限仍未与锚点衔接
    val hasMore: Boolean = false,   // 服务端仍有更早分页
)
```

消息合并排序：

- 已确认消息按 `(createdAt ASC, id ASC)`。
- 仅 Outbox 的乐观消息排在已确认消息之后，按 `(createdAt ASC, clientId ASC)`；`delivery` 为 `PENDING/UPLOADING/SENDING/FAILED`。
- `mine` 一律由 `authorId == AuthRepository.currentSessionId()` 计算；不信任缓存或 wire 中的旧 `mine`。

---

## 4. Room v1 数据模型（`core/storage`，T3）

- 数据库文件：`qingliao.db`；`@Database(version = 1, exportSchema = true)`；禁止 `fallbackToDestructiveMigration`；schema 导出到 `android/app/schemas/com.lyrnox.qingliao.core.storage.AppDatabase/1.json` 并提交。
- 所有表只使用基本类型（String/Long/Int/Boolean/Double），不需要 TypeConverter。
- 布尔值由 Room 存为 INTEGER 0/1。
- 所有多表写入在 `RoomDatabase.withTransaction` 中完成。

### 4.1 `ConversationEntity` → 表 `conversations`

```kotlin
@Entity(
    tableName = "conversations",
    indices = [
        Index(value = ["archived", "pinned", "lastMessageAt"]),
        Index(value = ["lastMessageAt"]),
        Index(value = ["kind"]),
    ],
)
data class ConversationEntity(
    @PrimaryKey val roomId: String,
    val name: String,
    val kind: String,            // "lobby" | "room" | "friend"
    val preview: String,
    val lastMessageAt: Long,
    val lastMessageId: String,
    val unreadCount: Int,        // 0..9999
    val passwordCipher: String,  // 本机加密保存（AES-GCM Base64）；大厅为空串；禁止明文
    val pinned: Boolean,
    val muted: Boolean,
    val archived: Boolean,
    val updatedAt: Long,
)
```

规则：

- `lobby` 行固定存在：`roomId="lobby"`、`name="公共大厅"`、`kind="lobby"`、`preview` 默认“公开大厅 · 所有在线的人”、`unreadCount=0`、`archived=false`、`passwordCipher=""`。
- 会话列表排序：`lobby` 最前 → `pinned=true` 优先 → `lastMessageAt DESC` → `name ASC` → `roomId ASC`；归档列表不含 lobby。
- 好友会话的展示名 = `FriendEntity.note.ifBlank { FriendEntity.name }`；`ConversationEntity.name` 存当前展示名，修改备注时同时更新两张表。
- 未读数钳制在 `0..9999`；大厅恒为 0；`markUnread` 在未读为 0 时置 1。

### 4.2 `FriendEntity` → 表 `friends`

```kotlin
@Entity(
    tableName = "friends",
    indices = [Index(value = ["addedAt"])],
)
data class FriendEntity(
    @PrimaryKey val roomId: String,
    val name: String,            // 好友码中的名称
    val note: String,            // 备注，可为空
    val addedAt: Long,
    val passwordCipher: String,  // 好友房口令密文；删除会话后仍保留，供从联系人重建会话
)
```

- 好友是本地通讯录，不是服务端关系；`friends` 中存在某 `roomId` 即表示 `kind="friend"`。
- 好友房口令以密文同时保存在 `friends.passwordCipher` 与 `conversations.passwordCipher`（同一明文口令，事务内同步更新）；`FriendEntity` 持有它是为了删除会话后好友仍可重新进入房间。
- 删除好友：**只有显式 `removeFriend(roomId)`** 才删除 `FriendEntity` 及对应 `ConversationEntity`/本地缓存；不调用服务端删除房间，也不影响对方。
- 删除/隐藏会话（`deleteConversation(roomId)` / `hideConversation(roomId)`）：只删除会话展示行与本地消息缓存（并取消 Outbox、删除草稿/已读游标/临时文件），**绝不删除 `FriendEntity`**；好友仍留在联系人，重新点击时从 `FriendEntity` 恢复口令并重建会话。
- 好友列表包含已归档好友（归档只影响会话列表）；点击进入对应会话。

### 4.3 `MessageEntity` → 表 `messages`

```kotlin
@Entity(
    tableName = "messages",
    primaryKeys = ["roomId", "id"],
    indices = [
        Index(value = ["roomId", "createdAt", "id"]),
        Index(value = ["roomId", "clientId"]),
        Index(value = ["createdAt"]),
    ],
)
data class MessageEntity(
    val roomId: String,
    val id: String,              // 服务端消息 id，非空
    val clientId: String,        // 服务端 client_id；旧消息可能为空串
    val nickname: String,
    val authorId: String,
    val kind: String,            // text/system/image/audio/video/file
    val text: String,
    val createdAt: Long,
    val deleted: Boolean,
    val filename: String,
    val mime: String,
    val size: Long,
    val duration: Double,
)
```

- 不存 `mine`；由 `authorId == 当前 session.id` 计算。
- 写入冲突：按 `(roomId,id)` upsert；`deleted` 单调，已删除记录不能被后续历史/重复帧改回 `false`；`text` 等在删除后清空/保持空串。
- 同一 `id` 只存在一条；`clientId` 非唯一索引用于 Outbox 对账。
- 分页查询：`WHERE roomId=:roomId AND (createdAt < :beforeCreated OR (createdAt = :beforeCreated AND id < :beforeId)) ORDER BY createdAt DESC, id DESC LIMIT :limit`；Repository 反转为升序前插。离线首屏取最新 100 条（升序展示）。

### 4.4 `OutboxEntity` → 表 `outbox`

```kotlin
@Entity(
    tableName = "outbox",
    indices = [
        Index(value = ["roomId", "createdAt"]),
        Index(value = ["state"]),
        Index(value = ["sessionId"]),
    ],
)
data class OutboxEntity(
    @PrimaryKey val clientId: String,
    val roomId: String,
    val sessionId: String,       // 入队时的匿名会话 id；用于阻止跨身份重发
    val kind: String,            // "text" | "image" | "audio" | "video" | "file"
    val text: String,            // 文本消息；附件为空串
    val localPath: String,       // 附件在应用缓存中的绝对路径；文本为空串
    val filename: String,
    val mime: String,
    val size: Long,
    val duration: Double,
    val createdAt: Long,         // 本地入队时间（乐观气泡排序）
    val state: String,           // PENDING | UPLOADING | SENDING | FAILED | CANCELLED
    val attemptCount: Int,
    val lastAttemptAt: Long,
    val nextRetryAt: Long,
    val lastError: String,
    val uploadId: String,        // 最近一次服务端上传 id；无则空串
)
```

- `clientId` 生成：UUID v4 字符串（≤ 36 字符）；文本/附件自动重试保持不变。
- 不存上传票据 URL（120 秒有效，敏感）；只存 `uploadId` 供取消/confirm 重试。
- 状态常量必须使用固定字符串，避免大小写漂移。
- 附件失败重试需要新 `clientId` 时：删除旧行并以新 `clientId` 插入新行，保留 `createdAt/localPath` 等字段。
- 清理：成功对账后删除行；取消/会话切换后删除本地临时文件；启动时扫描 `cacheDir/outbox/` 删除无对应 Outbox 行的孤儿文件。

### 4.5 `DraftEntity` → 表 `drafts`

```kotlin
@Entity(tableName = "drafts")
data class DraftEntity(
    @PrimaryKey val roomId: String,
    val text: String,
    val updatedAt: Long,
)
```

- 输入变化去抖 300ms 写入；发送入队成功后删除；打开会话恢复；不跨设备同步。
- 1.3.3 草稿只在内存，不迁移；迁移后草稿表初始为空。

### 4.6 `ReadMarkerEntity` → 表 `read_markers`

```kotlin
@Entity(tableName = "read_markers")
data class ReadMarkerEntity(
    @PrimaryKey val roomId: String,
    val lastReadMessageId: String,
    val lastReadAt: Long,        // 已读消息的 createdAt；无记录为 0
    val updatedAt: Long,         // 本地标记时间
)
```

- 用途：记录本地最后已读位置，辅助判断新到达消息是否应增加未读、避免重复计数；不参与服务端同步。
- 打开会话/聊天可见时收到消息：`lastReadMessageId` 更新为最新消息 id、`lastReadAt` 更新为该消息 `createdAt`、`updatedAt=now`，会话 `unreadCount=0`。
- 会话不可见时收到新消息：先更新摘要；若消息 `(createdAt,id) > (lastReadAt,lastReadMessageId)` 则未读 +1（上限 9999）。
- 历史拉取/重连补拉不增加未读；只更新摘要与（聊天可见时的）已读游标。
- 迁移时不为旧会话伪造已读游标：`ReadMarkerEntity` 初始为空；已有 `unreadCount` 原样迁移，新消息继续累加。

### 4.7 DAO 契约（名称固定，T3 实现）

| DAO | 必备方法（签名可按 Room 习惯微调，语义不变） |
| --- | --- |
| `ConversationDao` | `observeActive(): Flow<List<ConversationEntity>>`（lobby → pinned → lastMessageAt DESC → name → roomId）；`observeArchived()`；`observeById(roomId)`；`getById(roomId)`；`upsert(entity)`；`upsertAll(list)`；`delete(roomId)`；`clearRooms()` |
| `FriendDao` | `observeAll(): Flow<List<FriendEntity>>`；`getById(roomId)`；`upsert(entity)`；`delete(roomId)`；`deleteAll()` |
| `MessageDao` | `observeByRoom(roomId): Flow<List<MessageEntity>>`（createdAt ASC, id ASC）；`getLatest(roomId, limit)`；`getOlder(roomId, beforeCreated, beforeId, limit)`；`getById(roomId,id)`；`findByClientId(roomId, clientId)`；`upsertAllPreservingDeleted(list)`；`markDeleted(roomId,id)`；`deleteByRoom(roomId)` |
| `OutboxDao` | `observeByRoom(roomId): Flow<List<OutboxEntity>>`（createdAt ASC, clientId ASC）；`getByRoom(roomId)`；`getById(clientId)`；`upsert(entity)`；`delete(clientId)`；`deleteByRoom(roomId)`；`listForSession(sessionId)`；`updateState(...)` |
| `DraftDao` | `observe(roomId): Flow<DraftEntity?>`；`get(roomId)`；`upsert(entity)`；`delete(roomId)` |
| `ReadMarkerDao` | `get(roomId)`；`upsert(entity)`；`delete(roomId)` |

`upsertAllPreservingDeleted` 必须保证：若库中已有 `deleted=true`，传入 `deleted=false` 时仍保持 true，其余字段可按服务端更新；实现可用事务内查询或 SQL `ON CONFLICT ... DO UPDATE SET deleted = MAX(deleted, excluded.deleted)`。

---

## 5. SharedPreferences JSON → Room v1 迁移

### 5.1 源与目标

| 源 | 键 | 处理 |
| --- | --- | --- |
| `qingliao_conversations` | `state`（整块 JSON） | 迁移到 Room + `qingliao_app`；**原键保留不删**，作为回滚/备份 |
| `qingliao_auth` | `cookie`（旧明文） | 首次启动由 `SessionCookieStore` 读取后经 `CredentialCipher` 加密写入 `cookie_enc`，删除明文 `cookie`；解密/加密失败按未登录处理 |
| 新 `qingliao_app` | 见下表 | 非关系型字段 |

`qingliao_app` 键：

| 键 | 类型 | 说明 |
| --- | --- | --- |
| `nickname` | String | 当前/上次昵称（登录页可预填） |
| `identity` | String | 当前匿名会话 id（退出登录清空） |
| `theme_mode` | Int | 0 跟随系统 / 1 浅色 / 2 深色，钳制 0..2 |
| `own_friend_room_id` | String | 自己的好友房 id |
| `own_friend_name` | String | 自己的好友房名称 |
| `own_friend_password_enc` | String | 自己的好友房口令密文（AES-GCM） |
| `own_friend_code_enc` | String | 已生成的 QLF1 文本密文（含口令，禁止明文） |
| `legacy_migration_state` | String | `NOT_STARTED` / `DONE` / `DEGRADED` / `FAILED` |
| `legacy_backup_raw_enc` | String | 仅在旧 JSON 解析失败时保存原始字符串密文 |
| `explicit_sign_out` | Boolean | 显式退出/会话过期后置 true；冷启动 `restore()` 见 true 直接 `SignedOut`（不自动重登）；只有 `signIn()` 成功或 `restore()` 成功恢复有效会话后才清为 false |

### 5.2 旧 JSON 字段映射

旧 `state` 结构：

```json
{
  "profile": { "nickname": "小明", "identity": "session-id" },
  "themeMode": 0,
  "lobbyPreview": "…",
  "lobbyAt": 1700000000000,
  "lobbyLastMessageId": "…",
  "ownFriendRoomId": "…",
  "ownFriendName": "小明 的好友房",
  "ownFriendPassword": "…",
  "ownFriendCode": "QLF1.…",
  "friends": [
    {
      "roomId": "…", "name": "小红", "note": "", "password": "…",
      "addedAt": 1700000000000, "lastAt": 1700000000000, "lastText": "…",
      "unread": 0, "pinned": false, "muted": false, "archived": false,
      "lastMessageId": "…"
    }
  ],
  "rooms": [
    {
      "roomId": "…", "name": "房间", "password": "…",
      "lastText": "…", "lastAt": 1700000000000, "unread": 0,
      "pinned": false, "muted": false, "archived": false, "lastMessageId": "…"
    }
  ]
}
```

字段规则（与 1.3.3 `Store.kt` 容错语义一致）：

| 旧字段 | 目标 | 规则 |
| --- | --- | --- |
| `profile.nickname` | `qingliao_app.nickname` | 仅 String，否则 `""` |
| `profile.identity` | `qingliao_app.identity` | 仅 String，否则 `""` |
| `themeMode` | `qingliao_app.theme_mode` | 数字或数字字符串，钳制 0..2；非法 → 0 |
| `ownFriendRoomId/Name/Password/Code` | `qingliao_app.own_friend_room_id/name/password_enc/code_enc` | 仅 String；`Password`/`Code` 用 `CredentialCipher` 加密后写入；明文值不落新盘；不重新编码 `Code` |
| `lobbyPreview` | `conversations["lobby"].preview` | String；空则默认“公开大厅 · 所有在线的人” |
| `lobbyAt` | `conversations["lobby"].lastMessageAt` | 数字/数字字符串；非法/负值 → 0 |
| `lobbyLastMessageId` | `conversations["lobby"].lastMessageId` | String，否则 `""` |
| `friends[i].roomId` | `conversations.roomId` / `friends.roomId` | 非空且不等于 `"lobby"`；重复取第一条 |
| `friends[i].name` | `friends.name` | String，否则 `""`；为空时用 `roomId` 兜底展示 |
| `friends[i].note` | `friends.note` | String，否则 `""` |
| `friends[i].password` | `friends.passwordCipher` + `conversations.passwordCipher` | String，否则 `""`；用 `CredentialCipher` 加密后同时写入两表 |
| `friends[i].addedAt` | `friends.addedAt` | 数字/数字字符串；缺失/非法 → 迁移时刻 `now` |
| `friends[i].lastText/lastAt/unread/pinned/muted/archived/lastMessageId` | 对应 `ConversationEntity` | 类型容错：字符串仅 String；数字接受数字/数字字符串，NaN/Infinity/非法 → 0；布尔接受 Boolean、Number（非 0 且非 NaN）、String `"true"`/`"1"`（忽略大小写）；未读钳制 0..9999 |
| `friends[i]` 展示名 | `conversations.name` | `note.ifBlank { name }`；仍为空则 `roomId` |
| `rooms[i].roomId` | `conversations.roomId` | 非空、非 `"lobby"`、且未在 friends 或更早 rooms 中出现；重复跳过 |
| `rooms[i].name/password/...` | 对应 `ConversationEntity` | 同上述容错；`kind="room"`；`name` 空则 `roomId`；口令加密写入 `passwordCipher` |
| 所有会话 `updatedAt` | `conversations.updatedAt` | 迁移时刻 `now` |
| 旧 `friends`/`rooms` 中的 `lastMessageId` | `conversations.lastMessageId` | 原样复制，用于后续实时消息去重 |

补充规则：

- **大厅**：无论旧 JSON 是否存在/为空，迁移后必须存在 `lobby` 行。
- **好友优先**：同一 `roomId` 同时出现在 `friends` 与 `rooms` 时，以好友为准，跳过房间记录；重复好友/重复房间只保留第一条。
- **旧好友房修复**：迁移前在内存中对 `rooms` 执行与 1.3.3 `Store.repairLegacyFriendRooms()` 等价的清理：若 `ownFriendRoomId` 在 rooms 中则选它；否则在名称以“的好友房”结尾且口令非空的候选中，若存在同名重复选重复数最多者（并列取靠后），否则取最后一个；若 `ownFriendCode` 为空则补写 `ownFriend*` 与编码；删除其它同 `roomId` 或同好友房名称的记录。必须用 1.3.3 金样本测试锁定行为，不修改旧 JSON。
- **口令/好友码**：明文值原样使用（不 trim、不改写、不重新 Base64 编码），但写入新存储时必须加密；`own_friend_code_enc` 解密后必须与旧 `ownFriendCode` 逐字节一致。
- **草稿/Outbox/已读游标**：旧版没有持久化，迁移后三表为空；不伪造草稿/未发消息。
- **旧键保留**：迁移成功后不删除 `qingliao_conversations`，供回滚到 1.3.3 时读取升级前状态；2.0.0 不做旧键清理。
- **旧 cookie**：`qingliao_auth.cookie` 迁移为 `cookie_enc` 后删除旧明文键；失败则保持未登录，不阻塞数据迁移。

### 5.3 迁移流程与幂等

1. `AppContainer.start()` 在 `Dispatchers.IO` 启动单次迁移（`Mutex` 保护），结果通过 `StorageGate` 暴露；所有 Repository 的公开 `suspend` 方法先等待结果。
2. 读取 `qingliao_app.legacy_migration_state`；为 `DONE` 时直接完成。
3. 读取旧 `state`：
   - 空/不存在 → 在 Room 事务中 `INSERT OR IGNORE` lobby 行 → 提交后再置 `DONE`。
   - JSON 可解析 → 按 §5.2 在内存构建实体列表 → 执行旧好友房修复 → 打开 Room 事务：**仅 `INSERT OR IGNORE`/幂等 upsert 旧记录，绝不删除、清空或覆盖 Room 中已有的新数据**（lobby 也只在缺失时插入）→ 提交事务。
   - JSON 解析失败 → 加密保存原始字符串到 `legacy_backup_raw_enc`，在 Room 事务中仅插入缺失的 lobby 行 → 提交后置 `DEGRADED`（见 §5.4）。
4. **先 Room 事务，后写偏好与 DONE**：Room 事务提交成功后，才幂等写入 `qingliao_app` 迁移字段（目标键已有非空值时不覆盖，避免覆盖用户在重试间隙产生的新值；迁移标记除外）；全部成功后最后写 `legacy_migration_state=DONE`。任何一步失败都不得提前写 `DONE`。
5. **DONE 写失败的重跑**：若 Room 事务已提交但 `DONE` 写入失败，下次启动仍会重跑迁移；重跑必须使用 `INSERT OR IGNORE`/幂等 upsert，保留已有 Room 行与偏好，不重复插入、不重复修复、**禁止清空 Room 或删除任何新数据**。若 Room 事务失败 → 回滚，不写偏好/`DONE`，保留旧 JSON，置 `FAILED` 并阻断启动页。
6. `DONE` 后不再读取旧 JSON；同一事务保证不会半迁移；`DEGRADED` 后不自动反复重试，除非用户在启动错误页点“重试迁移”：重试同样只做幂等 upsert（从加密备份重新解析），禁止先清空 Room 或覆盖新数据，仍以事务保护。
7. 记录级容错：单条好友/房间字段类型错误使用默认值；`roomId` 缺失/非法/重复则跳过该条并计数，不使整次迁移失败。

### 5.4 失败策略

| 情况 | 结果 | 用户可见行为 | 数据保护 |
| --- | --- | --- | --- |
| 旧 JSON 为空/不存在 | `DONE` | 正常进入（未登录则欢迎页） | 创建 lobby；不写备份 |
| 单条记录字段异常/重复 | `DONE`（带 skipped 计数） | 正常进入；可只写日志计数（不含敏感内容） | 跳过异常记录；其余迁移 |
| 旧 JSON 整体损坏/无法解析 | `DEGRADED` | 可正常使用空数据；设置/启动提示“本地历史升级失败，旧数据已保留”并提供“重试迁移” | 原始字符串加密存 `legacy_backup_raw_enc`；旧键不删；Room 仅 lobby |
| Room 事务/磁盘写入失败 | `FAILED` | 启动页阻断，显示“本地数据升级失败”+“重试”；不得进入正常使用 | 事务回滚；旧 JSON 与 `qingliao_conversations` 原样保留；不置 `DONE` |
| Room 已提交但偏好写入或 `DONE` 写入失败 | `FAILED` | 启动页阻断 + 重试；下次启动幂等重跑迁移 | 已提交的旧数据保留；不置 `DONE`；重跑仅 `INSERT OR IGNORE`/幂等 upsert，**绝不清空 Room 或删除新数据** |
| 迁移后再次启动 | 跳过 | 正常进入 | 不重复插入/不重复修复 |
| 用户从 2.0 回滚到 1.3.3 | 不迁移回旧格式 | 1.3.3 读取旧 `qingliao_conversations`（升级前状态） | 2.0 新消息/草稿/Outbox 不回写旧 JSON；升级后产生的本地状态在旧版不可见 |

日志只允许记录状态、跳过条数、异常类型；禁止打印昵称、房号、口令、好友码、消息内容、cookie。

### 5.5 本地凭据加密（T2/T3 必须实现）

```kotlin
// core/security/CredentialCipher.kt (T2)
interface CredentialCipher {
    fun encrypt(plaintext: String): String   // 返回 "v1:" + Base64(iv + ciphertext + tag)
    fun decrypt(ciphertext: String): String? // 版本/认证标签/Base64 失败返回 null
}
```

- 实现 `AndroidKeystoreCipher`：Android Keystore 生成/获取 AES-256-GCM 密钥（alias `qingliao_credentials_v1`，`setUserAuthenticationRequired(false)`，不导出密钥）；每次加密随机 12 字节 IV，128-bit 认证标签，密文格式 `v1:<base64url(iv||ciphertext||tag)>`。禁止把密钥或 IV 复用写入代码/日志。
- 必须加密的字段：
  - `qingliao_auth.cookie_enc`（认证 cookie）；
  - `conversations.passwordCipher`（房间/好友房口令）；
  - `friends.passwordCipher`（好友房口令）；
  - `qingliao_app.own_friend_password_enc`、`own_friend_code_enc`（好友码含口令）；
  - `qingliao_app.legacy_backup_raw_enc`（损坏旧 JSON 备份可能含口令/好友码）。
- 不加密：昵称、identity、主题、消息正文/媒体内容（E2EE 非目标）；旧 `qingliao_conversations` 整块 JSON 为兼容 1.3.3 回滚保留原始内容，仅存在应用私有目录；新写入不得再复制到其它位置。
- 解密失败/密钥失效（如系统清除 Keystore）：返回 `null`，不崩溃；cookie 失效 → `AuthRepository` 显式 `SignedOut` 并提示重新输入昵称；口令失效 → 该会话口令按空处理，打开房间/续期时进入 `AccessDenied` 要求重新输入口令，不影响消息与好友记录。
- 测试：JVM 用 `FakeCredentialCipher`（可逆/可注入失败）；仪器测试验证真实 Keystore 加解密；检查数据库文件与 SharedPreferences 中不出现明文 cookie、口令、好友码字符串。
- 旧明文迁移顺序：先加密并写入新字段/新键，事务/写入成功后再删除旧明文键（`qingliao_auth.cookie`、`own_friend_password`、`own_friend_code`、`legacy_backup_raw`）；中途失败保留旧键以便重试，绝不出现“新字段为空且旧键已删”。
- 备份防线：T2 在 Manifest 中保持 `allowBackup=false`，增加 `android:dataExtractionRules="@xml/data_extraction_rules"` 与 `android:fullBackupContent="@xml/backup_rules"`；`res/xml/data_extraction_rules.xml` 的 `<cloud-backup>` 与 `<device-transfer>` 均排除 `root/file/database/sharedpref/external` 全部路径，`res/xml/backup_rules.xml` 同步排除；不得只依赖 `allowBackup=false`。

---

## 6. Repository 接口契约（`data`，T4）

### 6.1 `FriendCode`（原样迁移）

```kotlin
object FriendCode {
    const val PREFIX = "QLF1."
    data class Parsed(val roomId: String, val name: String, val password: String)
    fun encode(roomId: String, name: String, password: String): String
    fun parse(text: String): Parsed // 失败抛 IllegalArgumentException("好友码无效")
}
```

- 编码：`JSONObject().put("v",1).put("r",roomId).put("n",name).put("p",password)` → UTF-8 → Base64URL（`URL_SAFE or NO_WRAP or NO_PADDING`）→ 前缀 `QLF1.`。输出必须与 1.3.3 逐字节一致（键顺序 `v,r,n,p`）。
- 解析：在任意文本中查找 `QLF1.`，向后收集字母数字/`-`/`_`；Base64URL 解码为 JSON；`v` 接受数字 1 或字符串 `"1"`；`r` 匹配 `[A-Za-z0-9-]{1,80}`；`n` 非空且 ≤ 80；`p` 非空且 ≤ 128；找到第一个合法片段返回，否则抛 `IllegalArgumentException("好友码无效")`。不得因前后夹杂文字失败。
- 该文件不依赖 Android API（Base64 可用 `android.util.Base64` 或纯 JVM 实现；单测在 JVM 运行，建议纯 JVM Base64URL 或提供测试兼容实现）。

### 6.2 `AuthRepository`

```kotlin
interface AuthRepository {
    val authState: StateFlow<AuthState>
    fun currentSessionId(): String?

    suspend fun restore()                                  // 冷启动恢复
    suspend fun signIn(nickname: String): Result<SessionProfile>
    suspend fun changeNickname(nickname: String): Result<SessionProfile>
    suspend fun signOut()
    suspend fun expireSession()                            // 401/会话失效；幂等
}
```

行为：

- `restore()`：等待 `StorageGate`；**先检查 `qingliao_app.explicit_sign_out`，为 true 时直接显式 `SignedOut(prefillNickname=保存昵称)`，不调用 `POST /api/session`**；无本地昵称 → `SignedOut`；`GET /api/session` 成功 → 清 `explicit_sign_out`、更新 `qingliao_app` → `SignedIn`；返回 401 且 `explicit_sign_out=false` → 用保存昵称 `POST /api/session` 自动续期一次，成功则清 `explicit_sign_out` 并 `SignedIn`；网络/超时/5xx/429 → 若本地有昵称则 `SignedIn`（离线，展示缓存），网络恢复后由后续请求自然刷新；4xx 参数错误 → `SignedOut` 并保留提示。解密 cookie 失败按无 cookie 处理，显式 `SignedOut`。
- `signIn()`：先本地规范化校验 1–32；`POST /api/session`；成功后写 `nickname/identity`、清 `explicit_sign_out`，状态 `SignedIn`；失败返回错误且不改变已有本地数据。
- `changeNickname()`：同 `signIn`（服务端会更新当前 cookie 对应会话昵称并返回同一 id）。
- `signOut()`：`api.clearAuth()`，清空 `identity`、保留 `nickname` 供预填、写 `explicit_sign_out=true`，**显式**发状态 `SignedOut(prefillNickname=昵称)`；不删除 Room 数据；`ChatRepository` 观察 `authState` 关闭 Socket、取消旧身份 Outbox 自动发送。
- `expireSession()`：`api.clearAuth()`，清空 `identity`、写 `explicit_sign_out=true`，**显式**发状态 `SignedOut(notice="会话已过期，请重新输入昵称")`；同一会话重复调用只生效一次；不删除会话/好友/消息/草稿；仅由 `AuthRepository` 发出，UI 不以昵称非空推断登录。
- 收集 `api.events` 的 `SessionExpired` 并调用 `expireSession()`；`getSession()` 的 401 由 `restore()` 自行处理，不触发事件。
- 自动续期/重新登录产生新 `session.id` 时，`ChatRepository` 必须停止旧 Outbox 自动发送（见 §6.3 与 ARCHITECTURE §4.6）。

### 6.3 `ChatRepository`

```kotlin
interface ChatRepository {
    val activeRoomId: StateFlow<String?>
    val connectionState: StateFlow<ConnectionState>

    fun observeConversations(archived: Boolean = false): Flow<List<Conversation>>
    fun observeFriends(): Flow<List<Friend>>
    fun observeConversation(roomId: String): Flow<Conversation?>
    fun observeMessages(roomId: String): Flow<List<ChatMessage>>
    fun observeDraft(roomId: String): Flow<String>
    fun observeSyncState(roomId: String): Flow<SyncState>

    suspend fun openRoom(roomId: String)                   // 单调 openGeneration++；缓存优先 + state + history + WS + 多页 resync
    suspend fun closeRoom(roomId: String)
    suspend fun reconnect(roomId: String)
    suspend fun loadOlder(roomId: String): LoadMoreResult
    suspend fun saveDraft(roomId: String, text: String)

    suspend fun sendText(roomId: String, text: String): Result<Unit>
    suspend fun sendAttachment(roomId: String, attachment: PreparedAttachment): Result<Unit>
    suspend fun retryOutbox(roomId: String, clientId: String)
    suspend fun cancelOutbox(roomId: String, clientId: String)
    suspend fun deleteMessage(roomId: String, messageId: String): Result<Unit>
    suspend fun search(roomId: String, query: String): Result<List<SearchResult>>

    suspend fun markRead(roomId: String, messageId: String? = null)
    suspend fun markUnread(roomId: String)
    suspend fun setPinned(roomId: String, pinned: Boolean)
    suspend fun setMuted(roomId: String, muted: Boolean)
    suspend fun setArchived(roomId: String, archived: Boolean)
    suspend fun deleteConversation(roomId: String)         // 仅隐藏/删除会话展示与本地消息缓存；不删 FriendEntity
    suspend fun hideConversation(roomId: String)           // 与 deleteConversation 等价别名；不删 FriendEntity
    suspend fun markAllRead()
    suspend fun clearLocalRooms()

    suspend fun createRoom(name: String, password: String): Result<String>
    suspend fun joinRoom(roomId: String, password: String): Result<String>
    suspend fun myFriendCode(): Result<String>
    suspend fun addFriend(rawCode: String): Result<String>
    suspend fun setFriendNote(roomId: String, note: String)
    suspend fun removeFriend(roomId: String)
}
```

实现约束：

- **显式登录态**：所有需要会话的操作先检查 `AuthState.SignedIn`；`SignedOut` 时 `openRoom/send*/loadOlder/...` 直接失败/空操作，不读取 `nickname` 猜测登录。
- **跨房间隔离（`roomId + openGeneration`）**：`ChatRepository` 维护单调递增 `openGeneration: Long`；`openRoom/closeRoom/切换会话/登录态变化` 递增。每个 Socket 回调、历史/补偿/分页、发送回执、上传确认、重连/心跳协程、草稿写入都捕获 `(roomId, openGeneration)`，并在**每个 `await` 返回后、任何写入之前**校验当前值；不一致直接丢弃，不写 Room/Outbox/UI。`observeMessages/observeSyncState` 按 `roomId` 查询，不能返回其它房间状态。
- `sendText`/`sendAttachment` 只负责校验并入队（写 Outbox、清草稿、立即尝试）；返回 `Result.success` 表示已入队，后续发送失败通过消息 `delivery=FAILED` + `localError` 呈现，不抛给 UI。
- `sendText` 对空白/超过 4000 字符返回 `Result.failure(IllegalArgumentException)`，不写 Outbox。
- `createRoom` 校验名称 1–80、口令 8–128；成功返回 roomId，同时 upsert 会话（`kind=room`，加密保存口令）。`joinRoom` 校验房号正则/口令非空；成功后 upsert 会话并更新名称；私房口令加密保存；若 `joinRoom` 是重新输入好友房口令，同时更新 `friends.passwordCipher`。
- `myFriendCode()`：若解密后的 `own_friend_code_enc` 非空直接返回；否则用 `Mutex` 单飞：创建 `"<昵称> 的好友房"` + 16 位随机口令（`A-Za-z0-9`，`SecureRandom`），`POST /api/rooms`，在同一事务/顺序中加密保存 `own_friend_*`、插入会话（`kind=room`）与好友码，再返回 `FriendCode.encode(...)`；并发调用只建一个房。
- `addFriend(rawCode)`：`FriendCode.parse` → `POST join`（验证口令并续期）→ 事务内 upsert `FriendEntity`（含加密口令）+ `ConversationEntity(kind=friend)`（保留已有备注/置顶/免打扰/归档/未读/摘要，不覆盖）→ 返回 roomId；重复添加不产生重复行，同时更新两表口令密文。
- **`deleteConversation(roomId)` / `hideConversation(roomId)`（2.0 不再提供 `removeConversation`）**：同一语义，仅隐藏/删除会话展示与本地缓存：
  1. 删除 `ConversationEntity`（从聊天列表消失）；
  2. 删除该房间的 `MessageEntity` 本地消息缓存、`DraftEntity`、`ReadMarkerEntity`；
  3. 取消并删除该房间的 `OutboxEntity` 与临时附件文件；
  4. **绝不删除 `FriendEntity`、好友码、好友备注、好友口令**；不调用服务端删除房间/消息；
  5. 大厅 `lobby` 不可删除（no-op/返回失败）；
  6. 若为好友会话，好友仍在「联系人」；之后 `openRoom(roomId)`（从联系人点击）检测到 `FriendEntity` 存在但 `ConversationEntity` 缺失时，用好友名称/备注/口令密文重建 `ConversationEntity`（preview 空、unread 0、pinned/muted/archived false）并重新拉取历史。
- **`removeFriend(roomId)`**：唯一允许删除 `FriendEntity` 的入口；同时删除对应 `ConversationEntity` 与该房间本地消息缓存/草稿/Outbox/已读游标；不删服务端房间，不通知对方。
- `clearLocalRooms`：删除 `kind=room` 的会话及其本地消息缓存/草稿/Outbox/已读游标（保留 `kind=friend`、好友行与 lobby），不删服务端消息；`markAllRead` 清所有非大厅未读。
- 会话操作更新 `updatedAt=now`；排序由 DAO SQL 完成，Repository 不依赖内存排序。
- `openRoom` 与 `closeRoom` 管理单活动房间；切换房间先关旧房间（主动关闭码 1000，不重连）。旋转不调用 `closeRoom`。
- 所有 Flow 由 Room 驱动；合并 Outbox 时遵循 §3 排序规则；`deleted` 消息保留占位“消息已删除”。
- 分页状态（`next`、加载中、已加载旧消息、重连锚点）在 Repository 内存按房间保存；进程重启后从 Room 缓存恢复，重新拉第一页并合并；`loadOlder` 在无网络/无游标时返回 `Error` 或 `NoMore`。
- 重连/手动重连/后台恢复执行多页补偿：以断开前最新已确认消息为锚点，逐页拉取直到命中锚点/早于锚点/无 `next`/达到 20 页或 1000 条上限；应用每页 `deleted=true` 墓碑并按 `clientId` 对账 Outbox；达到上限未衔接时 `SyncState.gap=true`，用户可继续加载更早消息，禁止静默丢弃。`loadOlder` 同样应用删除墓碑。
- 403 续期（含 WS 握手 403/关闭 4003；rejoin 成功后仍按退避重连，连续自动 rejoin 上限 3 次/60 秒，超过进入 `AccessDenied`）、401 显式 SignedOut、409/410 对账、429 退避、Outbox 重试/取消（含 cancel-upload 返回 `message` 的竞态）/大小预算/清理按 [ARCHITECTURE.md](ARCHITECTURE.md) §4 执行；每次续期/对账都必须幂等且单飞。

### 6.4 `MediaRepository`

```kotlin
interface MediaRepository {
    suspend fun prepareFromUri(uri: Uri): Result<PreparedAttachment>
    suspend fun prepareRecording(file: File, durationSeconds: Double): Result<PreparedAttachment>
    suspend fun ensureCached(roomId: String, messageId: String, kind: String): Result<File>
    suspend fun saveToDownloads(roomId: String, message: ChatMessage): Result<String>
    fun observeCacheBytes(): Flow<Long>
    suspend fun clearCache()
}
```

- `prepareFromUri`：通过 `ContentResolver` 查询显示名/大小/MIME（缺省 `application/octet-stream`），限制文件名 180、MIME 100；校验大小上限；复制到 `cacheDir/outbox/{clientId}`（流式复制，不整块进内存）；返回 `PreparedAttachment`，`kind` 按 §1.4 计算。读取失败/超限返回 `Result.failure`，不留下临时文件。
- 大小预算：单文件按 §1.3；入队前同时检查 Outbox 已占用磁盘 + 新文件 ≤ 512 MiB 且可用空间充足，不足返回 `Result.failure("本地存储空间不足，请清理后重试")`；上传由 `ChatRepository` 单任务串行执行，避免同时占用多份带宽/内存。
- `prepareRecording`：将录音文件移入/复制到 `cacheDir/outbox/{clientId}`，`kind="audio"`、MIME `audio/mp4`、文件名 `语音 Ns.m4a`、时长秒；≤ 10 MiB、≤ 60 秒。
- `ensureCached`：先查 `cacheDir/media/{roomId}/{messageId}`；未命中则 `resolveDownloadUrl` + `download` 流式写临时文件再原子 rename；失败清理临时文件；成功后按 256 MiB LRU 淘汰最旧文件。并发同 key 单飞。
- `saveToDownloads`：确保缓存后写入：Android 10+ `MediaStore.Downloads` 的 `Downloads/Qingliao`；Android 8–9 写应用外部下载目录（与 1.3.3 一致）；文件名去路径分隔符并截断 80；返回可读保存路径；失败返回 `Result.failure`。
- `clearCache`：删除 `cacheDir/media` 与内存图片缓存；不影响 `cacheDir/outbox`、Room、草稿。`observeCacheBytes` 统计 media 目录字节数。

### 6.5 `SettingsRepository`

```kotlin
interface SettingsRepository {
    val themeMode: StateFlow<Int>          // 0..2
    suspend fun setThemeMode(mode: Int)    // 钳制后写 qingliao_app.theme_mode
}
```

### 6.6 `AppContainer`（`core/AppContainer.kt`，T4）

```kotlin
class AppContainer(context: Context) {
    val api: QingliaoApi
    val database: AppDatabase
    val preferences: AppPreferences
    val credentialCipher: CredentialCipher
    val networkMonitor: NetworkMonitor
    val storageReady: Deferred<LegacyMigrationResult>
    val mediaRepository: MediaRepository
    val authRepository: AuthRepository
    val settingsRepository: SettingsRepository
    val chatRepository: ChatRepository

    fun start() // 在 IO 启动迁移（只启动一次）
}
```

- `QingliaoApplication.onCreate()` 创建 `AppContainer` 并调用 `start()`；`MainActivity`/ViewModel 通过 `(application as QingliaoApplication).container` 获取依赖。
- 创建顺序：`credentialCipher` → `api`/`database`/`preferences`/`networkMonitor` → `storageReady`（含旧明文 cookie/口令加密迁移） → `mediaRepository` → `authRepository` → `settingsRepository` → `chatRepository`。
- 不在 `AppContainer` 外创建第二个 `OkHttpClient`、Room 实例或 Repository；测试可通过构造函数注入 fake。

---

## 7. 兼容性与验证清单（T2–T12 共用）

- 接口路径、方法、请求字段、cookie 名、WebSocket 路径与事件名不得改动；新增字段只允许在客户端模型容错，不要求后端返回。
- `git diff 583eb37 -- src public migrations wrangler.jsonc wrangler.test.jsonc package.json pnpm-lock.yaml` 必须为空（除任务明确要求的 Android 文件外）。
- 包名/`applicationId` 检查：`aapt dump badging <apk>` 输出 `package: name='com.lyrnox.qingliao'`。
- `FriendCode` 必须用 1.3.3 生成的固定金样本验证编码逐字节一致、解析成功/失败一致。
- 迁移测试必须覆盖：空状态、完整状态、好友与房间重复、lobby 混入 friends/rooms、字段类型异常、未读越界、旧好友房重复修复、损坏 JSON、事务回滚、幂等重跑。
- 凭据测试必须覆盖：旧明文 cookie/口令/好友码迁移后新存储无明文、旧明文键删除、解密失败回退、删除会话不删好友、显式退出后冷启动保持 `SignedOut`。
- 所有媒体/文字限额与 §1.3 一致；任何本地校验放宽都视为契约破坏。
