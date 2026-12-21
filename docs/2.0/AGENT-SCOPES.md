# 轻聊 Android 2.0 子代理写范围与共享 API

- 分支：`feat/android-2.0.0`
- 基线：`583eb37`（Android `1.3.3`）
- 强制契约：[ARCHITECTURE.md](ARCHITECTURE.md)、[DATA-CONTRACT.md](DATA-CONTRACT.md)、[ACCEPTANCE.md](ACCEPTANCE.md)
- 所有路径相对于 `/root/workspace/qingliao-android`

> 写范围是**并发隔离约定**，不是安全边界。任何代理不得越界修改产品代码、Gradle、Manifest、后端、发布工作流或文档（除 T12 明确允许的集成文件）。跨范围变更必须先由 lead 重新分配任务。

---

## 1. 全局规则

1. **只做本任务列出的文件**；需要新增文件时，在任务完成汇报中列出，若超出本表需先联系 lead 更新本文件。
2. **不修改** `src/**`、`public/**`、`migrations/**`、`wrangler*.jsonc`、`package.json`、`pnpm-lock.yaml`、`android/build.gradle.kts`、`android/settings.gradle.kts`、`android/gradle/**`、`.github/**`（后端冻结、构建插件冻结）。
3. **Gradle 依赖与 Manifest 权限**由 T12 统一修改；T2–T11 只使用基线依赖与已声明权限。需要新依赖（例如 Room、Lifecycle Runtime Compose、测试库）时在完成汇报中列出“建议依赖 + 版本 + 理由”，由 lead/T12 合入 `android/app/build.gradle.kts`。
4. **不执行** 发布、签名、上传、`git commit`、`git push`、改分支/合并。可执行本地编译/测试命令（若环境允许），不得修改构建产物以外的文件。
5. **先读契约再动手**；接口/字段/常量名与 [DATA-CONTRACT.md](DATA-CONTRACT.md) 不一致时以契约为主；发现契约缺陷先在汇报中提出，由 lead 统一修订文档。
6. **共享 API 冻结**：§3 中的签名是跨代理编译契约，T2–T10 不得单方面改名/改参数/改语义；新增方法只追加，不破坏既有签名。
7. **并发安全**：所有协程结果写入前校验 `(roomId, openGeneration)`；登录态以 `AuthState.SignedIn` 为唯一判据；显式退出写 `qingliao_app.explicit_sign_out=true`；凭据只经 `CredentialCipher` 加密落盘。
8. **不改旧文件**：T2–T11 期间保留 `Api.kt`、`Store.kt`、`Models.kt`、`Theme.kt`、`AppUI.kt`、`MainViewModel.kt` 原样，由 T12 在切换完成后统一删除；新代码使用新包名，避免与旧顶层类冲突。
9. **测试与构建**：每个代理至少提供可编译的接口实现与本地自测说明；不要求每个代理都新增测试文件（T11 负责集中测试），但需要保证可测试性（构造函数注入、纯函数、假时钟/假 Socket 接口）。
10. **汇报格式**：完成时列出：改动文件绝对路径、公共 API、验证命令/结果、未解决项/风险、需要 T12 合入的依赖或 Manifest 变更。

---

## 2. 文件写范围矩阵

| 任务 | 代理 | 允许写入（仅这些路径） | 明确不写 |
| --- | --- | --- | --- |
| **T2 网络与安全底层** | `t2-network-core` | `android/app/src/main/java/com/lyrnox/qingliao/core/network/**`、`android/app/src/main/java/com/lyrnox/qingliao/core/security/**` | 任何 UI、Room、Repository、旧 `Api.kt`、Gradle、Manifest（Manifest/XML 资源建议交给 T12） |
| **T3 存储与迁移** | `t3-storage` | `android/app/src/main/java/com/lyrnox/qingliao/core/storage/**`、`android/app/schemas/com.lyrnox.qingliao.core.storage.AppDatabase/1.json` | `core/network`、`core/security`、`data/**`、UI、旧 `Store.kt`、Gradle |
| **T4 数据层与 Repository** | `t4-data` | `android/app/src/main/java/com/lyrnox/qingliao/data/**` | `core/**`、`feature/**`、`ui/**`、旧 `Models.kt`、Gradle |
| **T5 主题与通用组件** | `t5-design-system` | `android/app/src/main/java/com/lyrnox/qingliao/core/ui/**` | 旧 `Theme.kt`、`AppUI.kt`、`feature/**`、Gradle |
| **T6 App 壳与登录** | `t6-shell-auth` | `android/app/src/main/java/com/lyrnox/qingliao/QingliaoApplication.kt`、`MainActivity.kt`、`ui/**`、`feature/auth/**` | 旧 `MainViewModel.kt`（T12 删除）、`feature/home|chat|contacts|settings|media/**`、`data/**`、Gradle |
| **T7 首页与会话列表** | `t7-home` | `android/app/src/main/java/com/lyrnox/qingliao/feature/home/**` | `ui/**`、`feature/chat|contacts|settings|media/**`、`data/**`、旧 `AppUI.kt`、Gradle |
| **T8 聊天页** | `t8-chat` | `android/app/src/main/java/com/lyrnox/qingliao/feature/chat/**` | `feature/media/**`（只通过 `onOpenMedia(MediaRef)` 回调）、`ui/**`、`data/**`、旧 `MainViewModel.kt`、Gradle |
| **T9 联系人与好友码 UI** | `t9-contacts` | `android/app/src/main/java/com/lyrnox/qingliao/feature/contacts/**` | `data/FriendCode.kt`（T4 迁移，只读引用）、`feature/home/**`、`ui/**`、Gradle |
| **T10 设置、我的与媒体查看** | `t10-settings-media` | `android/app/src/main/java/com/lyrnox/qingliao/feature/settings/**`、`feature/media/**` | `feature/chat/**`、`feature/home|contacts|auth/**`、`ui/**`、`data/**`、Gradle |
| **T11 自动化测试** | `t11-tests` | `android/app/src/test/**`、`android/app/src/androidTest/**`、`android/app/schemas/**`（只读校验，不改 schema）、`docs/2.0/test-report.md`（如需要） | 产品代码（发现缺陷只汇报，不直接改）；Gradle（测试依赖由 T12 加） |
| **T12 集成、版本与文档** | `t12-integration` | 全部产品代码（集成修复）、`android/app/build.gradle.kts`、`android/app/src/main/AndroidManifest.xml`、`android/app/src/main/res/xml/**`、`android/app/src/main/res/values/**`、`android/app/src/main/res/values-night/**`、`README.md`、`android/README.md`、`docs/FRIENDS.md`、`docs/2.0/**`、`.github/workflows/android-release.yml`、`android/releases/**`；删除旧顶层 `Api.kt`、`Store.kt`、`Models.kt`、`Theme.kt`、`AppUI.kt`、`MainViewModel.kt` | 后端 `src/**`、`public/**`、`migrations/**`、`wrangler*.jsonc`、`package.json`、`pnpm-lock.yaml`、`android/build.gradle.kts`、`android/settings.gradle.kts` |

补充：

- T2 的 `core/security/**` 由 T2 创建，T3/T4 只读调用 `CredentialCipher` 接口；T2 必须提供 `FakeCredentialCipher`（可放在 `core/security/FakeCredentialCipher.kt` 或测试源，但不要放进 `src/main` 之外的任务范围）。
- T3 的 `AppDatabase` 包名为 `com.lyrnox.qingliao.core.storage`，schema 路径按 Gradle 配置；T3 在汇报中明确 `room.schemaLocation` 所需配置，T12 加入 Gradle。
- T6 创建 `QingliaoApplication` 与新的 `MainActivity`；旧 `MainViewModel.kt` 暂留但不再被引用。T6 不删除旧文件。
- T8 的聊天内图片/视频/语音点击只调用 `onOpenMedia(MediaRef)`；查看器 UI 与播放器在 T10。T8 可保留气泡内的占位/缩略图组件（放在 `feature/chat/**`），不得直接实现 `MediaViewer`。
- T10 的 `MediaViewer` 与 `SettingsPane` 是独立文件；T10 不修改 T8 的 `ChatPane`。
- T11 不改产品代码；缺陷写入汇报/`docs/2.0/test-report.md`，由对应 owner 或 T12 修复。
- T12 是唯一允许删除旧文件和改版本/Manifest/资源的任务；其删除动作在 T2–T11 全部完成且新壳可编译后执行。

---

## 3. 共享 API 清单（跨任务编译契约）

### 3.1 T2 产出（`core/network`、`core/security`）

```kotlin
// core/network/ApiModels.kt
data class ApiSession(val id: String, val nickname: String, val expires: Long = 0L)
data class ApiRoom(val id: String, val name: String, val kind: String = "private")
data class ApiMessage(/* 字段见 DATA-CONTRACT §1.5 */)
data class ApiHistoryPage(val messages: List<ApiMessage>, val next: String?)
data class ApiSearchHit(/* 字段见 DATA-CONTRACT §1.5 */)
data class UploadRequest(val clientId: String, val size: Long, val mime: String, val filename: String, val kind: String? = null, val duration: Double? = null)
data class UploadTicket(val id: String, val url: String, val mime: String, val expires: Long)
enum class ApiErrorKind { UNAUTHORIZED, FORBIDDEN, NOT_FOUND, CONFLICT, GONE, PAYLOAD_TOO_LARGE, UNSUPPORTED_MEDIA_TYPE, RATE_LIMITED, BAD_REQUEST, SERVER, NETWORK, TIMEOUT, PARSE, CANCELLED }
class ApiException(val status: Int, override val message: String, val kind: ApiErrorKind) : Exception(message) { val retryable: Boolean }
sealed interface ApiEvent { data object SessionExpired : ApiEvent }

// core/network/QingliaoApi.kt
interface QingliaoApi {
    val events: SharedFlow<ApiEvent>
    suspend fun getSession(): ApiSession?
    suspend fun createSession(nickname: String): ApiSession
    suspend fun createRoom(name: String, password: String): ApiRoom
    suspend fun joinRoom(roomId: String, password: String): ApiRoom
    suspend fun roomState(roomId: String): ApiRoom
    suspend fun history(roomId: String, before: String? = null): ApiHistoryPage
    suspend fun sendMessage(roomId: String, text: String, clientId: String): ApiMessage
    suspend fun deleteMessage(roomId: String, messageId: String)
    suspend fun search(roomId: String, query: String): List<ApiSearchHit>
    suspend fun createUpload(roomId: String, request: UploadRequest): UploadTicket
    suspend fun putUpload(url: String, file: File, mime: String, size: Long, onProgress: (Long) -> Unit = {}): Unit
    suspend fun confirmUpload(roomId: String, uploadId: String): ApiMessage
    suspend fun cancelUpload(roomId: String, uploadId: String): ApiMessage?
    suspend fun resolveDownloadUrl(roomId: String, messageId: String): String
    suspend fun download(url: String, dest: File, range: LongRange? = null, onProgress: (Long) -> Unit = {}): File
    fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket
    fun clearAuth()
}
interface ChatSocket { fun sendPing(): Boolean; fun sendTyping(): Boolean; fun close(code: Int, reason: String) }
interface ChatSocketListener {
    fun onOpen()
    fun onMessage(text: String)
    fun onFailure(t: Throwable, httpCode: Int?)
    fun onClosed(code: Int, reason: String)
}
class ApiClient(context: Context, cipher: CredentialCipher) : QingliaoApi // 具体构造可由 T2 调整，但必须可注入 Context/CredentialCipher

// core/security/CredentialCipher.kt
interface CredentialCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String?
}
class AndroidKeystoreCipher(context: Context) : CredentialCipher
```

T2 必须暴露给 T4 的辅助：
- `ApiClient` 通过 `events` 发出 `SessionExpired`；`getSession()` 401 返回 null 不发事件。
- `openSocket` 的 `onFailure` 必须带 `httpCode`（WebSocket 握手 HTTP 状态码，例如 403），供 T4 区分“授权恢复”和“网络失败”；`onClosed(4003, ...)` 原样传递。
- `ChatSocketListener` 回调必须在 OkHttp 线程回调，T4 负责切回协程上下文；不得在 T2 内部重连/写数据库。
- `ApiClient` 构造时读取 `qingliao_auth.cookie_enc`（旧明文 `cookie` 迁移在 `SessionCookieStore`/T2 内完成），`clearAuth()` 同时清内存与磁盘。

### 3.2 T3 产出（`core/storage`）

- 6 个实体：`ConversationEntity`、`FriendEntity`、`MessageEntity`、`OutboxEntity`、`DraftEntity`、`ReadMarkerEntity`，字段/主键/索引严格按 DATA-CONTRACT §4。
- 6 个 DAO：`ConversationDao`、`FriendDao`、`MessageDao`、`OutboxDao`、`DraftDao`、`ReadMarkerDao`，方法按 DATA-CONTRACT §4.7。
- `AppDatabase`：`@Database(version = 1, exportSchema = true)`，`AppDatabase.getInstance(context)` 或通过 `Room.databaseBuilder` 创建（T4 负责单例，不要求 T3 写 `AppContainer`）。
- `AppPreferences`：`qingliao_app` 键名与加密字段见 DATA-CONTRACT §5.1/§5.5；提供同步/挂起读取接口（T3 定义，T4 使用），至少包含：
  - `nickname(): String`、`setNickname(String)`
  - `identity(): String`、`setIdentity(String)`
  - `themeMode(): Int`、`setThemeMode(Int)`
  - `explicitSignOut(): Boolean`、`setExplicitSignOut(Boolean)`
  - `ownFriendRoomId/Name(): String`、`ownFriendPassword(): String?`、`ownFriendCode(): String?`（解密后）
  - `setOwnFriend(roomId, name, password, code)`（加密写入）
  - `legacyMigrationState(): String`、`setLegacyMigrationState(String)`
  - `legacyBackupRaw(): String?`、`setLegacyBackupRaw(String?)`（加密）
- `LegacyPrefsMigrator`：`suspend fun migrate(): LegacyMigrationResult`，返回 `DONE / DEGRADED / FAILED` 与跳过计数/错误信息（不含敏感内容）；实现 §5.3 的“先 Room 事务，后偏好与 DONE；重跑幂等 upsert、禁止清空新数据”。
- `StorageGate`：`suspend fun awaitReady(): LegacyMigrationResult`；T4 的 Repository 入口调用。
- `SessionCookieStore` 归 T2（`core/network`），不归 T3；T3 不读写 `qingliao_auth`。

### 3.3 T4 产出（`data`）

- 领域模型与接口签名严格按 DATA-CONTRACT §3、§6：
  - `FriendCode`（从旧 `Store.kt` 迁移，纯 JVM 可测）
  - `AuthRepository` / `DefaultAuthRepository`
  - `ChatRepository` / `DefaultChatRepository`
  - `MediaRepository` / `DefaultMediaRepository`
  - `SettingsRepository` / `DefaultSettingsRepository`
  - `AppContainer`
- T4 负责 `QingliaoApplication` 不在其写范围；`AppContainer` 由 T6 在 `QingliaoApplication` 中创建并调用 `start()`。
- `AppContainer` 构造必须支持测试注入（至少 `QingliaoApi`、`AppDatabase`、`AppPreferences`、`CredentialCipher`、`NetworkMonitor` 可替换或提供 `FakeAppContainer` 工厂）；不要硬编码 `AndroidKeystoreCipher` 在不可替换的路径。
- `ChatRepository.openRoom(roomId)` 的 `openGeneration` 为 `Long` 单调递增（从 0 开始，每次 `openRoom/closeRoom/切换/登录态变化` +1）；`observeMessages(roomId)` 只返回该房间的合并列表。
- `ChatRepository.deleteConversation(roomId)` / `hideConversation(roomId)` 仅隐藏/删除会话展示与该房间本地消息缓存（并取消 Outbox、删草稿/已读游标），**不删 `FriendEntity`**；只有显式 `removeFriend(roomId)` 才删 `FriendEntity` 及对应会话/缓存。2.0 不再提供 `removeConversation`。
- `AuthRepository` 显式 `SignedOut` + `qingliao_app.explicit_sign_out`；`ChatRepository` 观察 `authState`，`SignedOut` 时关闭 Socket、取消重连、递增 generation、旧身份 Outbox 不自动重发。
- `MediaRepository.prepareFromUri/prepareRecording` 返回的 `PreparedAttachment` 中 `file` 已复制到 `cacheDir/outbox/{clientId}`；T8 只调用 `sendAttachment(roomId, attachment)`。
- `AppContainer.start()` 在 IO 启动 `LegacyPrefsMigrator.migrate()`，`storageReady` 可等待；`ChatRepository`/`AuthRepository` 构造不得阻塞主线程。

### 3.4 T5 产出（`core/ui`）

```kotlin
@Composable fun QingliaoTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit)
@Composable fun Avatar(name: String, size: Dp = 44.dp, modifier: Modifier = Modifier)
@Composable fun UnreadBadge(count: Int, modifier: Modifier = Modifier)
@Composable fun EmptyState(title: String, subtitle: String, icon: ImageVector? = null, action: (@Composable () -> Unit)? = null, modifier: Modifier = Modifier)
@Composable fun LoadingState(text: String = "加载中…", modifier: Modifier = Modifier)
@Composable fun ErrorState(message: String, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier)
@Composable fun ConnectionBanner(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null)
@Composable fun ScreenHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {})
@Composable fun PrimaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true, loading: Boolean = false, modifier: Modifier = Modifier)
@Composable fun QingliaoTextField(value: String, onValueChange: (String) -> Unit, label: String, error: String? = null, modifier: Modifier = Modifier)
```

- 颜色角色/形状/字体从 1.3.3 `Theme.kt` 迁移；提供 `QingliaoColors`（成功/警告等）或等价扩展，禁止功能代码硬编码颜色。
- 图标使用 Material Icons 或 Compose `ImageVector`（如基线无 `material-icons-extended`，T5 自建 `Icons.kt` 或使用文字符号时必须提供 `contentDescription`）；T5 不新增依赖。
- 组件必须支持字体缩放、深色、最小 48dp 触控、可访问性语义。

### 3.5 T6–T10 产出（`feature/*`、`ui/**`）

- T6：`QingliaoApplication.kt`、`MainActivity.kt`、`ui/AppShell.kt`、`ui/navigation/AppShellViewModel.kt`、`feature/auth/**`。
- T7：`feature/home/**`：`HomePane`/`ChatsPane`、`HomeViewModel`、会话列表项、筛选/搜索、建房/加房/加好友/我的好友码对话框（可复用 T5 组件与 T4 `ChatRepository`）。
- T8：`feature/chat/**`：`ChatPane`、`ChatViewModel`、消息列表/气泡/输入区/连接横幅/分页/搜索/成员对话框；通过 `onOpenMedia(MediaRef)` 交给 T10。
- T9：`feature/contacts/**`：`ContactsPane`、`ContactsViewModel`、好友列表/备注/删除/好友码对话框；只调用 `ChatRepository`。
- T10：`feature/settings/**`、`feature/media/**`：`SettingsPane`、`SettingsViewModel`、`MediaViewer`、`MediaViewModel`、图片缩放/视频播放/语音播放组件、保存到本地与缓存清理。
- 所有 Pane 使用 T6 约定签名（见 ARCHITECTURE §3.6），内部自行创建 ViewModel（通过 `viewModel(factory = ...)`），不接收 ViewModel 参数；仅通过回调上抛跨栏导航。
- 所有 `UiState` 必须包含 Loading/Content/Empty/Error/Offline 表达；一次性事件用 `Channel`/`SharedFlow`。
- 所有功能代码只依赖 `core/ui` 组件与 `data` 接口，不直接访问 `QingliaoApi`、DAO、`SharedPreferences`、`Context`（媒体选择器/权限请求/播放器构造等平台回调除外，放在 T10 `feature/media` 内部）。

### 3.6 跨任务类型位置（唯一来源）

| 类型 | 定义位置 | 使用方 |
| --- | --- | --- |
| `ApiSession/ApiRoom/ApiMessage/.../ApiException/ApiErrorKind` | `core/network/ApiModels.kt`（T2） | T2、T4、T11 |
| `QingliaoApi/ChatSocket/ChatSocketListener` | `core/network/QingliaoApi.kt`（T2） | T2、T4、T11 |
| `CredentialCipher/AndroidKeystoreCipher` | `core/security/CredentialCipher.kt`（T2） | T2、T3、T4、T6 |
| 6 个 Entity、DAO、`AppDatabase`、`AppPreferences`、`LegacyPrefsMigrator`、`StorageGate` | `core/storage/**`（T3） | T3、T4、T11 |
| `Conversation/Friend/ChatMessage/MediaRef/PreparedAttachment/SearchResult/AuthState/ConnectionState/LoadMoreResult/SyncState` | `data/model/Models.kt`（T4） | T4、T6–T11 |
| `FriendCode` | `data/FriendCode.kt`（T4） | T4、T11 |
| `AuthRepository/ChatRepository/MediaRepository/SettingsRepository/AppContainer` | `data/**`（T4） | T4、T6–T11 |
| 通用 Composable 与主题 | `core/ui/**`（T5） | T6–T10 |
| `AppShellViewModel/AppShellState/AppRoute/HomeTab` | `ui/navigation/AppShellViewModel.kt`（T6） | T6、T12 |
| 各 `XxxViewModel/XxxUiState/XxxEvent` | 各自 `feature/**`（T6–T10） | 各自任务、T11 |

---

## 4. 依赖与 Manifest 变更申请（由 T12 统一合入）

T2–T11 在完成汇报中列出，不要直接改 `android/app/build.gradle.kts` / `AndroidManifest.xml`：

| 需求 | 建议 | 提出方 | 备注 |
| --- | --- | --- | --- |
| Room | `androidx.room:room-runtime`、`room-ktx`、KSP `room-compiler`（或 `kapt`） | T3 | 需在 `android/build.gradle.kts` 加 KSP 插件（T12 负责；若插件冻结，T3 可改用 kapt 并在汇报说明） |
| Lifecycle Runtime Compose | `androidx.lifecycle:lifecycle-runtime-compose:2.8.7` | T6–T10 | 用于 `collectAsStateWithLifecycle` |
| Activity Compose | 基线已有 `1.9.3` | T6 | 无需新增 |
| 测试库 | JUnit4、kotlinx-coroutines-test、MockWebServer、Room testing、Turbine、Compose UI test | T11 | T12 合入 |
| Manifest | `dataExtractionRules`、`fullBackupContent`、`res/xml/data_extraction_rules.xml`、`res/xml/backup_rules.xml` | T2/T3 提出，T12 写入 | 保持 `allowBackup=false` 与现有权限不变 |
| 版本号 | `versionCode` 从 62 起、`versionName 2.0.0-*` | T12 | T2–T11 不动 `build.gradle.kts` |
| 图标/主题资源 | `res/values`、`res/values-night` 微调 | T12（或 lead 另行分配 T5） | T5 只写 Kotlin 主题/组件，不写 res |

---

## 5. 并发冲突规避

- **同一文件只有一个 owner**；发现需要修改他人文件时，不改，汇报给 lead。
- **共享类型先定接口再实现**：T2/T3/T4 先按本文档提交接口/空实现（或直接在各自文件完成），T6–T10 按接口编码；若接口需变更，T2/T3/T4 在汇报中注明，由 lead 更新契约与通知下游。
- **T11 测试文件命名**：按 `src/test/java/com/lyrnox/qingliao/...` 与 `src/androidTest/java/com/lyrnox/qingliao/...` 分目录；不修改产品源文件。
- **T12 集成顺序**：确认 T2–T11 完成 → 合入依赖/Manifest → 编译新壳 → 删除旧 `Api.kt/Store.kt/Models.kt/Theme.kt/AppUI.kt/MainViewModel.kt` → 版本号/文档 → 回归测试。
- **构建产物**：`android/app/build/**`、`android/.gradle/**` 为生成物，不手工编辑、不提交；测试报告放 `docs/2.0/` 时由 T11/T12 负责。

---

## 6. 任务完成检查清单

每个代理完成前自检：

- [ ] 只改了本表允许的路径；`git status --short` 无越界文件。
- [ ] 未改 Gradle/Manifest/后端/旧顶层文件（T12 除外）。
- [ ] 公共 API 与 DATA-CONTRACT/本文件一致；未擅自改名/改语义。
- [ ] 所有异步结果写入前校验 `(roomId, openGeneration)`；登录态使用显式 `AuthState` + `explicit_sign_out`；凭据加密；删除会话不删好友；403/4003 退避。
- [ ] 有可编译/可运行的自测或说明；未执行项如实标注。
- [ ] 汇报包含：改动文件、公共 API、验证结果、未解决风险、需 T12 合入项。
