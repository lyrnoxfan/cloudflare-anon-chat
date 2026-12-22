# 轻聊 Android 2.0 架构契约

- 分支：`feat/android-2.0.0`
- 基线：`583eb37`（Android `1.3.3`，`versionCode 61`，包名 `com.lyrnox.qingliao`）
- 适用：T2–T12 全部子代理
- 配套文档：[数据与接口契约](DATA-CONTRACT.md)、[验收契约](ACCEPTANCE.md)、[代理写范围与共享 API](AGENT-SCOPES.md)

本文定义 2.0 的边界、导航、分层、状态流、网络状态机与体验规范。接口字段、Room 表结构、迁移规则和自动化测试细节分别以配套文档为准。

---

## 1. 基线与目标

### 1.1 当前基线（1.3.3，只读事实）

| 项 | 现状 |
| --- | --- |
| 构建 | AGP 8.7.3、Kotlin 2.0.21、Gradle 8.9、JDK 17、compileSdk/targetSdk 35、minSdk 26 |
| 技术栈 | 单 Activity、Jetpack Compose + Material 3、OkHttp 4.12.0、协程；无 Room、无导航库、无图片库 |
| 代码结构 | `MainActivity.kt`、`MainViewModel.kt`（约 650 行，承载全部状态）、`AppUI.kt`（约 1738 行）、`Api.kt`、`Store.kt`、`Models.kt`、`Theme.kt` |
| 持久化 | `qingliao_auth` 存 cookie；`qingliao_conversations` 的 `state` 键存整块 JSON（profile、friends、rooms、lobby 摘要、好友码） |
| 消息 | 仅内存 `mutableStateListOf`，进程死亡即丢失；历史只从服务端分页拉取 |
| 草稿 | `MainViewModel` 内存 `HashMap`，进程死亡丢失 |
| 媒体 | 图片/语音按字节读入内存，`LinkedHashMap` 最多缓存 24 项；无磁盘缓存；大文件整块缓冲 |
| 网络 | `Api.kt` 同步 OkHttp 包在 `withContext(IO)`；`MainViewModel` 内自建重连循环与重发 |
| 界面 | 手机三 Tab（聊天/联系人/我的）+ 全屏聊天；无宽屏双栏；无视频播放；无系统化空/错/加载态规范 |
| 测试 | 无 Android 单元测试、无 DAO/Compose 测试、无真机验收记录 |

基线中与 2.0 直接相关的问题（T2–T12 必须消除）：

1. 单 `MainViewModel` 同时管会话、好友、消息、Socket、录音、上传、草稿、主题，无法并行开发和独立测试。
2. 发送消息每次重试都生成新的 `clientId`，弱网下可能产生重复消息；没有持久 Outbox。
3. 断线重连只在 `openChat` 时用保存口令处理 403；发送/上传/下载遇到授权过期不会自动续期。
4. 401 只切回欢迎页，不清理失效 cookie；重连与手动重连存在竞态（`socketGeneration` 仅覆盖部分路径）。
5. 媒体整块进内存，100 MiB 视频/50 MiB 文件存在 OOM 风险；图片无采样解码。
6. 字符串和 Emoji 图标大量硬编码，图标按钮缺少 `contentDescription`，没有字体缩放/宽屏验收。
7. `Store.removeConversation` 会同时删除 `friends` 与 `rooms` 中的记录，删除会话会误删好友。
8. `signOut` 只清 `identity` 不清“已退出”标记，下次冷启动可能用保存的昵称自动重新建会话，无法保持显式登出状态。
9. cookie、房间口令、好友码以明文存于 SharedPreferences JSON；跨房间的旧请求回调只靠零散字段判断，缺少统一 `roomId + generation` 隔离。

### 1.2 2.0 目标

- **保持后端不变**：只调用现有 `https://chat.lyrnox.com` 接口与 WebSocket；不改 `src/`、`public/`、`migrations/`、`wrangler*`。
- **保持身份与协议不变**：包名/`applicationId` 仍为 `com.lyrnox.qingliao`；`QLF1.` 好友码格式、房间口令语义、匿名会话 cookie 语义不变。
- **分层与可测试**：`core/network`、`core/storage`、`data`、`feature/*` 分层；`MainViewModel` 拆分为 AppShell + 各功能 ViewModel。
- **Room v1 单一本地事实源**：会话、好友、已确认消息、Outbox、草稿、已读游标落库；兼容迁移 1.3.3 SharedPreferences JSON。
- **离线可用与可靠发送**：缓存先显示；发送走持久 Outbox + 稳定 `clientId`；重连后补历史、去重、续发。
- **明确状态机**：连接/重连/退避/恢复/401/403/分页/重复消息/发送重试全部可单测。
- **响应式与可访问**：手机三 Tab + 聊天页 + 媒体查看；宽度 ≥ 840dp 使用导航栏 + 列表 + 聊天双栏；深色、字体缩放、TalkBack 可用。
- **媒体不爆内存**：流式下载、磁盘缓存、采样解码、播放器释放；保留现有大小限制。
- **验收可执行**：自动化测试 + 真机矩阵 + Alpha/Beta/RC/正式版门槛，未执行不得标通过。

### 1.3 非目标（2.0 明确不做）

- 不做语音/视频通话、屏幕共享、大文件 P2P 直传（后端虽有 SFU/WebRTC 路由，Android 2.0 不接入）。
- 不做服务端好友关系、好友申请、关注、在线状态持久化；好友仍是本机通讯录 + 普通私人房间 + `QLF1.` 好友码。
- 不做账号体系、跨设备同步、云备份、多端已读同步；`allowBackup` 保持 `false`。
- 不做端到端加密（E2EE）、消息内容/媒体内容加密；匿名不等于加密，服务端仍保存消息与媒体。仅对本地凭据（cookie、房间口令、好友码、迁移备份）做 Android Keystore 加密，见 §1.4 与 DATA-CONTRACT §5。
- 不做系统推送（FCM/APNs/本地后台通知服务），不做后台常驻收消息。
- 不改后端接口、不改网页端、不新增 WebView/JNI、不新增运行时权限。
- 不做群成员管理（踢人/管理员/角色）、消息编辑、表情回应、线程回复、端到端已读回执。
- 不做服务端转码/压缩/断点续传；媒体按现有接口上传原始文件。
- 不做多身份同时在线；一个安装同一时刻只有一个匿名身份。

### 1.4 不变量

- `BASE = "https://chat.lyrnox.com"`；WebSocket 为 `wss://chat.lyrnox.com/api/r/{roomId}/ws`。
- `applicationId = "com.lyrnox.qingliao"`；`namespace` 不变；`minSdk 26`、`compileSdk/targetSdk 35` 不变。
- `QLF1.`：`QLF1.` + Base64URL(无换行/无填充) 的 JSON `{"v":1,"r":roomId,"n":name,"p":password}`；解析规则与 1.3.3 完全一致。
- 现有权限仅 `INTERNET`、`ACCESS_NETWORK_STATE`、`RECORD_AUDIO`；不新增权限。
- 服务端限额以 `src/shared.ts` 为准：昵称 32、房间名 80、口令 1–128（客户端创建仍要求 ≥ 8）、文字 4000、图片 10 MiB、语音 10 MiB、视频 100 MiB、文件 50 MiB、房间在线 8 人；会话 7 天、房间授权 2 小时、上传票据 120 秒。
- 私房授权过期由客户端用本地保存口令重新 `POST /api/r/{roomId}/join` 续期；好友删除只删本机记录，不删服务端房间。
- 本地数据只在应用私有目录；不写入日志，不进入系统备份。cookie、房间口令、好友码/备份必须使用 Android Keystore 的 AES-GCM 密钥加密后落盘，禁止明文写入新存储；旧 `qingliao_conversations` 为兼容回滚保留原始内容，仅在应用私有目录中只读保留。Manifest 保持 `allowBackup=false`，并显式配置 `android:dataExtractionRules="@xml/data_extraction_rules"` 与 `android:fullBackupContent="@xml/backup_rules"`（云备份与设备迁移均排除全部域），作为系统备份的二次防线。

---

## 2. 页面导航与状态流

### 2.1 路由模型

不使用新增导航库；由 `ui/navigation/AppShellViewModel` + `SavedStateHandle` 维护轻量路由状态，便于双栏同时显示列表与聊天。

```kotlin
sealed interface AppRoute {
    data object Auth : AppRoute
    data object Home : AppRoute
    data class Chat(val roomId: String) : AppRoute
    data class Media(val ref: MediaRef) : AppRoute
}

enum class HomeTab { CHATS, CONTACTS, SETTINGS }

data class AppShellState(
    val route: AppRoute = AppRoute.Auth,
    val tab: HomeTab = HomeTab.CHATS,
    val activeRoomId: String? = null,
    val mediaViewer: MediaRef? = null,
    val pendingJoinRoom: String? = null,
    val storageReady: Boolean = false,
)
```

- `activeRoomId` 是“当前聊天”的唯一事实源；`route` 只在单栏模式表示正在显示 Auth / Home / Chat / Media。
- `mediaViewer` 是覆盖层，不销毁聊天状态；返回键先关媒体，再退聊天。
- 宽屏（`maxWidth >= 840dp`）始终处于 `Home` 双栏：左导航 + 列表 + 右聊天；`activeRoomId != null` 时右栏显示聊天，否则显示占位。`mediaViewer != null` 时覆盖整个窗口。
- 窄屏（`< 840dp`）：`Auth` 全屏欢迎/登录；`Home` 底部三 Tab；`activeRoomId != null` 时全屏聊天（`route = Chat`）。从宽屏旋到窄屏且当前有聊天时，自动落到 `Chat` 路由；从窄屏旋到宽屏时保留当前聊天在右栏。

### 2.2 导航图（手机单栏）

```mermaid
flowchart TD
    Boot["启动 / 恢复本地数据 / 恢复会话"] -->|未登录| Auth["AuthRoute 欢迎与昵称登录"]
    Boot -->|已登录或离线已登录| Home["Home 三 Tab"]
    Auth -->|登录成功| Home
    Home --> Chats["聊天 Tab: 会话列表 / 筛选 / 搜索"]
    Home --> Contacts["联系人 Tab: 好友列表"]
    Home --> Settings["我的 Tab: 资料 / 外观 / 归档 / 清理 / 关于"]
    Chats -->|点击会话或深链加入成功| Chat["ChatRoute 聊天页"]
    Contacts -->|点击好友| Chat
    Settings -->|归档会话点开| Chat
    Chat -->|点击图片/视频| Media["MediaViewer 全屏媒体查看"]
    Media -->|返回/关闭| Chat
    Chat -->|返回| Home
    Chats --> RoomDialogs["创建房间 / 加入房间 / 加好友 / 我的好友码等对话框"]
    Contacts --> RoomDialogs
    Settings --> SettingsDialogs["改昵称 / 主题 / 归档 / 清理 / 切换身份 / 关于"]
    DeepLink["https://chat.lyrnox.com/?room=ID"] -->|已登录| JoinDialog["JoinRoomDialog 预填房号"]
    DeepLink -->|未登录| Auth
    Auth -->|登录后消费 pendingJoinRoom| JoinDialog
    JoinDialog -->|加入成功| Chat
```

对话框均为覆盖层，不新增顶级路由；返回键/点外部关闭后回到原 Tab。`Media` 覆盖层同样支持系统返回。

### 2.3 导航图（宽屏双栏）

```mermaid
flowchart LR
    Rail["NavigationRail: 聊天 / 联系人 / 我的"] --> ListPane["列表栏 320–380dp"]
    ListPane -->|聊天 Tab| ConvList["会话列表"]
    ListPane -->|联系人 Tab| FriendList["好友列表"]
    ListPane -->|我的 Tab| SettingsList["设置列表"]
    ConvList -->|选中会话| Detail["右栏 ChatPane"]
    FriendList -->|选中好友| Detail
    Detail -->|未选中| Placeholder["空态: 选择一个会话开始聊天"]
    Detail -->|点击图片/视频| MediaOverlay["MediaViewer 覆盖层"]
```

- 宽屏下切换左栏 Tab 不关闭右栏当前聊天；只有选择另一个会话才替换右栏聊天。
- 宽屏下 `ChatPane` 不显示返回箭头；窄屏显示返回箭头并执行 `closeConversation()`。
- 宽屏媒体查看为全窗口 Dialog/覆盖层，关闭后回到原聊天滚动位置。

### 2.4 深链

- 仅处理 `https://chat.lyrnox.com/?room=<id>`，`id` 必须匹配 `[A-Za-z0-9-]{1,80}`；其他 host/参数忽略。
- 已登录：写入 `pendingJoinRoom`，显示 `JoinRoomDialog(initialRoomId)`；取消即清除。
- 未登录：保留 `pendingJoinRoom`，登录成功后自动弹出加入房间对话框。
- 深链不直接绕过口令：仍走 `POST /api/r/{roomId}/join`，口令错误在对话框内报错。
- 进程重建时 `pendingJoinRoom` 保存在 `SavedStateHandle`；已被消费的深链不重复弹出。

### 2.5 单向状态流

```mermaid
flowchart LR
    UI["Compose Screen"] -->|"onEvent(UiEvent)"| VM["Feature ViewModel"]
    VM -->|"suspend / Flow"| Repo["Repository"]
    Repo -->|HTTP / WebSocket| Net["core/network QingliaoApi"]
    Repo -->|"Room DAO 事务"| DB["core/storage AppDatabase"]
    Repo -->|"Flow"| VM
    VM -->|"StateFlow<UiState>"| UI
    VM -.->|"Channel<UiEvent> 一次性 toast/导航"| UI
```

约定：

- UI 只读不可变 `UiState`，通过 `StateFlow` + `collectAsStateWithLifecycle` 收集；不直接访问 `QingliaoApi`、DAO、`SharedPreferences`、`Context`（媒体选择器回调除外）。
- 所有写操作走 ViewModel 的 `onEvent`；ViewModel 调 Repository 的 `suspend` 方法；Repository 负责事务、去重、状态机，ViewModel 只做界面状态编排。
- 一次性事件（toast、滚动、打开媒体）用 `Channel<UiEvent>` 或 `SharedFlow`，不塞进 `UiState` 造成旋转重复消费。
- 主题模式、登录态、当前会话由 `AppContainer` 中的单例 Repository 持有；旋转不重建 Socket/数据库。
- 进程死亡后：登录态从 cookie + `qingliao_app` 恢复；会话/好友/消息/草稿/Outbox 从 Room 恢复；`activeRoomId` 由 `SavedStateHandle` 恢复（系统回收任务时有效；用户划掉任务后回到 Home，重新进入会话仍可恢复草稿与 Outbox）。

### 2.6 页面与状态归属

| 页面/组件 | 所属 | ViewModel | 主要数据源 |
| --- | --- | --- | --- |
| 启动恢复/迁移错误页 | T6 `AppShell` | `AppShellViewModel` | `AppContainer.storageReady`、`AuthRepository` |
| 欢迎/登录 | T6 `feature/auth` | `AuthViewModel` | `AuthRepository` |
| 会话列表/筛选/会话菜单/建房/加房 | T7 `feature/home` | `HomeViewModel` | `ChatRepository` |
| 聊天页（消息、分页、发送、重试、搜索、成员、输入中） | T8 `feature/chat` | `ChatViewModel` | `ChatRepository`、`MediaRepository` |
| 联系人/好友码/备注 | T9 `feature/contacts` | `ContactsViewModel` | `ChatRepository` |
| 设置/我的/主题/归档/清理/改昵称/切换身份 | T10 `feature/settings` | `SettingsViewModel` | `SettingsRepository`、`AuthRepository`、`MediaRepository`、`ChatRepository` |
| 图片/视频/语音查看与保存 | T10 `feature/media` | `MediaViewModel` | `MediaRepository` |
| App 壳、Tab、双栏、深链、媒体覆盖 | T6 `ui` | `AppShellViewModel` | `AuthRepository`、`ChatRepository` |

---

## 3. 分层接口

### 3.1 包结构

```text
com.lyrnox.qingliao
├── QingliaoApplication.kt              # T2: 持有 AppContainer
├── MainActivity.kt                     # T6: 单 Activity，edge-to-edge，宿主 AppShell
├── core/
│   ├── network/                        # T2
│   │   ├── QingliaoApi.kt              # 接口
│   │   ├── ApiClient.kt                # OkHttp 实现
│   │   ├── ApiModels.kt                # wire 模型 + ApiException
│   │   ├── ChatSocket.kt               # WebSocket 句柄/监听/事件
│   │   ├── SessionCookieStore.kt       # qingliao_auth cookie_enc 加密读写
│   │   ├── NetworkMonitor.kt           # 网络可用性 StateFlow
│   │   └── ApiConstants.kt
│   ├── storage/                        # T3
│   │   ├── AppDatabase.kt
│   │   ├── entity/*.kt                 # 6 张表
│   │   ├── dao/*.kt
│   │   ├── AppPreferences.kt           # qingliao_app
│   │   ├── LegacyPrefsMigrator.kt
│   │   └── StorageGate.kt
│   ├── security/                       # T2
│   │   ├── CredentialCipher.kt         # AES-GCM 接口
│   │   └── AndroidKeystoreCipher.kt    # Android Keystore 实现
│   └── ui/                             # T5
│       ├── Theme.kt
│       ├── Components.kt
│       └── Icons.kt
├── data/                               # T4
│   ├── AppContainer.kt
│   ├── model/Models.kt                 # 领域模型
│   ├── FriendCode.kt                   # QLF1 原样迁移
│   ├── AuthRepository.kt
│   ├── ChatRepository.kt
│   ├── MediaRepository.kt
│   └── SettingsRepository.kt
├── ui/                                 # T6
│   ├── AppShell.kt
│   └── navigation/AppShellViewModel.kt
└── feature/
    ├── auth/                           # T6
    ├── home/                           # T7
    ├── chat/                           # T8
    ├── contacts/                       # T9
    ├── media/                          # T10
    └── settings/                       # T10
```

旧的 `Api.kt`、`Store.kt`、`Models.kt`、`Theme.kt`、`AppUI.kt`、`MainViewModel.kt` 在新代码合入后由 T12 统一删除；T2–T11 不删除旧文件，避免并行期互相破坏。

### 3.2 `core/network`（T2）

```kotlin
interface QingliaoApi {
    val events: SharedFlow<ApiEvent> // 仅 SessionExpired；HTTP 401 时发出

    suspend fun getSession(): ApiSession?                 // 401 返回 null，不抛
    suspend fun createSession(nickname: String): ApiSession
    suspend fun createRoom(name: String, password: String): ApiRoom
    suspend fun joinRoom(roomId: String, password: String): ApiRoom
    suspend fun roomState(roomId: String): ApiRoom
    suspend fun history(roomId: String, before: String? = null): ApiHistoryPage
    suspend fun sendMessage(roomId: String, text: String, clientId: String): ApiMessage
    suspend fun deleteMessage(roomId: String, messageId: String)
    suspend fun search(roomId: String, query: String): List<ApiSearchHit>

    suspend fun createUpload(roomId: String, request: UploadRequest): UploadTicket
    suspend fun putUpload(
        url: String, file: File, mime: String, size: Long,
        onProgress: (bytesSent: Long) -> Unit = {}
    )
    suspend fun confirmUpload(roomId: String, uploadId: String): ApiMessage
    suspend fun cancelUpload(roomId: String, uploadId: String): ApiMessage? // 服务端已完成时返回 message

    suspend fun resolveDownloadUrl(roomId: String, messageId: String): String
    suspend fun download(
        url: String, dest: File, range: LongRange? = null,
        onProgress: (bytesRead: Long) -> Unit = {}
    ): File

    fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket
    fun clearAuth()
}
```

- 单一共享 `OkHttpClient`；cookie 只保留 `chat`；`clearAuth()` 同时清内存与磁盘。
- cookie 持久化必须经 `CredentialCipher` 加密，`qingliao_auth` 只存 `cookie_enc`（不再写明文 `cookie`）；启动时若发现 1.3.3 遗留的明文 `cookie`，加密迁移后删除明文键。解密失败/密钥失效按“无 cookie”处理并显式进入 `SignedOut`，不崩溃。
- `ApiClient` 只做 HTTP/WS/序列化与错误分类，不做重连、不写 Room、不判断业务状态；401 发出 `ApiEvent.SessionExpired` 并抛 `ApiException(UNAUTHORIZED)`（`getSession()` 除外）。
- `ApiException` 带 `kind: ApiErrorKind`、`status: Int`、`retryable: Boolean`；业务层不解析裸字符串判断错误，除了 403 授权续期需匹配 `message.contains("授权")`（见 §4.3）。
- `ChatSocket` 只暴露 `sendPing()`、`sendTyping()`、`close(code, reason)`；收到未知事件类型忽略，不崩溃。
- 详细 wire 字段与错误码见 [DATA-CONTRACT.md](DATA-CONTRACT.md) §1–§2。

### 3.3 `core/storage`（T3）

- Room v1：`AppDatabase` 包含 6 个实体、6 个 DAO；`exportSchema = true`，禁止 `fallbackToDestructiveMigration`。
- `AppPreferences`：新 SharedPreferences 文件 `qingliao_app`，只存非关系型小字段（昵称、身份、主题、自己的好友码字段、迁移状态/备份）；旧 `qingliao_conversations` 在迁移后保留不删。
- `StorageGate`：`AppContainer.start()` 在 IO 线程执行一次迁移，所有 Repository 的公开入口先 `await` 迁移结果；T6 在启动页展示迁移中/失败。
- 迁移规则、失败策略、表结构见 [DATA-CONTRACT.md](DATA-CONTRACT.md) §4–§5。

### 3.4 `data`（T4）

| 接口 | 职责 | 关键约束 |
| --- | --- | --- |
| `AuthRepository` | 恢复会话、登录、改昵称、退出、会话过期；cookie 生命周期 | 401/退出显式发出一次 `SignedOut`；`qingliao_app.explicit_sign_out` 阻止冷启动自动重登；离线保留本地登录态；不自动把旧 Outbox 用新身份重发 |
| `ChatRepository` | 会话/好友/消息/草稿/Outbox/连接状态机/分页/搜索/房间与好友码操作 | 唯一写入口；事务内完成消息确认 + Outbox 删除 + 会话摘要更新；单房间单 Socket；所有异步结果在每个 await 后校验 `(roomId, openGeneration)`；删除会话不删好友 |
| `MediaRepository` | 附件预处理（复制到应用缓存）、媒体磁盘缓存、流式下载、保存到下载目录、缓存清理 | 不整块读大文件；限制 256 MiB 磁盘缓存；票据 URL 不落盘 |
| `SettingsRepository` | 主题模式读写 | 0 跟随系统 / 1 浅色 / 2 深色 |
| `AppContainer` | 手工依赖注入；单例 API/DB/Preferences/CredentialCipher/Repository/NetworkMonitor | 不把 Repository 暴露成全局 `object`；由 `QingliaoApplication` 持有 |

`ChatRepository` 的公开接口以 [DATA-CONTRACT.md](DATA-CONTRACT.md) §6 为准；T7–T10 不得直接调用 `QingliaoApi` 或 DAO。

### 3.5 `feature/*` 与 ViewModel 拆分约定

- `MainViewModel.kt` 在 2.0 中删除，不再保留“上帝 ViewModel”。
- `AppShellViewModel`（T6）：只负责 `AppShellState`、Tab、当前会话、媒体覆盖、深链、迁移等待、登录态驱动的路由切换；不持有消息列表/输入框/上传状态。
- `AuthViewModel`（T6）：登录表单、恢复状态、错误。
- `HomeViewModel`（T7）：会话列表 Flow、查询/筛选、置顶/免打扰/归档/已读/删除、建房/加房动作。
- `ChatViewModel`（T8）：按 `roomId` 绑定 `ChatRepository`；消息合并列表、草稿、连接状态、分页、发送/重试/取消、搜索、输入中、删除。
- `ContactsViewModel`（T9）：好友列表、查询、好友码、备注、删除。
- `SettingsViewModel`（T10）：主题、归档列表、缓存大小/清理、改昵称、退出、清本地房间。
- `MediaViewModel`（T10）：按 `MediaRef` 加载/保存/重试媒体。

通用规则：

1. ViewModel 通过构造函数注入 Repository（`ViewModelProvider.Factory`），不继承 `AndroidViewModel`；只有 Repository 接触 `Application`/`ContentResolver`。
2. 每个页面只暴露一个 `StateFlow<XxxUiState>` 与 `onEvent(XxxEvent)`；`UiState` 必须能表达 `Loading / Content / Empty / Error / Offline`。
3. 异步操作使用 `viewModelScope`；取消传播到 Repository（`CancellationException` 不转成用户错误）。
4. 表单输入保留在 `UiState` 或 `SavedStateHandle`；草稿持久化由 `ChatRepository` 完成，不依赖 ViewModel 存活。
5. Chat 连接生命周期由 `AppShellViewModel` 调 `ChatRepository.openRoom/closeRoom` 控制：旋转不关闭；退出聊天/切换会话/进入后台超过宽限期才关闭。`ChatViewModel` 不直接关闭 Socket。
6. 禁止在 Composable 内直接启动网络请求或写数据库；副作用只通过 ViewModel 事件。
7. **显式登录态**：`AuthState.SignedIn` 是唯一“已登录”判据，不得用 `nickname.isNotBlank()` 推断；`SignedOut` 必须由 `AuthRepository` 显式发出（登录失败、退出、401、密钥失效），UI 收到后清空聊天路由、关闭 Socket、取消所有房间协程。显式退出/会话过期后写 `qingliao_app.explicit_sign_out=true`；冷启动 `restore()` 见该标志为 true 直接进入 `SignedOut`，不得用保存昵称自动重建会话；只有 `signIn()` 成功或 `restore()` 成功建立/恢复有效会话时才清除该标志。
8. **跨房间隔离（`roomId + openGeneration`）**：`ChatRepository` 维护单调递增的 `openGeneration: Long`，在 `openRoom`、`closeRoom`、切换会话、登录态变化时递增。任何异步结果、WebSocket 事件、历史回包、发送回执、上传回调、重连任务、草稿写入都必须捕获 `(roomId, openGeneration)`，并在**每个 `await`/挂起返回之后、任何写入之前**重新校验；不匹配直接丢弃，不得写入当前房间的 UI、Room 或 Outbox。ViewModel 同样保存自己的 `roomId + openGeneration`，切换房间后旧回调不得更新新房间 `UiState`。

### 3.6 功能入口共享签名（T6–T10 必须遵守）

```kotlin
// T6: feature/auth/AuthRoute.kt
@Composable fun AuthRoute(onAuthenticated: () -> Unit)

// T7: feature/home/ChatsPane.kt
@Composable fun ChatsPane(onOpenConversation: (String) -> Unit)
@Composable fun JoinRoomDialog(
    initialRoomId: String = "",
    onDismiss: () -> Unit,
    onJoined: (roomId: String) -> Unit
)

// T9: feature/contacts/ContactsPane.kt
@Composable fun ContactsPane(onOpenConversation: (String) -> Unit)

// T10: feature/settings/SettingsPane.kt
@Composable fun SettingsPane(onOpenConversation: (String) -> Unit)

// T8: feature/chat/ChatPane.kt
@Composable fun ChatPane(
    roomId: String,
    showBack: Boolean,
    onBack: () -> Unit,
    onOpenMedia: (MediaRef) -> Unit
)

// T10: feature/media/MediaViewer.kt
@Composable fun MediaViewer(ref: MediaRef, onClose: () -> Unit)
```

- 各 Pane 内部自行创建 ViewModel 并管理自己的对话框；只有跨栏导航通过回调上抛。
- `MediaRef(roomId, messageId, kind)` 定义在 `data/model/Models.kt`（T4），T6/T8/T10 共用。
- 具体文件写范围见 [AGENT-SCOPES.md](AGENT-SCOPES.md)。

---

## 4. 网络状态机

### 4.1 状态定义

```kotlin
sealed interface ConnectionState {
    data object Idle : ConnectionState
    data object Connecting : ConnectionState
    data object Connected : ConnectionState
    data class Reconnecting(
        val attempt: Int,          // 从 1 开始
        val nextDelayMs: Long,
        val reason: String
    ) : ConnectionState
    data class WaitingForNetwork(val reason: String) : ConnectionState
    data class AccessDenied(val roomId: String, val message: String) : ConnectionState
    data object AuthExpired : ConnectionState
}
```

UI 映射：

| 状态 | 顶栏文案 | 视觉/操作 |
| --- | --- | --- |
| `Idle` | 空 | 不在聊天页 |
| `Connecting` | 正在连接… | 中性进度点 |
| `Connected` | 已连接 | 主色点 + 在线人数 |
| `Reconnecting` | 已断开，正在重连… | 错误色点 + 顶部横幅“重连”按钮 |
| `WaitingForNetwork` | 网络不可用，等待恢复 | 错误色点 + 横幅；不自动弹 toast |
| `AccessDenied` | 需要房间口令 | 错误色横幅 + “输入口令”按钮，保留草稿 |
| `AuthExpired` | 会话已过期 | 跳转 Auth，保留本地数据 |

### 4.2 连接与重连

1. **打开会话** `openRoom(roomId)`：
   - 进入时递增 `openGeneration`，生成新的 `(roomId, openGeneration)` 上下文并替换旧上下文；旧房间的 Socket、重连 Job、历史/发送/上传协程全部取消或按 `openGeneration` 丢弃。
   - 先读 Room：会话摘要 + 最近 100 条已确认消息 + 草稿 + Outbox，立即显示缓存（离线也能看历史）。
   - 校验会话；`GET /api/r/{roomId}/state`（403 按 §4.3 续期一次）。
   - `GET /api/r/{roomId}/history`（无 `before`）取最新 50 条，按 id 合并入 Room，更新摘要（历史不回填未读）。
   - 建立 WebSocket；收到 `ready` 后执行 `resyncLatest()`（从最新页向前翻页直到锚点/无更多/上限，见 §4.5），补齐“历史拉到建连之间”以及断线期间超过 50 条的缺口，然后进入 `Connected`。
   - 首屏加载失败：有缓存则显示缓存 + 错误横幅/重试；无缓存则显示整页错误态。
2. **心跳**：`Connected` 后每 25 秒发送文本 `ping`；任意入站帧刷新活跃时间；60 秒无入站帧则主动关闭并重连。服务端 ping 限速 12 次/分钟，25 秒间隔安全。
3. **断开**：`onFailure`/非 1000 的 `onClosed` → 若离线转 `WaitingForNetwork`，否则 `Reconnecting`。主动关闭（离开聊天、切换身份、进入后台宽限期结束）不重连。
4. **退避**：基础间隔 `1s, 2s, 4s, 8s, 15s, 15s…`，每次加 0–20% 抖动，上限 18s；成功收到 `ready` 后重置 `attempt = 0`。手动“重连”重置并立即连接。
5. **网络恢复**：`NetworkMonitor` 变为在线时，若当前为 `WaitingForNetwork`/`Reconnecting`，取消等待并立即重连（`attempt` 重置为 0）。
6. **前台/后台**：App 进入后台后保留连接最多 30 秒，超时关闭 Socket 并进入 `Idle`（不弹错）；回到前台且聊天仍打开时重新 `openRoom`（先缓存后 resync）。旋转不触发关闭。
7. **并发保护**：每个房间单 Socket，旧连接的回调通过 `(roomId, openGeneration)` 校验丢弃；重连 Job 单飞；`openRoom` 切换房间时先关旧房间再开新房间。`closeRoom` 后到达的历史/发送/上传结果不得更新任何房间状态，也不得写入 Room/Outbox（除非是对账已确认消息且 roomId 仍存在，仍需 `openGeneration` 校验）。所有挂起调用（HTTP、上传、下载、数据库事务、退避 delay）返回后、写入前都重新校验一次，禁止只在协程启动时检查。

### 4.3 401 / 403 / 404 / 429

- **401 / 显式 SignedOut**：
  - `getSession()` 返回 null 交给 `AuthRepository` 处理（冷启动可自动续期一次）。
  - 其他 HTTP 401 或 WS 关闭 4003 经 `GET /api/session` 确认 401：`AuthRepository.expireSession()` 清理加密 cookie、写 `explicit_sign_out=true`、显式发出 `SignedOut(notice="会话已过期，请重新输入昵称")`；`ChatRepository` 关闭 Socket、取消重连与 resync、清空内存分页游标、递增 `openGeneration`、把当前身份未完成 Outbox 标为 `FAILED`（`lastError = "会话已过期，请重新发送"`，不自动用新身份重发），保留 Room 中会话/好友/消息/草稿。
  - 同一会话多次 401 只触发一次跳转；`SignedOut` 后不再发 API。
  - 用户显式 `signOut()` 同样清理 cookie、写 `explicit_sign_out=true`、显式 `SignedOut`、关闭当前聊天并取消房间协程；保留本地会话/好友/消息/草稿；`nickname` 仅用于预填，不触发自动登录。
  - 冷启动 `restore()` 读取 `explicit_sign_out`：为 true 时直接 `SignedOut`，即使用户名非空也不调用 `POST /api/session`；只有 `signIn()` 成功或 `restore()` 成功恢复有效会话后才清除该标记。
- **403（房间授权过期）**：
  - 判定：HTTP 403 且错误信息包含“授权”（`roomAuth`/capability）；**WebSocket 握手失败 `onFailure(response.code == 403)`**；或 WS 关闭 4003 且 `GET /api/session` 仍有效。
  - WS 握手 403 / 关闭 4003 不直接进入普通紧循环：先走单飞 rejoin 恢复；rejoin 失败（403）进入 `AccessDenied` 并停止自动重连，等用户输入口令；rejoin 返回 401 走 `SignedOut`；网络错误回到退避重连。
  - **rejoin 成功后仍必须退避**：不得在同一回调内立即重开 WebSocket；按当前重连退避序列（至少 1s，连续授权恢复时 2s/4s/8s/15s，带抖动）安排重连。连续自动 rejoin 上限 3 次/60 秒（或连续 3 次未获得稳定 `ready`）；超过则进入 `AccessDenied("房间授权无法恢复，请重新输入口令")` 并停止自动重连。成功 `ready` 并稳定保持 30 秒后重置授权恢复计数；手动“重连”可重置计数但仍需至少 1s 延迟。HTTP 403 续期后只重试原请求一次，不触发无限重试。
  - 处理：同一房间单飞调用 `POST /api/r/{roomId}/join`（使用解密后的本地口令；不写日志），成功后重试原操作一次；并发触发的 state/history/send/upload 共用同一个续期结果。
  - 无本地口令、join 返回 403（口令错误）或续期后仍 403 → `AccessDenied`，提示输入口令；输入正确口令后更新本地口令并重连。
  - join 返回 404 → 房间不存在终态；401 → 走 401；网络错误 → 走重连，不误判为口令错误。
  - 其他 403（例如删除他人消息、Origin 不匹配）不触发续期，直接展示映射后的错误。
- **404**：`房间不存在` → 停止重连，聊天页显示终态错误；保留本地会话，允许返回/删除本地会话。
- **429**：显示“操作过于频繁，请稍后再试”；重连/发送使用退避，不紧循环；有 `Retry-After` 时优先采用（上限 60s）。

### 4.4 消息去重与合并

- **服务端 `id` 是已确认消息的唯一键**；Room 主键 `(roomId, id)`；WS 与 HTTP 同时到达同一 `id` 只保留一条。
- **`clientId` 是发送幂等键**：Outbox 主键 `clientId`，重试不更换（附件过期需新 `clientId` 时见 §4.6）。服务端返回/广播的消息若 `clientId` 与当前身份（`authorId == 当前 session.id`）的 Outbox 匹配，则在同一事务内：写入/更新 `MessageEntity`、删除 Outbox、更新会话摘要、清理本地临时文件。
- **WS 先于 HTTP 返回**：WS 先完成 Outbox 对账；HTTP 返回后按 `id` upsert，不产生第二条。HTTP 成功但响应丢失：重发同一 `clientId` 由服务端幂等返回同一消息，再对账。
- **历史/重连补拉**：按 `id` 去重；同时按 `clientId` 对账 Outbox，避免“已发送但响应丢失”留下幽灵待发气泡。
- **跨房间迟到回包**：历史、发送回执、上传确认、WS 帧都携带目标 `roomId` 与发起时 `openGeneration`；在每个 `await` 后、写入前校验；与当前上下文不一致时丢弃，不得污染当前房间消息、未读、Outbox 或 UI。
- **删除**：`deleted` 单调为 true，不允许被旧历史或重复帧改回 false；删除事件同时清空正文/媒体字段展示。
- **`mine` 不落库**：`MessageEntity` 只存 `authorId`，UI 通过当前会话 id 计算 `mine`；切换身份后旧缓存不会误显示为自己发送。

### 4.5 分页游标

- `next` 是服务端返回的不透明 Base64 字符串，客户端不得解析、拼接或自造；仅原样作为 `before` 查询参数（URL 编码）。
- 首页为最新 50 条（服务端按时间升序返回）；`next != null` 表示还有更早消息。
- `loadOlder` 单飞：带 `before=next` 请求；结果按 `id` 去重后前插；更新 `next`；保持当前可见消息锚点与滚动偏移。
- 加载失败：保留旧游标和已加载消息，显示行内重试；不重置列表。
- 400 游标无效：丢弃本地 `next`，重新拉第一页并按 id 合并，不删除已加载旧消息。
- 重连 `resyncLatest()` 执行 §4.5 的多页补偿，不清空已加载的更早分页与游标；补偿完成后若 `next` 仍非空，继续保留“加载更早消息”入口。
- 离线/进程重启后只显示 Room 中已缓存消息；`loadOlder` 在无网络时提示离线，不伪造游标。
- **重连补偿 > 50 条与删除回放**：`resyncLatest()` 不能只拉一页。重连/手动重连/从后台恢复时，以断开前最新已确认消息 `(createdAt,id)` 为锚点，从最新页开始连续向前翻页（每页 50 条，使用返回的 `next`），直到：
  - 页面中出现锚点消息（按 `id` 匹配），或页面最旧消息已早于锚点，或 `next == null`；
  - 或达到单次补偿上限 20 页 / 1000 条。
  每一页都必须合并 `deleted=true` 墓碑（更新本地已知消息为已删除、清空正文/媒体字段），并按 `clientId` 对账 Outbox。达到上限仍未与锚点衔接时，设置 `SyncState.gap=true`，聊天页顶部显示“有更早消息尚未同步，点击加载更早消息”并提供继续补拉；禁止静默认为已同步完成。锚点之后新到达的消息也一并合并，最终按 `(createdAt,id)` 排序去重。
- 删除回放：离线期间被删除的消息在历史页中仍以 `deleted=1` 返回；补偿/加载更早时必须应用墓碑。若某本地消息未出现在补偿页且锚点已衔接，保留本地记录并等待下次 `loadOlder`/搜索校验，不凭缺失推断删除。

### 4.6 发送与 Outbox 重试

状态：`PENDING → UPLOADING（仅附件）→ SENDING → 完成（删除 Outbox）`；可转到 `FAILED`（可重试或终态）或 `CANCELLED`。

- 入队：校验长度/大小/类型 → 写 Outbox + 清草稿/移动附件到应用缓存（同一事务/顺序保证不丢）→ UI 立即显示乐观气泡（`发送中`/`等待网络`/上传进度）→ 若在线且身份匹配，Worker 立即尝试。
- 稳定 `clientId`：文本/附件重试都复用同一 `clientId`；按钮在 Outbox 存在期间不重复创建。
- 自动重试：仅当前身份、当前房间打开、在线时执行；网络/超时/5xx/429 最多自动 3 次，退避 `1s, 2s, 4s`（加抖动）；之后标 `FAILED`，气泡显示“发送失败，点击重试”。手动重试重置计数。
- 大小预算：单文件严格执行后端限额（图片/语音 10 MiB、视频 100 MiB、文件 50 MiB）；入队前检查剩余磁盘与 Outbox 磁盘预算（默认 512 MiB，超出拒绝并提示清理），同一时刻只跑一个上传任务；流式上传不整块读入内存；服务端会话字节限流 200 MiB/小时、IP 500 MiB/小时，429 时退避且不紧循环。附件本地复制失败/空间不足直接拒绝入队，不产生半条 Outbox。
- 401/403 按 §4.3 处理；403 续期成功后原操作重试一次，不消耗自动次数。
- 文本：`POST send` 带 `clientId`；400（参数）→ 终态失败；409（clientId 已被上传占用）→ 先 resync 对账，仍未找到则终态失败并允许复制/删除。
- 附件三步：
  1. `POST upload`（`clientId,size,mime,filename,kind,duration`）→ 保存 `uploadId`（不保存票据 URL）；同一 `clientId` 的未过期 pending 上传可复用。
  2. `PUT` 到票据 URL，精确 `Content-Type` 与 `Content-Length`，流式读取；失败尽力 `cancel-upload`。
  3. `POST confirm-upload/{uploadId}`；响应丢失时用同一 `uploadId` 重试 confirm（服务端已完成会直接返回消息）。
  - 若 `upload` 返回 410（过期）/409（已取消或已完成）：先 resync 按 `clientId` 对账；已发送则完成；未发送则用新 `clientId` 重建 Outbox 记录（保留本地文件与原始 `createdAt`）再走第 1 步。
  - 取消幂等/竞态：`cancel-upload` 若返回 `{"message":...}`（服务端已完成提交），说明取消竞态输给 confirm，必须按“已发送”对账并保留消息，不能删除；返回 `{}` 才按已取消处理；404 先 resync 再决定；网络失败保留 `CANCELLED` 状态并尽力清理本地文件，服务端由 sweeper 兜底。
  - 413/415/400 → 终态失败，显示映射后的限制提示；用户可删除后重选。
- 取消：用户取消 → 状态 `CANCELLED`，尽力 `cancel-upload`，删除本地临时文件；若 confirm 已并发成功，以 resync 对账到的服务端消息为准，删除 Outbox。
- 会话切换：旧 `sessionId` 的 Outbox 一律不再自动发送；标 `FAILED`/`CANCELLED` 并保留错误原因，清理其临时文件（延迟到用户删除或下次启动清理）。
- 进程重启：Worker 在 `openRoom` 或 App 前台恢复时扫描当前会话的 `PENDING/FAILED(可重试)` 记录继续执行；`UPLOADING/SENDING` 重启后回到 `PENDING` 并先对账。

### 4.7 会话隐藏/删除与好友保护

- **删除/隐藏会话（`deleteConversation(roomId)` / `hideConversation(roomId)`，2.0 不再提供 `removeConversation`）**：只隐藏/删除会话展示与本地消息缓存：
  - 删除 `ConversationEntity`、该房间的 `MessageEntity` 本地缓存、`DraftEntity`、`ReadMarkerEntity`；
  - 取消并删除该房间 `OutboxEntity` 与临时附件文件；
  - **绝不删除 `FriendEntity`**，不得删除好友关系/好友码/好友备注/好友口令；不调用服务端删除房间或消息。
- 若该房间是好友会话：删除后好友仍留在「联系人」，显示为无最近消息；从联系人再次点击时由 `FriendEntity` 重建 `ConversationEntity` 并恢复好友房口令，重新拉取服务端历史后继续聊天。
- **只有显式 `removeFriend(roomId)`** 才删除 `FriendEntity` 与对应 `ConversationEntity` 及本地缓存；仍不删除服务端房间，不通知对方。
- 大厅不可删除；`clearLocalRooms` 只删除 `kind=room` 的会话及其本地缓存，不删除 `kind=friend` 或好友行。

---

## 5. UI 状态与错误规范

### 5.1 状态模型

每个页面的 `UiState` 至少包含：

```kotlin
data class ScreenState<T>(
    val loading: Boolean = false,       // 首次加载或整页加载
    val refreshing: Boolean = false,    // 有内容时的后台刷新
    val data: T? = null,
    val empty: Boolean = false,
    val error: UiError? = null,         // message + retryable + action
    val offline: Boolean = false,
)
```

- **首次加载**：整页骨架/居中进度 + 文案（如“加载中…”），不显示空白页。
- **有缓存再刷新**：显示内容 + 顶部细进度/刷新指示，不清空内容、不闪屏。
- **分页/按钮加载**：局部进度（列表底部“加载中…”、按钮内进度），禁用重复提交。
- **空态**：图标/插画 + 标题 + 说明 + 可选主操作；区分“真的没有”和“筛选/搜索无结果”。
- **错误**：可重试错误用页面内错误块或顶部横幅 + “重试”；表单错误就地显示在字段下；非阻塞确认用 Snackbar/Toast，且不遮挡输入区。
- **离线**：顶部常驻轻量横幅“当前无网络，显示本地内容”；聊天内同时由连接状态点/横幅表达。

### 5.2 空态清单

| 页面/区域 | 标题 | 说明/操作 |
| --- | --- | --- |
| 会话列表（无会话，理论上仅有大厅） | 还没有会话 | 在联系人里添加好友，或新建房间；主操作“新建房间” |
| 会话筛选/搜索无结果 | 没有找到会话 | 换个关键词或清除筛选；提供“清除” |
| 联系人无好友 | 还没有好友 | 把好友码发给对方，或粘贴对方好友码添加；主操作“添加好友” |
| 联系人搜索无结果 | 没有找到好友 | 换个关键词 |
| 聊天无消息 | 还没有消息，打个招呼吧 | 不遮挡输入区 |
| 聊天搜索无结果 | 没有找到相关消息 | 保留搜索框 |
| 成员列表无信息 | 暂无成员信息 | 若已知在线人数则补充显示 |
| 归档为空 | 暂无归档会话 | — |
| 媒体加载失败 | 图片/视频加载失败 | “重试”与“保存到本地” |

### 5.3 错误映射（用户可见文案）

| 场景 | 文案 | 处理 |
| --- | --- | --- |
| 网络不可用/超时 | 网络不可用，请检查连接后重试 | 可重试；离线保留缓存/草稿/Outbox |
| 401 会话过期 | 会话已过期，请重新输入昵称 | 清理 cookie，跳转登录，本地数据保留 |
| 403 房间授权过期且续期失败 | 房间口令已失效，请重新输入口令 | 保留草稿，弹口令输入/重连 |
| 403 删除非本人消息 | 只能删除自己发送的消息 | 不续期，刷新列表 |
| 404 房间不存在 | 房间不存在或已删除 | 终态，返回/删除本地会话 |
| 409 消息状态冲突 | 消息状态已变化，已重新同步 | 触发 resync 对账 |
| 410 上传过期 | 上传已过期，请重新选择文件 | 终态失败，删除/重选 |
| 413 超限 | 文件超过大小限制（图片/语音 10 MB、视频 100 MB、文件 50 MB） | 提交前本地拦截，服务端返回时同样提示 |
| 415 类型不支持 | 不支持的文件类型 | 终态失败 |
| 429 限流 | 操作过于频繁，请稍后再试 | 退避重试 |
| 5xx | 服务暂时不可用，请稍后重试 | 可重试 |
| 解析失败 | 数据解析失败，请重试 | 可重试；不崩溃 |
| 表单校验 | 就地字段错误（如“请填写昵称”“口令至少 8 个字符”） | 不发起请求 |

禁止把异常 `toString()`、HTTP 状态码裸值、URL、cookie、口令、好友码显示给用户或写入日志。

### 5.4 表单校验

- 昵称：先做 NFKC、去零宽/软连字符、`trim()`，长度 1–32；错误“请填写昵称”/“昵称最多 32 个字符”。
- 房间名：`trim()` 后 1–80；口令：8–128（客户端创建/加入输入校验；好友码口令仍按 QLF1 规则 1–128 解析）。
- 房号：`[A-Za-z0-9-]{1,80}`；错误“房号格式不正确”。
- 文字消息：`trim()` 后 1–4000 字符；空白不发送。
- 搜索词：`trim()` 后 1–80；空白不发请求。
- 添加好友：允许整段文本中包含 `QLF1.`；解析失败提示“好友码无效”；禁止重复添加（已存在则更新资料并提示“已更新好友”或直接成功，不产生重复行）。
- 提交中禁用重复点击；失败保留输入，不清空表单。

---

## 6. 主题与可访问性

### 6.1 主题

- 保留 1.3.3 暖色青绿品牌色板（`Theme.kt` 的 Light/Dark 配色、圆角与字号）迁移到 `core/ui/Theme.kt`，以 Material 3 颜色角色为准，功能代码禁止硬编码颜色（媒体查看器纯黑背景除外）。
- 外观三档：跟随系统（0）/ 浅色（1）/ 深色（2），立即生效、持久化、杀进程保留；系统栏图标明暗同步（`WindowCompat` + `isAppearanceLightStatusBars/NavigationBars`）。
- 深色模式不是简单反色：气泡、输入框、对话框、错误横幅、徽标、空态、媒体占位都需有对应颜色角色；文本对比度 ≥ 4.5:1（大字号 ≥ 3:1）。
- 连接状态、未读、错误不能只靠颜色区分：状态点必须配文字，未读必须有数字/“99+”，错误必须有图标/文案。
- 新增颜色语义（如成功/警告）通过 `QingliaoColors` 扩展或 Material 角色映射，T5 统一定义。

### 6.2 可访问性

- 所有可点击目标最小 48dp × 48dp；图标按钮必须有 `contentDescription`（返回、搜索、菜单、麦克风、附件、发送、回到底部、关闭媒体、播放/暂停、重试等）。
- 纯装饰 Emoji/头像在已有文本标签时用 `clearAndSetSemantics {}` 或 `contentDescription = null`，避免读屏重复朗读。
- 输入框有可见标签或语义标签；错误用 `liveRegion`/`error` 语义；对话框标题、确认/取消按钮可读屏聚焦，焦点不逃逸。
- 字体缩放 1.0–2.0：不截断关键按钮文案，不重叠，列表行高自适应；大字号下输入区、顶栏、双栏宽度不崩。
- 支持 TalkBack 遍历顺序与系统返回手势；RTL 属性保持 `supportsRtl=true`，布局优先用 `start/end`、`Arrangement`，避免写死 `left/right`（聊天左右对齐按语义可保留）。
- 动效尊重系统“移除动画/减弱动态效果”（至少避免无限动画干扰）；进度指示不引起布局跳动。
- 色彩不作为唯一状态载体；媒体内容必须有替代文本/失败文案。

---

## 7. 媒体体验约束

### 7.1 通用

- 发送前把选择的内容复制到应用缓存 `cacheDir/outbox/{clientId}`，不依赖临时 `Uri` 权限；上传成功/取消/删除后清理；启动时清理无 Outbox 引用的孤儿文件。
- 客户端按后端同样规则计算 `kind`：`audio` 仅当请求 kind=audio 且 MIME 为 `audio/webm|ogg|mp4|mpeg|wav`；`image` 为 `image/png|jpeg|gif|webp`；`video` 为 `video/mp4|webm|ogg|quicktime`；其余为 `file`。不支持的图片（如 HEIC）按文件发送/显示，不尝试当图片解码。
- 大小限制与文案：图片/语音 ≤ 10 MiB、视频 ≤ 100 MiB、文件 ≤ 50 MiB；文字 ≤ 4000 字符；文件名 ≤ 180 字符；MIME ≤ 100 字符；录音时长 ≤ 60 秒（UI 限制）。
- 下载使用流式写入文件，不把大文件整体读入内存；图片用 `BitmapFactory.Options.inSampleSize` 采样解码，聊天缩略图长边 ≤ 1080px，查看器按屏幕/最大 2048px 解码。
- 磁盘缓存目录 `cacheDir/media/{roomId}/{messageId}`，LRU 上限 256 MiB；设置页显示缓存大小并可“清除图片/媒体缓存”（清内存 + 磁盘，不影响 Outbox 与草稿）。
- 下载票据 URL 60 秒有效，403/过期时重新 `resolveDownloadUrl`；不缓存失败响应；`resolveDownloadUrl` 返回的带 ticket URL 不写日志、不落盘。

### 7.2 图片

- 气泡内按可用宽度与宽高比展示（最大宽约 240dp、高约 280dp），圆角裁切；加载中显示占位/进度，失败显示“[图片] 加载失败”并可重试。
- 点击进入全屏 `MediaViewer`：黑底、Fit 居中、支持双指缩放/双击放大与拖动、关闭按钮 + 系统返回；加载中显示进度，失败可重试/保存。
- 返回聊天后保持原滚动位置与已加载图片；不重复下载。
- 列表滚动时不持有全部原图 bitmap；内存 LRU 按字节上限（约堆的 1/8）。

### 7.3 语音

- 首次录音请求 `RECORD_AUDIO`；拒绝后提示“需要麦克风权限才能录音”，文字/图片/文件仍可用。
- 录制中显示计时与停止按钮；最长 60 秒自动停止发送；过短（文件 < 500 字节）提示“录音时间太短”并删除临时文件；离开聊天/旋转不崩溃并取消/保留安全状态。
- 语音气泡显示播放/暂停与时长；同一时刻只播放一条，离开页面/切换会话释放 `MediaPlayer`；不自动播放；加载失败提示并可重试。
- 录音临时文件在发送完成/取消/失败清理后删除。

### 7.4 视频与文件

- 视频消息显示播放卡片（时长/占位）；点击进入 `MediaViewer` 用平台播放器播放，支持播放/暂停、进度与错误提示；不自动播放；不支持编码时提示“无法播放此视频，可保存到本地”；退出释放播放器。
- 文件消息显示文件名（省略号截断）与格式化大小；点击/菜单“保存到本地”触发下载并写入 `Downloads/Qingliao`（Android 10+ 用 MediaStore；Android 8–9 用应用外部下载目录，与 1.3.3 一致），成功提示保存路径，失败可重试。
- 上传显示进度/不确定进度，允许取消；同时只允许一个附件上传任务，避免重复点击。

---

## 8. 关键设计取舍

| 取舍 | 选择 | 理由 |
| --- | --- | --- |
| 是否改后端加错误码/同步接口 | 不改 | 2.0 明确后端冻结；用 HTTP 状态 + 现有 `error` 文案与端点上下文分类，403 续期仅匹配“授权”并限制一次 |
| 是否引入 Navigation Compose | 不引入 | 只有少量目的地且宽屏需要同时显示列表+聊天；`AppShellViewModel` 路由更直接，少一个依赖与回退栈复杂度 |
| 消息是否直接以 Outbox 为事实源 | 已确认消息入 `MessageEntity`，未确认入 `OutboxEntity`，Repository 合并输出 | 避免把本地临时消息混进服务端游标/排序；重试与对账边界清晰 |
| `mine` 是否落库 | 不落库，按当前 `session.id` 与 `authorId` 计算 | 切换身份/自动续期后缓存不会误判“我的消息” |
| 草稿/Outbox 是否跨身份保留 | 草稿保留；旧身份 Outbox 不自动重发 | 避免把旧身份未发内容以新身份发出；草稿是用户输入，应保留 |
| 本地加密范围 | 强制 Keystore 加密凭据（cookie、房间口令、好友码、迁移备份）；消息/媒体不做内容加密 | 覆盖本地凭据泄露风险；E2EE/消息内容加密仍为非目标；旧 `qingliao_conversations` 为回滚保留只读明文；`allowBackup=false` + `dataExtractionRules` 排除备份 |
| 断网时是否允许发送 | 允许入 Outbox，恢复后自动发 | 满足离线恢复体验；服务端 `clientId` 幂等保证不重复 |
| 媒体是否引入第三方图片/视频库 | 优先平台 API + 轻量自实现 | 保持依赖小；按字节缓存与采样解码可控；若 T10 引入库须先经 lead 批准并更新 Gradle 归属 |
| 旧数据是否删除 | 迁移后保留 `qingliao_conversations` 原始 JSON | 支持回滚/排障；2.0.0 不自动清理旧键 |
| 旧代码何时删除 | T12 集成通过后统一删除 | 并行开发期间避免旧新代码互相破坏，降低合并冲突 |
