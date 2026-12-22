# 轻聊 Qingliao

[![Android](https://img.shields.io/badge/Android-2.0.0-3DDC84?logo=android&logoColor=white)](android/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)](android/)
[![Cloudflare Workers](https://img.shields.io/badge/Cloudflare-Workers-F38020?logo=cloudflare&logoColor=white)](src/)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

轻聊是一个**无需注册即可开聊、也可以注册账号长期使用**的即时通讯应用：前端包含 Android 原生客户端与移动端优先的网页版，后端运行在 Cloudflare Workers + D1 + R2 + Realtime SFU 上。

> 匿名不等于端到端加密：服务端会处理并保存聊天内容与媒体。昵称可以重复，不能靠昵称确认对方身份；重要信息请通过可信渠道确认。

## 下载安装

| 平台 | 获取方式 |
| --- | --- |
| Android | [Releases · android-v2.0.6](https://github.com/lyrnoxfan/cloudflare-anon-chat/releases/tag/android-v2.0.6)（2.0 正式版，release 签名包） |
| Web | 直接访问 [chat.lyrnox.com](https://chat.lyrnox.com/) |

Android 安装包同时附带 `apk-manifest.txt`、`signature.txt`、`SHA256SUMS.txt` 与 `source-commit.txt`，可用于校验版本、签名和源码来源。

## 功能特性

### 账号与身份

- **账号密码**：支持注册、登录、修改密码；账号数据保存在服务端 D1，密码使用 PBKDF2-SHA256 加盐哈希存储。
- **匿名昵称**：不注册也能直接输入昵称进入，昵称可重复。
- **会话保持**：登录后绑定服务端会话，换设备登录仍可找回账号下的好友房与房间权限；退出登录会清除本机凭据。

### 聊天

- 公共大厅与口令保护的私人房间，房间成员上限 8 人。
- 文字消息（单条 4000 字符）、图片、语音、视频与文件。
- **自定义房间号**：创建房间时可指定 3–24 位字母、数字或连字符的房号；全局唯一，重复会返回明确提示。
- 消息发送采用本地 Outbox：先乐观显示，再自动重试、取消或重发；支持离线草稿与未读分隔。
- 历史消息分页、房间内搜索与跳转高亮、消息删除、在线成员与「正在输入」。
- 未读计数、会话置顶/静音/归档、全部已读、清空本地房间。

### 好友

- **好友码**：`QLF1.` 开头，内含好友房号与口令；服务端按账号/会话复用同一个好友房，重复点击不会重复建房。
- 粘贴好友码即可添加；支持好友备注、好友资料与好友会话。
- 服务器返回好友码时同时下发可恢复的会话授权，好友码丢失也可重新获取。

### 媒体与通话

- **图片**：聊天内直接显示缩略图，点击进入全屏查看、缩放、保存与分享。
- **语音**：聊天内直接录音（AAC/M4A，最长 60 秒）并发送；语音消息在气泡内显示波形进度，点击即可播放/暂停，不再跳转全屏页面。
- **视频与文件**：视频内嵌播放；文件显示大小与类型，支持下载到系统下载目录。
- **音视频通话**：基于 WebRTC 与 Cloudflare Realtime SFU，支持语音/视频通话、接听/拒绝邀请、静音、开关摄像头、本地小窗与远端画面。需要服务端配置 `SFU_APP_ID` / `SFU_APP_SECRET`。

### 外观与体验

- 浅色 / 深色 / 跟随系统主题，青绿主色与统一的头像色板。
- 自定义头像（相册选择、恢复默认），首页顶栏与「我的」页同步显示。
- 聊天气泡分组、渐变气泡、淡纹聊天壁纸、日期/未读分隔、附件类型选择菜单。
- 消息列表映射缓存、批量数据库写入与图片采样解码，减少输入、加载和滚动卡顿。

### 网页版

- 与 Android 共用同一套匿名会话、账号、房间、消息、上传与通话接口。
- 支持文字、图片、语音、视频、文件、消息搜索、成员列表、深链加入房间。
- 屏幕共享与大文件直传（P2P 优先，可选中继）见 [实时协作说明](docs/LIVE-TOOLS.md)。

## 架构

```
┌──────────────────────┐      ┌──────────────────────┐
│  Android (Kotlin)    │      │  Web (public/)       │
│  Compose + Room      │      │  Vanilla JS + CSS    │
│  OkHttp + WebRTC     │      │  WebRTC / MediaRec.  │
└──────────┬───────────┘      └──────────┬───────────┘
           │ HTTPS / WSS                  │ HTTPS / WSS
           └──────────────┬───────────────┘
                          ▼
              ┌───────────────────────┐
              │  Cloudflare Worker    │
              │  src/index.ts         │
              │  /api/* 路由与鉴权     │
              └──────┬────────┬───────┘
        ┌────────────┘        └─────────────┐
        ▼                                 ▼
┌───────────────┐               ┌────────────────────┐
│ D1 (SQLite)   │               │ Durable Objects    │
│ 账号/房间/消息 │               │ ChatRoom / Guard   │
│ 上传/通话记录  │               │ 实时广播/限流      │
└───────────────┘               └────────────────────┘
        │
        ▼
┌───────────────┐      ┌─────────────────────────────┐
│ R2 私有存储    │      │ Cloudflare Realtime SFU     │
│ 聊天图片/语音等 │      │ 音视频通话（WebRTC）          │
└───────────────┘      └─────────────────────────────┘
```

### 技术栈

| 层 | 技术 |
| --- | --- |
| Android | Kotlin 2.0.21、Jetpack Compose（BOM 2024.12.01）、Material 3、Navigation 风格单 Activity、ViewModel、Room 2.6.1、KSP、OkHttp 4.12、Media3 1.5.1、WorkManager 2.10、Google WebRTC SDK |
| 后端 | TypeScript、Cloudflare Workers、D1、R2、Durable Objects、Realtime SFU / TURN |
| 测试 | JUnit、Robolectric、MockWebServer、Turbine、Compose UI Test、Node 内置测试运行器、Playwright |
| 工具 | Gradle 8.9、pnpm 10.32.1、wrangler 4.153.0 |

## 目录结构

```
.
├── android/                    # Android 原生客户端
│   ├── app/src/main/java/com/lyrnox/qingliao/
│   │   ├── core/               # 网络、存储、安全、主题、UI 基础组件
│   │   ├── data/               # Repository 与领域模型（Chat/Auth/Media/Account）
│   │   ├── feature/            # 功能模块（auth/chat/contacts/home/media/call/settings）
│   │   ├── ui/                 # 2.0 AppShell、导航、路由适配
│   │   ├── MainActivity.kt
│   │   └── QingliaoApplication.kt
│   ├── app/src/test/           # JVM / Robolectric / Compose 单元测试
│   └── app/src/androidTest/    # 设备测试
├── src/                        # Cloudflare Worker 后端
│   ├── index.ts                # HTTP 入口、鉴权、账号、房间、好友码
│   ├── room.ts                 # ChatRoom Durable Object（消息/上传/通话信令）
│   ├── sfu.ts                  # Realtime SFU 通话服务
│   ├── live.ts                 # 大文件/屏幕共享信令
│   ├── search.ts / shared.ts   # 搜索与公共工具
├── public/                     # 网页版静态资源
├── migrations/                 # D1 迁移 SQL
├── tests/                      # 后端测试
├── docs/                       # 架构、数据契约、好友/实时协作说明
├── artifacts/qa-2.0/           # Android 2.0 验收材料
├── wrangler.jsonc              # Worker 部署配置模板
└── package.json
```

## 快速开始

### 环境要求

- Node.js 22+
- pnpm 10.32.1
- JDK 17（Android 构建）
- Android SDK Platform 35 / Build-Tools 35.0.0

### 启动后端与网页

```bash
corepack enable
corepack prepare pnpm@10.32.1 --activate
pnpm install --frozen-lockfile
cp .dev.vars.example .dev.vars
# 编辑 .dev.vars：将 APP_SECRET 换成至少 32 位随机值
pnpm db:local
pnpm dev
```

打开 `http://localhost:8787`。本地示例设置 `DEV_LOCAL=true`；生产环境必须使用 HTTPS。

### 构建 Android

```bash
cd android
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleDebug
```

产物位于 `android/app/build/outputs/apk/debug/app-debug.apk`。

常用检查命令：

```bash
./gradlew :app:compileDebugKotlin
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

Release 签名需要配置 `QINGLIAO_RELEASE_*` 环境变量（见 `android/app/build.gradle.kts`）；未配置时只生成 debug 包。

## 配置

### 服务端环境变量

| 变量 | 说明 |
| --- | --- |
| `APP_SECRET` | 至少 32 位随机串，用于会话签名/能力令牌 |
| `SFU_APP_ID` / `SFU_APP_SECRET` | Cloudflare Realtime SFU 应用凭据（音视频通话） |
| `TURN_KEY_ID` / `TURN_API_TOKEN` | 可选，TURN 凭证；未配置时使用 Cloudflare STUN |
| `R2_ACCOUNT_ID` / `R2_ACCESS_KEY_ID` / `R2_SECRET_ACCESS_KEY` | 可选，S3 兼容直传 R2；未配置时走 Worker 代理上传 |
| `R2_BUCKET` | R2 存储桶名称 |
| `DEV_LOCAL` | 仅本地开发设置为 `true` |
| `SFU_DIAGNOSTICS` | 是否返回详细 SFU 诊断信息 |
| `LIVE_RELAY_ENABLED` | 是否启用大文件/屏幕共享服务器中继 |

### D1 迁移

```bash
pnpm exec wrangler d1 migrations apply chat --remote
```

现有迁移：

- `0001_initial.sql`：房间、匿名会话、消息、上传、通话与限流表
- `0002_accounts_friend_custom.sql`：账号表、会话/房间归属字段、好友码与自定义房间号支持

### 部署到 Cloudflare

1. 创建 D1 数据库与私有 R2 桶，把真实 `database_id` 写入 `wrangler.jsonc`（或自己的部署配置）。
2. 配置密钥：

```bash
pnpm exec wrangler secret put APP_SECRET
pnpm exec wrangler secret put SFU_APP_ID
pnpm exec wrangler secret put SFU_APP_SECRET
```

3. 应用远程迁移并部署：

```bash
pnpm exec wrangler d1 migrations apply chat --remote
pnpm check
pnpm exec wrangler deploy
```

4. 把自定义域名路由到 Worker（当前生产配置见 `wrangler.test.jsonc` 示例）。

## API 摘要

所有 `/api/*` 请求除 GET 外都需要 `Origin` 头，并使用 `chat` HttpOnly Cookie 会话。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `POST` | `/api/session` | 匿名登录/更新昵称 |
| `GET` | `/api/session` | 当前会话、账号信息与能力限制 |
| `POST` | `/api/auth/register` | 注册账号（可绑定当前会话） |
| `POST` | `/api/auth/login` | 账号密码登录 |
| `POST` | `/api/auth/password` | 修改密码 |
| `POST` | `/api/rooms` | 创建私人房间，支持可选 `roomId` 自定义房号 |
| `POST` | `/api/friend-code` | 获取/复用当前账号或会话的好友码 |
| `POST` | `/api/r/{room}/join` | 凭口令加入房间 |
| `GET` | `/api/r/{room}/state` | 房间状态与成员 |
| `POST` | `/api/r/{room}/send` | 发送文字消息 |
| `POST` | `/api/r/{room}/upload` | 申请上传附件 |
| `POST` | `/api/r/{room}/confirm-upload/{id}` | 确认上传并生成消息 |
| `GET` | `/api/r/{room}/download/{id}` | 获取带临时票据的下载地址 |
| `POST` | `/api/r/{room}/call-*` | 通话信令（start/join/publish/subscribe/answer/leave 等） |

更多字段与错误语义见 [docs/2.0/DATA-CONTRACT.md](docs/2.0/DATA-CONTRACT.md)。

## 安全与隐私

- 密码只保存 PBKDF2-SHA256 加盐哈希，不保存明文；登录失败统一提示，不区分账号不存在或密码错误。
- 账号保存在服务端 D1；客户端只缓存上次登录的用户名用于输入回填。
- 会话 Cookie 为 HttpOnly + SameSite=Strict；Android 端将其保存在 Android Keystore 加密的本地存储中。
- 私人房间需要口令授权；下载媒体需要短期签名票据；上传内容与声明的大小/类型必须一致。
- 聊天内容与媒体由服务端处理和保存，不提供端到端加密承诺。
- 匿名昵称可重复，不能作为身份证明；账号用户名唯一且不区分大小写。

## 测试与验收

- 后端：`pnpm typecheck`、`pnpm test`（部分集成测试依赖本地 workerd，在 ARM/proot 环境可能无法启动）。
- Android：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`。
- 2.0 验收材料与真机检查表位于 [artifacts/qa-2.0/](artifacts/qa-2.0/)。
- 实时协作（屏幕共享/大文件直传）见 [docs/LIVE-TOOLS.md](docs/LIVE-TOOLS.md)。

## 版本与路线

- `2.0.1`：语音播放改用 Media3 ExoPlayer，修复无声/播放失败；账号旧本地数据清理与账号切换入口。
- `2.0.0-alpha3`：服务端账号密码、自定义房间号、服务端好友码复用、聊天气泡与语音波形重做、语音播放修复、消息同步/映射性能优化。
- `2.0.0-alpha2`：2.0 Compose 架构落地后的首轮问题修复（语音、图片、通话、头像、配色）。
- `2.0.0-alpha1`：Room + 加密存储 + Repository 分层的全新客户端。
- `1.3.3`：旧版稳定发布。

后续计划：消息已读回执、群聊管理、语音进度拖动、通话音频路由与更完整的端到端验收。

## 许可证

[MIT](LICENSE)
