# 轻聊 Android 2.0 验收契约

- 适用：T2–T12、QA、发布负责人
- 原则：**未执行的项目不得标为通过**；模拟器/桩服务结果不得替代真机结果；证据必须可追溯（设备、系统版本、构建 SHA、步骤、结果、截图/录屏/logcat）。
- 配套：[ARCHITECTURE.md](ARCHITECTURE.md)、[DATA-CONTRACT.md](DATA-CONTRACT.md)、[AGENT-SCOPES.md](AGENT-SCOPES.md)

---

## 1. 验收分层

| 层级 | 目的 | 环境 | 阻断级别 |
| --- | --- | --- | --- |
| L1 单元测试（JVM） | FriendCode、迁移、网络解析、状态机、Repository、ViewModel | `./gradlew testDebugUnitTest` | P0/P1 失败即阻断 |
| L2 仪器/DAO/Compose 测试 | Room DAO、迁移事务、导航、主题、可访问性、媒体查看 | 模拟器或真机 `connectedDebugAndroidTest` | 相关门槛阻断 |
| L3 构建/静态检查 | 编译、Lint、包名/版本、后端零改动、文件范围 | 本机/CI | 任一失败阻断 |
| L4 真机手工矩阵 | 冷启动、登录、好友码、建房、消息/媒体、断网恢复、杀进程、旋转、深色、宽屏 | 真机/平板 | Alpha 起逐级扩大 |
| L5 发布门禁 | 版本、签名说明、升级/回滚、产物校验 | 发布负责人 | 正式版阻断 |

---

## 2. 自动化测试矩阵

### 2.1 JVM 单元测试（T11 实现，T2–T10 提供可测接口）

| 测试类/文件 | 覆盖点 | 必须断言 |
| --- | --- | --- |
| `FriendCodeTest` | QLF1 编码/解析 | 1.3.3 金样本编码逐字节一致；前后夹杂文字可解析；`v=1`/`"1"`；非法 Base64/版本/房号/空名/口令超 128/缺失字段报“好友码无效”；Unicode 名称往返一致 |
| `LegacyPrefsMigratorTest` | SharedPreferences JSON 迁移 | 空状态；完整状态；friends/rooms 重复；lobby 混入被跳过；字段类型异常容错；未读钳制 0..9999；旧好友房修复与 1.3.3 行为一致；损坏 JSON 进入 `DEGRADED` 且保留加密原始串；**先 Room 事务后写 DONE**；Room 提交后 DONE 写失败重跑幂等、不重复插入、**不清空新数据**；事务失败回滚且旧键不删；重复启动幂等；旧键在成功后仍存在 |
| `RoomDaoTest`（JVM 可测部分） | 排序/去重/查询语义 | lobby 最前；置顶优先；时间倒序；未读累加与清零；消息 `(createdAt,id)` 排序；`deleted` 单调；Outbox 状态与排序；草稿读写 |
| `ApiClientContractTest`（MockWebServer） | HTTP 契约 | 路径/方法/请求体/Origin 正确；cookie 仅存 `chat`；`client_id`/`clientId`、`deleted` 0/1/null 解析；401 返回 null/发事件；403/404/409/410/413/415/429/5xx 映射到 `ApiErrorKind`；`retryable` 正确；上传三步精确 Content-Type/Length 且失败调用 cancel；历史 `before` URL 编码；下载 ticket 二次请求；不记录敏感信息 |
| `WebSocketContractTest` | WS 帧解析 | ready/presence/message/deleted/typing/pong；未知事件忽略；4003/1000 处理；握手 `onFailure(403)` 归类为授权恢复；心跳文本为 `ping`；typing 节流 |
| `ChatStateMachineTest`（假时钟/假 Socket） | 连接状态机 | 初始 Connecting；ready→Connected；失败→Reconnecting；退避序列 1/2/4/8/15s + 抖动范围；成功重置；网络恢复立即重连；心跳超时触发重连；关闭后不重连；旧 `(roomId, openGeneration)` 回调被忽略；**WS 403/4003 rejoin 成功后仍按退避重连，连续自动 rejoin 上限 3 次/60 秒，超限 AccessDenied，无紧循环** |
| `Auth403401Test` | 鉴权异常 | 401 只触发一次 SignedOut、清加密 cookie、写 `explicit_sign_out=true`、保留本地数据；`restore()` 见 `explicit_sign_out=true` 直接 SignedOut 不自动续期；signIn/restore 成功才清标志；403 授权过期单飞 rejoin 并只重试一次；错误口令→AccessDenied；WS 4003 区分会话过期与房间授权过期；其他 403 不 rejoin |
| `OutboxRetryTest` | 发送幂等与重试 | 文本重试复用 `clientId`；WS/HTTP 双到达只留一条；HTTP 成功响应丢失后重试不重复；离线入队后恢复只发一次；自动重试 3 次后 FAILED；手动重试重置；附件 410/409 对账后新 `clientId`；confirm 重试幂等；**cancel-upload 返回 message 时按已发送保留、不删消息**；取消/会话切换清理；旧 session Outbox 不被新身份重发；超大小/磁盘预算拒绝入队 |
| `PaginationTest` | 游标与合并 | `next` 原样回传；50 条分页不重叠；去重；前插顺序正确；重连 resync 不丢旧页；**断线漏 >50 条（如 130 条）多页补偿到锚点、删除墓碑回放**；达到 20 页/1000 条上限未衔接置 `gap=true` 并可继续加载；400 游标重置；离线 loadOlder 返回错误/NoMore |
| `ChatRepositoryTest`（fake API/DAO） | 会话/好友/草稿/未读 | 建房/加房/好友码单飞只建一个房；重复加好友不重复；备注更新展示名；归档/置顶/免打扰/删除；**`deleteConversation`/`hideConversation` 仅删会话展示与该房间消息缓存、草稿、Outbox，不删 `FriendEntity`；从联系人可重建会话；只有 `removeFriend` 才删好友**；历史不回填未读；聊天可见时不增未读；草稿去抖/发送后清除 |
| `AuthRepositoryTest` | 会话恢复 | 冷启动 200/401 自动续期一次/离线保留登录/4xx 退出；`explicit_sign_out` 持久化、冷启动不自动重登、成功登录后清除；改昵称；退出保留本地数据 |
| `CrossRoomIsolationTest` | 跨房间异步隔离 | A 房间的历史/发送/上传/WS 回调在切换到 B 房间（`openGeneration` 递增）后返回：不写 B 房间 UI/Room/Outbox/未读；旧 Socket 回调被丢弃；草稿/Outbox 仍归属原 roomId |
| `HistoryCompensationTest` | 补偿与删除回放 | 离线期间 130 条新消息 + 旧消息被删除；重连逐页补到锚点、墓碑更新、顺序正确、无重复；重连中切房/退出后结果被丢弃；删除事件与历史墓碑一致 |
| `CredentialCipherTest` | 本地凭据加密 | 旧明文 cookie/口令/好友码迁移后 `cookie_enc`/`passwordCipher`/`*_enc` 可解密且磁盘无明文；旧明文键删除；Keystore/解密失败回退 SignedOut/AccessDenied 不崩溃；`dataExtractionRules`/`backup_rules` 存在并排除全部域 |
| `MediaRepositoryTest`（fake 文件/ContentResolver） | 媒体预处理与缓存 | 按后端规则计算 kind；大小/MIME/文件名限制；流式复制；缓存命中/原子写/LRU 淘汰/清理不影响 outbox；失败不留临时文件 |
| `ViewModelTest`（Turbine/协程测试） | 页面状态 | 首次 Loading→Content/Empty/Error；刷新不清空内容；表单校验；一次性事件不重复消费；草稿/主题/分页/重试状态正确 |

### 2.2 仪器与 Compose 测试（T11，真机/模拟器）

| 测试 | 覆盖点 |
| --- | --- |
| `AppDatabaseMigrationTest` | Room v1 建库、6 张表主键/索引存在、DAO 事务、schema JSON 与版本 1 一致；禁止 destructive fallback |
| `NavigationTest` | 窄屏 Auth→Home→Chat→Media 返回栈；深链登录前后弹出 JoinRoomDialog；宽屏 ≥840dp 显示 Rail + 列表 + 聊天；切换会话替换右栏；旋转保留当前会话 |
| `ThemeAndAccessibilityTest` | 跟随系统/浅色/深色切换；关键图标按钮有 contentDescription；字体 200% 无关键按钮截断；空/错/加载态可读；对话框可聚焦关闭 |
| `ChatScreenTest` | 消息列表日期分隔/分组/乐观气泡/失败重试/加载更早/回到底部/媒体占位；输入区 IME 不遮挡 |
| `MediaViewerTest` | 图片加载/失败重试/全屏关闭；视频/音频播放器释放；保存动作调用；返回后聊天滚动位置保持 |
| `HomeContactsSettingsTest` | 筛选/搜索空态；好友码对话框生成/复制/分享；备注/主题/归档/清理确认对话框 |

### 2.3 构建与静态门禁

```bash
cd /root/workspace/qingliao-android/android
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
# 有设备/模拟器时
./gradlew connectedDebugAndroidTest

# 包名、版本、权限检查
aapt dump badging app/build/outputs/apk/debug/app-debug.apk | grep -E "package:|sdkVersion|targetSdkVersion|uses-permission"

# 后端零改动（输出必须为空）
git -C /root/workspace/qingliao-android diff 583eb37 -- \
  src public migrations wrangler.jsonc wrangler.test.jsonc package.json pnpm-lock.yaml

# 写范围检查（T2–T11 不得越界）
git -C /root/workspace/qingliao-android status --short
```

门禁：

- `testDebugUnitTest` 全部通过；`lintDebug` 无新增 error（warning 需记录并评估）。
- `assembleDebug` 成功；包名 `com.lyrnox.qingliao`；权限仍只有 `INTERNET`、`ACCESS_NETWORK_STATE`、`RECORD_AUDIO`（Android 系统可能额外标注默认权限，核对 Manifest 源文件无新增）。
- Manifest 含 `allowBackup="false"`、`dataExtractionRules="@xml/data_extraction_rules"`、`fullBackupContent="@xml/backup_rules"`；两份 XML 排除 `root/file/database/sharedpref/external`；`core/security` 使用 Android Keystore AES-GCM 加密 cookie/口令/好友码，磁盘检查无明文（旧 `qingliao_conversations` 回滚备份除外，需在证据中注明）。
- 后端零改动命令输出为空。
- T2–T11 的 `git status` 改动均在其写范围内（见 [AGENT-SCOPES.md](AGENT-SCOPES.md)）；T12 统一删除旧文件并更新版本/文档。

### 2.4 必须存在的测试夹具

- `legacy-state-1.3.3.json`：真实 1.3.3 导出的完整 `state` 金样本（含好友、房间、好友码、未读、置顶/归档）。
- `legacy-state-corrupt.json`：截断/非法 JSON。
- `friendcode-golden.txt`：1.3.3 生成的固定好友码与解析结果。
- `messages-fixtures.json`：含 `client_id`、`deleted` 0/1、null 字段、系统消息、各媒体 kind。
- 假时钟/假网络/假 Socket 测试工具（T11 自建，放在 `src/test` 内，不依赖真实后端）。

---

## 3. 真机验收矩阵

### 3.1 设备与配置

| 代号 | 设备形态 | 分辨率/宽度 | Android | 用途 |
| --- | --- | --- | --- | --- |
| D1 | 小屏手机 | 360×640dp | 8（API 26） | minSdk 兼容、软键盘、小屏布局 |
| D2 | 主流手机 | 390×844dp | 12/13（API 31/33） | 主流程、媒体、深色 |
| D3 | 大屏手机 | 412×915dp | 15（API 35） | targetSdk 行为、edge-to-edge、字体缩放 |
| D4 | 平板/折叠屏展开 | 1280×800dp（宽度 ≥ 840dp） | 13/14 | 宽屏双栏、旋转、媒体覆盖 |
| D5 | 两台实体设备 | 任意两台 | 至少一个 D2/D3 | 双端实时、好友码、房间、媒体互通 |

所有设备至少覆盖：浅色、深色、跟随系统、字体 1.0 与 2.0；网络在线/飞行模式/弱网；竖屏与横屏（D4 必须横竖都测）。测试构建记录 `source-commit`、`versionName`、`versionCode` 与 APK SHA-256。

### 3.2 手工用例表

#### A. 启动与登录

| ID | 场景 | 步骤 | 预期 | 门槛 |
| --- | --- | --- | --- | --- |
| A1 | 首次冷启动 | 清除应用数据后冷启动 | 启动恢复页不闪退；进入欢迎页；无旧数据时创建 lobby；迁移状态正常 | Alpha |
| A2 | 已登录冷启动 | 登录后杀进程/重启应用 | 直接进入首页；昵称/头像/会话/好友/草稿/Outbox 恢复；不重复请求昵称 | Alpha |
| A3 | 离线冷启动 | 登录后开飞行模式，杀进程再启动 | 保留本地登录态，显示缓存会话与离线横幅；不崩溃、不反复弹错；恢复网络后可用 | Beta |
| A4 | 会话过期/自动续期 | 使 cookie 失效（清 cookie 或等待/模拟 401）后冷启动；运行期触发 401 | 冷启动自动用保存昵称续期一次并进入；运行期 401 回欢迎页并提示“会话已过期”，本地会话/好友/草稿保留，旧 Outbox 不自动用新身份重发 | Beta |
| A5 | 切换身份 | 我的→切换身份→确认；用新昵称登录 | 回欢迎页预填旧昵称；新身份登录成功；本地会话/好友保留；旧消息不误显示为“我的”；旧 Outbox 不发送 | Beta |
| A6 | 登录校验/错误 | 空昵称、33 字符、全角/零宽字符、连续点击进入；断网登录 | 就地错误/按钮禁用；规范化与后端一致；断网显示可重试错误且不清空输入 | Alpha |
| A7 | 显式退出冷启动 | 我的→切换身份；杀进程/重启应用；再手动输入昵称登录 | 退出后 `explicit_sign_out=true`；冷启动直接欢迎页预填昵称，不自动建会话、不自动进首页；手动登录成功后才清除标志并进首页 | Beta |

#### B. 好友码与房间

| ID | 场景 | 步骤 | 预期 | 门槛 |
| --- | --- | --- | --- | --- |
| B1 | 我的好友码 | 联系人→我的好友码；关闭再开；并发连点入口；杀进程再开 | 只创建一个“<昵称> 的好友房”；每次返回同一 QLF1 文本；房间列表不重复；复制/系统分享可用 | Alpha |
| B2 | 添加好友 | 从剪贴板粘贴含前后文字的 QLF1；手动粘贴；非法码；重复添加；设置备注；删除好友 | 合法码加入并出现在联系人与会话列表；重复不产生重复行；备注更新展示名；删除只删本机记录；非法码提示“好友码无效” | Alpha |
| B3 | 建房 | 新建→创建私人房间：空名称、口令 <8、正常名称+8 位口令 | 就地校验；成功后进入聊天并出现在会话列表；房号可复制；同名房允许 | Alpha |
| B4 | 加房/深链 | 通过房号加入：错误口令、正确口令；未登录点 `https://chat.lyrnox.com/?room=ID`；已登录点深链；取消深链 | 错误口令就地提示；正确加入并打开聊天；未登录先登录再弹预填房号对话框；取消不加入；非法 room 参数忽略 | Beta |
| B5 | 403 自动续期 | 私房授权过期（模拟/等待）后发送消息、拉历史、上传、重连 | 自动用本地口令 rejoin 一次并继续；并发操作只 rejoin 一次；口令错误进入“需要房间口令”且草稿保留 | Beta |
| B6 | 限流/服务错误 | 快速连续建房/搜索/发消息触发 429；模拟 5xx | 显示“操作过于频繁/服务暂时不可用”并可重试；不紧循环、不丢草稿 | Beta |
| B7 | 删除会话保护好友 | 在聊天 Tab 长按好友会话→删除会话；切到联系人；点击该好友；再测试删除好友 | 删除会话后会话从聊天列表消失且本地消息缓存清空，但好友仍在联系人、口令/备注保留；点击好友可重建会话并从服务端恢复历史；只有“删除好友”才同时移除联系人与会话；服务端房间不删 | Beta |

#### C. 消息与媒体

| ID | 场景 | 步骤 | 预期 | 门槛 |
| --- | --- | --- | --- | --- |
| C1 | 双端实时文字 | D5 两台设备进同一房间；交替发送；一端断网重连 | 两端实时显示且顺序正确；WS+HTTP 同消息不重复；重连补拉不漏消息；输入中提示 3 秒消失；在线人数正确 | Alpha（单机可测部分）/Beta（双端） |
| C2 | 文本边界/分页 | 发送 1 字、4000 字、空白；预置 120+ 条消息后滚动加载更早；断网加载 | 空白不发送；4000 字成功、4001 被本地拦截；分页每次 50 条不重叠、不跳动；断网不伪造游标并提示 | Beta |
| C3 | 图片 | 相册选图发送；对端查看；点击全屏；双指缩放/双击/拖动；返回；保存；清理缓存后再看 | 发送/接收正常；全屏可缩放且返回保留滚动位置；保存到 `Downloads/Qingliao`（API 29+）或应用外部下载目录（26–28）；清理缓存后重新下载 | Beta |
| C4 | 语音 | 首次请求麦克风：拒绝后重试；允许后录 1 秒/60 秒；对端播放；离开页面 | 拒绝仍可文字聊天；过短提示并删除；60 秒自动停止；播放/暂停正常、同时只播一条、离开释放；不自动播放 | Beta |
| C5 | 文件/视频/超限 | 发送普通文件、MP4 视频；尝试 >50MiB 文件、>10MiB 图片/语音、>100MiB 视频（或夹具）；上传中断/取消/过期 | 文件显示名称与大小并可保存；视频可播放/暂停/错误提示；超限本地拦截或服务端 413 映射提示；取消清理临时文件；过期可重新选择 | Beta |
| C6 | 搜索/删除/成员 | 聊天内搜索关键词并跳转；删除自己消息；尝试删除他人消息；成员列表；长按复制/打开链接 | 搜索结果显示片段并可定位（不在已加载范围时提示）；删除自己成功且对端同步“消息已删除”；他人消息无删除入口/403 正确提示；成员列表与在线人数一致 | Beta |
| C7 | 媒体失败/损坏 | 上传损坏图片/伪造 MIME；断网下载；保存失败 | 显示加载失败/重试，不崩溃；损坏文件按失败处理；不把大文件整块读入导致 OOM | Beta |
| C8 | 上传取消/幂等/预算 | 上传大文件中取消；confirm 与 cancel 竞态（测试代理让 confirm 先成功）；重复点击发送；尝试超限文件/占满 Outbox 预算 | 取消后不产生消息；若 cancel 返回 message 则按已发送保留且只一条；重试不重复消息；超限/空间不足本地拒绝并提示；同时仅一个上传任务 | RC |

#### D. 断网、恢复与生命周期

| ID | 场景 | 步骤 | 预期 | 门槛 |
| --- | --- | --- | --- | --- |
| D1 | 断网发送与恢复 | 聊天中断网→发送文本/附件→恢复网络；对端同时发消息 | 断网时乐观气泡显示“等待网络/发送中”；恢复后自动重连+resync+续发；每条只发一次；对端消息补齐且排序正确 | Beta |
| D2 | 快速网络切换/退避 | 飞行模式开关 10 次；弱网；观察重连间隔 | 状态在 WaitingForNetwork/Reconnecting/Connected 间正确切换；退避 1/2/4/8/15s + 抖动，不触发 429；无重复 Socket/重复消息 | Beta |
| D3 | 错误态 | 模拟 401/403/404/409/410/413/415/429/500/超时/解析失败 | 按 [ARCHITECTURE.md](ARCHITECTURE.md) §5.3 映射文案与操作；无裸异常/敏感信息；可重试项不丢输入 | Beta |
| D4 | 后台/前台 | 聊天中按 Home 30 秒以上再回来；锁屏解锁；来电/通知打断 | 后台超时断开不弹错；回前台先显示缓存再重连 resync；不重复消息、不丢草稿/Outbox | Beta |
| D5 | 杀进程 | 聊天中（有草稿、待发 Outbox、上传中）退后台后 `adb shell am kill com.lyrnox.qingliao`，从最近任务恢复；再测划掉任务后重开 | 系统回收恢复：当前会话、草稿、Outbox 保留并继续/可重试，不重复发送；划掉任务：回首页，重新进会话草稿/Outbox 仍在；无崩溃 | Beta |
| D6 | 旋转 | 在欢迎页、首页、聊天、媒体查看、对话框、输入法弹出时旋转；宽屏/窄屏切换 | 状态/输入/滚动/媒体查看不丢；不重建重复 Socket；窄屏聊天旋宽屏进入双栏，宽屏聊天旋窄屏进入聊天页；对话框不消失 | Beta |
| D7 | 跨房间异步隔离 | 在房间 A 触发慢历史/发送/上传后立刻切到房间 B；在 A 断网触发慢重连/补偿时切到 B；检查 B 的消息、未读、Outbox、草稿 | A 的迟到回包不写入 B；B 的 UI/未读/消息/Outbox 不被污染；旧 Socket 不再回调；切回 A 后数据仍正确 | RC |
| D8 | 长断线补偿/删除回放 | 聊天 A 断网；另一设备发送 130+ 条并删除一条旧消息；恢复网络；观察重连补偿与顶部提示 | 自动逐页补齐 >50 条到锚点，删除消息变“消息已删除”；顺序正确无重复；若超过 20 页/1000 条显示“有更早消息尚未同步”并可继续加载；不静默丢消息 | RC |
| D9 | WS 403/4003 恢复与退避 | 私房授权过期/模拟握手 403/关闭 4003；观察重连间隔；连续触发授权失效 | 单飞 rejoin 后按退避（≥1s，2/4/8/15s）重连，不紧循环；连续自动 rejoin 达 3 次/60 秒进入“需要房间口令”并停止自动重连；口令错误不无限重试；401 回欢迎页 | RC |

#### E. 主题、宽屏与可访问性

| ID | 场景 | 步骤 | 预期 | 门槛 |
| --- | --- | --- | --- | --- |
| E1 | 主题 | 跟随系统切换系统深浅；手动浅色/深色；杀进程重开 | 立即生效并持久化；系统栏图标对比正确；所有页面/对话框/错误横幅可读；无硬编码颜色破坏深色 | Beta |
| E2 | 宽屏双栏 | D4 横屏/竖屏：三 Tab 切换；选择会话；切会话；未选会话；媒体查看；返回 | ≥840dp 显示 NavigationRail + 列表（320–380dp）+ 右栏；未选显示占位；切换 Tab 不关右栏聊天；媒体覆盖全窗；无横向溢出/拉伸气泡 | Beta |
| E3 | 字体缩放/TalkBack | 系统字体 200%；开启 TalkBack 走完登录→首页→聊天→媒体→设置 | 关键按钮不截断/不重叠；图标按钮有可读标签；装饰 Emoji 不重复朗读；对话框焦点合理；错误可被读出 | RC |
| E4 | 小屏/键盘 | D1 360×640 打开输入法；聊天滚动；对话框 | 输入区不被键盘遮挡；消息可见；对话框可滚动；无横向溢出 | Beta |
| E5 | 本地凭据/备份防线 | 用测试构建检查 `shared_prefs/qingliao_auth.xml`、`qingliao_app.xml` 与数据库文件；`adb backup`/系统备份检查；`aapt dump xmltree` 检查 Manifest | 无明文 cookie、房间口令、好友码；`cookie_enc`/`passwordCipher` 可正常解密使用；Manifest `allowBackup=false` 且含 `dataExtractionRules`/`fullBackupContent`；系统备份/设备迁移不含应用数据 | RC |

#### F. 迁移、性能与稳定性

| ID | 场景 | 步骤 | 预期 | 门槛 |
| --- | --- | --- | --- | --- |
| F1 | 1.3.3 升级 | 在 D2 安装 1.3.3，创建好友/房间/未读/归档/主题/好友码/草稿外的数据；覆盖安装 2.0.0（同签名）；启动 | 会话/好友/备注/置顶/免打扰/归档/未读/口令/好友码/主题/昵称/身份迁移正确；lobby 存在；旧键仍保留；好友房不重复；可正常发消息 | Beta |
| F2 | 迁移失败/重试 | 注入损坏旧 JSON / 模拟 Room 写失败 / 模拟 Room 已提交但 DONE 写失败后重启（测试构建或夹具） | 损坏 JSON：`DEGRADED` 可正常用空数据并保留加密备份/可重试；Room 写失败：阻断启动页+重试，不丢旧 JSON；DONE 写失败重跑幂等、不重复数据、**不清空已存在的新数据**；重试迁移先 Room 事务后 DONE | RC |
| F3 | 回滚 | 2.0.0 使用一段时间后卸载/降级回 1.3.3（保留数据） | 1.3.3 能读取旧 `qingliao_conversations`（升级前状态）不崩溃；记录 2.0 新消息/草稿/Outbox 在 1.3.3 不可见 | RC |
| F4 | 长历史/缓存 | 单房间 500+ 消息滚动/搜索/跳转；缓存 256MiB 上限/清理；低内存设备 | 滚动流畅无明显卡顿/OOM；图片按需加载；缓存超限淘汰；清理后大小归零且不影响 Outbox | RC |
| F5 | 稳定性 | 前台聊天 + 网络切换/切后台/旋转循环 2 小时；检查 logcat | 无崩溃/ANR；无重复 Socket/重连风暴；无敏感信息日志；内存无持续增长 | RC |

---

## 4. 验收执行规则

- 每个用例记录：设备代号、Android 版本、构建 `versionName/versionCode`、commit、网络环境、结果（Pass/Fail/Blocked/N/A）、证据链接/文件。
- 失败必须建缺陷并关联用例；修复后重跑**该用例及受影响用例**。
- 未执行/环境不具备写 `Blocked` 或 `N/A`，不得写 `Pass`。
- 双端用例必须由两台实体设备执行；本地桩/Mock 仅证明客户端状态机，不替代真机。
- 涉及限流/2 小时授权过期的用例允许用测试构建缩短 TTL 或 Mock 代理，但必须在证据中标注“测试构建/模拟”，并至少有一条真实网络链路验证。
- 截图/录屏包含昵称、房号、口令、好友码、消息内容时，作为内部证据保存，不直接贴到公开 issue/Release；外发前脱敏。

---

## 5. Alpha / Beta / RC / 正式版验收门槛

### 5.1 版本命名

- 基线：`versionCode 61`，`versionName 1.3.3`。
- 2.0 预发布：`2.0.0-alpha.N`、`2.0.0-beta.N`、`2.0.0-rc.N`；`versionCode` 从 `62` 起每次发布递增，正式版 `2.0.0` 的 `versionCode` 必须大于所有预发布包。
- 版本号由 T12 在发布门禁阶段修改；T2–T11 开发期间保持基线版本，避免冲突。

### 5.2 门槛表

| 阶段 | 进入条件 | 必须通过 | 退出标准/允许范围 | 禁止 |
| --- | --- | --- | --- | --- |
| **Alpha** | T2–T10 新架构代码合入，`assembleDebug` 成功；T11 至少完成 FriendCode、迁移、网络契约、状态机单元测试 | L1 全部通过；L3 通过；真机 A1/A2/A6、B1/B2/B3、C1 单机/双端文字、D6 基础旋转、E1 基础深色 | 内部开发/测试；允许已知 P1/P2 以列表记录；允许缺媒体/设置部分功能（但不得崩溃/丢数据） | 不得对外分发；不得宣称 2.0 完成；不得跳过迁移测试 |
| **Beta** | T2–T10 功能完成（含媒体、设置、宽屏、可访问性基础）；T11 自动化与仪器测试齐备；旧代码切换完成 | L1/L2/L3 全绿；真机 A1–A6、B1–B6、C1–C7、D1–D6、E1/E2/E4、F1/F4 在至少 2 台实体设备 + 2 个 API 版本通过；双端 D5 实时/媒体通过；1.3.3 升级迁移 F1 通过；无 P0、无未处理 P1 | 外部测试者试用；允许已记录的 P2 与不影响主流程的 P1 修复计划（需负责人签字）；不得有数据丢失/重复发送/401 死循环 | 不得带 P0；不得用模拟器替代双端真机；不得改后端规避问题 |
| **RC** | Beta 退出；代码冻结（仅 blocker 修复）；完整文档/发布说明草稿；版本号进入 `2.0.0-rc.N` | 完整真机矩阵 A–F（含 E3 TalkBack/大字体、F2/F3/F5）在 ≥3 台设备（含 D4 宽屏、D1 或 D2、D3）通过；双端全流程；迁移/回滚/杀进程/断网/旋转/深色/宽屏全通过；L1/L2/L3 全绿；`lintDebug` 无 error；24 小时或 2 小时循环稳定性通过；无 P0/P1 | 候选发布；仅允许修复 blocker 后重新跑受影响用例并重新打 RC；发布证据归档 | 不得新增功能；不得在未重跑回归的情况下改代码；不得带未验证的迁移路径 |
| **正式版 2.0.0** | RC 通过且无代码变更（或变更已重跑受影响用例+回归）；版本 `2.0.0`、`versionCode > 预发布`；产物 SHA-256/清单/源码 commit 归档 | 从 1.3.3 覆盖安装升级通过；全量核心用例回归；后端零改动检查通过；包名/权限/版本检查通过；README/Android README/已知问题/回滚说明完整；无 P0/P1 | 可发布；P2 已记录并有规避/后续计划；发布说明明确非目标（无通话/服务端好友/同步/E2EE/推送）与匿名非加密边界；签名策略按仓库现有发布配置如实标注（若仍为 debug 签名测试包，必须明确标注，不得宣称应用商店正式签名包） | 不得在无 RC 证据时直接发布；不得隐藏已知数据迁移限制；不得回写旧 SharedPreferences 冒充双向兼容 |

### 5.3 缺陷分级与阻断

| 级别 | 定义 | 示例 | 门槛处理 |
| --- | --- | --- | --- |
| P0 | 崩溃/ANR/数据丢失/安全问题/无法启动/无法登录/消息重复或丢失导致不可用 | 迁移覆盖旧数据；401 死循环；崩溃循环 | 任意阶段阻断，立即修复并回归 |
| P1 | 核心功能不可用或严重错误 | 发送失败不重试且丢内容；403 不续期；好友码重复建房；宽屏/深色主流程不可用；媒体 OOM | Alpha 可记录，Beta/RC/正式版阻断 |
| P2 | 非核心缺陷/体验问题/边缘文案/轻微视觉问题 | 极端字号下次要文案截断；低频错误文案不统一 | 可带病发布，但需记录、评估和排期 |
| P3 | 建议/优化 | 动效微调 | 不阻断 |

### 5.4 发布证据包（T12 归档）

- 源码 commit、分支、构建时间、Gradle/AGP/Kotlin 版本。
- `versionName`、`versionCode`、APK SHA-256、`aapt dump badging` 输出、签名说明。
- L1/L2/L3 命令输出摘要；真机矩阵结果表（用例 ID → Pass/Fail/Blocked → 证据路径）。
- 1.3.3→2.0.0 升级与回滚记录；已知问题列表（P2/P3）；后端零改动 diff 输出。
- 发布说明：新功能、非目标、边界、数据迁移/回滚限制、验证环境。

---

## 6. 签署模板

```text
版本：2.0.0-<阶段>
commit：
versionCode / versionName：
APK SHA-256：
设备矩阵：D1 / D2 / D3 / D4 / D5（实际型号与 Android 版本）
自动化：testDebugUnitTest __/__；connectedDebugAndroidTest __/__；lintDebug __；assembleDebug __
手工用例：Pass __；Fail __；Blocked __；N/A __
未关闭缺陷：P0 __；P1 __；P2 __（附列表）
后端零改动检查：通过 / 失败
迁移升级/回滚：通过 / 失败 / 未执行
结论：通过 / 不通过（阻断项：）
签署人：T11 QA / T12 集成 / 发布负责人
日期：
```
