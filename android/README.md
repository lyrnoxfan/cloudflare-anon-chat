# 轻聊 Android 0.5.0

轻聊的原生 Android 客户端，直接调用仓库中的 Cloudflare 聊天服务；不是 WebView 包壳。此版在当前网页移动端尺寸基线下对齐原生聊天页的顶栏、消息内边距、气泡行距与输入区留白；并保留文件/音频保存的系统选择器生命周期、媒体焦点、过期权限回调保护和中断清理；提供 Activity、本地真实服务和双原生 SFU 的集中验收流程，保留 Android 原生导航、输入、媒体权限和系统文件流。它不声称与网页逐像素一致，完整对照和未验收项见 [G29 parity / validation](G29-PARITY.md)。

## 0.5.0 新界面与功能
## 0.5.0 整改

- 修复聊天页返回时的 NetworkOnMainThreadException 闪退（ChatNet.close 主线程 evictAll）
- 「我的好友码」稳定复用：只创建一次，历史重复的好友房自动清理
- 历史消息只回填预览不累计未读；消息 ID 去重
- 会话列表：搜索、全部/未读/房间筛选、置顶、归档、免打扰、删除
- 好友通讯录：搜索、备注、置顶、免打扰、删除
- 我的：统计、全部标已读、归档恢复、清理本地会话
- 统一 UiKit 暖色/夜间色板、彩色头像、徽标与分隔线列表


- 首页改为 Telegram 式三 Tab（聊天 / 联系人 / 我的）：**聊天**是会话列表，公共大厅置顶，好友与最近私房按时间排序，带最近消息摘要、时间与未读徽标；**联系人**是好友通讯录；**我的**展示昵称、`ID #xxxxxxxx`、修改昵称与我的好友码。
- 好友通讯录：好友列表（头像 + 备注名 + 副标题「好友」），点击进会话，长按可设置备注或删除好友；顶部有「添加好友」「我的好友码」入口。
- 好友码：`QLF1.` 开头的分享文本，粘贴即可加好友；「我的好友码」会创建好友房（随机 16 位口令）并生成自己的好友码，可选中复制。
- 好友会话底层是普通私人房间：口令授权 2 小时过期，客户端保存口令并自动续期；好友是本机通讯录记录，换设备要重新加。以上均由客户端本地实现（`ConversationStore` / `FriendCode` / `HomeFragment`），不改服务端接口。完整说明见 [好友使用说明](../docs/FRIENDS.md)。

## 架构

- 单 `MainActivity`；`ChatFragment` 以 Java 动态创建 Android View，无 XML layout。`MessageBubbleView` 在 Canvas 绘制气泡；文本/辅助功能使用原生 View。
- C++17 Engine/JNI 处理消息协议 JSON、身份与会话状态、消息索引/去重/稳定排序、删除墓碑、成员状态、输入/上传限制、退避重连、原生文本发送请求及响应校验。Java/OkHttp 负责 TLS、Cookie、WebSocket、异步 I/O、系统选择器和平台权限。C++ 并不实现 TLS、Android 权限或 WebRTC 媒体编解码。
- WebRTC SDK 用于本机媒体采集与远端媒体轨显示；C++ 校验信令契约。服务端接受信令不代表 ICE 或音视频已连通。
- 匿名 Cookie 以 Android Keystore AES-GCM 加密保存，系统备份关闭。消息仅留在内存并从服务端取回；媒体临时缓存位于应用私有目录，不是端到端加密存储。

## 原生端目前实现

- 昵称创建/修改、公共大厅、私房创建、按房号和口令加入、房间链接、在线成员、WebSocket 文本收发和历史分页。
- 消息分组/日期分隔、引用回复、复制/删除自己的消息、表情、未读跳转、加载更早消息。
- 图片上传、消息内缩略图/全屏预览；录音和音频进度播放；视频消息内播放及全屏播放；普通文件保存。下载走服务端授权路径，限制缓存大小并在播放器停止、切房或离开页面时清理临时视频。
- 原生语音/视频呼叫、接听控件、摄像头/麦克风采集以及远端视频视图已实现代码路径，但是否能在设备和当前服务上完整工作，仍以 G29 逐项验收说明为准。
- 页面依据 Android 系统深浅色模式使用对应的网页色板；用户仍可使用原生抽屉及布局，不是网页 DOM 的像素级复制。

服务端仍是唯一授权来源：私房口令不写入持久存储；客户端限制不替代服务端校验；不能删除他人消息。上传前会确认目标房间。应用默认连接 `https://chat.lyrnox.com`；不会关联网页匿名身份，两边使用各自的匿名 Cookie。

## 安装与兼容

- Android 8.0 / API 26 及以上；compile/target SDK 35。
- APK 包含 `arm64-v8a` 与 `x86_64`，不含 32 位 ABI。
- Debug-key 测试签名包，可侧载；不是 Play 发布包。不能把 debug key 当正式签名。
- 语音录制/通话需要麦克风权限；视频通话需摄像头权限。拒绝权限不影响文字聊天。文件选择与保存用系统 Storage Access Framework，不请求全盘存储权限。

## 构建与测试命令

依赖 JDK 17、Android SDK platform/build-tools 35、NDK 27.2.12479018、CMake 3.22.1；首次联网解析 Gradle、OkHttp 与 WebRTC SDK 依赖。

```sh
cd android
# 设置 ANDROID_HOME；按需创建不提交的 local.properties
./gradlew assembleDebug assembleQa assembleQaAndroidTest lintDebug lintQa
```

宿主 C++ 测试：

```sh
cmake -S app/src/main/cpp -B .native-tests \
  -DCMAKE_CXX_FLAGS='-Wall -Wextra -Werror -fsanitize=address,undefined -fno-omit-frame-pointer'
cmake --build .native-tests
ctest --test-dir .native-tests --output-on-failure
```

默认 Android JNI instrumentation 不联网。若启用真实服务集成测试，需明确传 `-e network true`；它会在测试服务写入独立身份、房间和消息，不能用于生产环境。测试范围、证据和限制见 G29 文档。

## 边界

- 媒体解码依设备支持；编码不支持时可保存源文件。Android 端先安全取得授权媒体再在本机解码，尚未验证与网页浏览器的视频播放在流式/弱网/编码边界上的等价性。
- 无后台推送、离线数据库或离线发送队列；应用离开前台后断开实时连接，返回时补取历史。
- 没有 32 位 ABI。公开视频素材许可仍须在公开分发前核实，见 [THIRD_PARTY.md](THIRD_PARTY.md)。

## 0.2.8 集中验收入口

- GitHub Actions `android.yml`：构建正常 Debug、回环 QA 和 instrumentation APK，运行 lint、C++ sanitizer、真实 Android 10（API 29）Activity/媒体/主题检查，再用原生客户端连接本地真实 Worker/D1/R2/DO。
- `android-sfu.yml`：仅手动触发，使用 `-PqaSfu` 将隔离 QA 包连接已经授权的 `blue-room-test`；两个新模拟端检查音频 RTP、解码视频、静音/摄像头状态；peer 经真实 Activity 的 View 加入并验证 Home 清理与不自动恢复。不是物理手机或主观音质验收。
- 默认 `.qa` 包只连接 `127.0.0.1:8000`，不是正常安装使用的包。正常使用选择 Debug APK；两者都是测试签名，不是 Release。
- 工作流存在不代表测试通过。确切冻结提交、运行号、截图及限制以随交付的 `ACCEPTANCE-0.2.9-<commit>.md` 为准。`VALIDATION.md` 和对照表保留了旧版历史，不能把旧版检查计入新版。
