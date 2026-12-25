# 轻聊 Qingliao

[![Android](https://img.shields.io/badge/Android-2.0.7-3DDC84?logo=android&logoColor=white)](https://github.com/lyrnoxfan/cloudflare-anon-chat/releases/tag/android-v2.0.7)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)](android/)
[![Cloudflare Workers](https://img.shields.io/badge/Cloudflare-Workers-F38020?logo=cloudflare&logoColor=white)](src/)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

轻聊（Qingliao）是一款支持匿名与账号两种使用方式的即时通讯应用，提供原生 Android 客户端、移动端优先的网页版，以及基于 Cloudflare Workers 的后端服务。

用户无需注册即可输入昵称进入公共大厅或私人房间，也可以注册账号以在设备间保留好友关系与房间权限。项目采用单一仓库维护客户端、服务端与部署配置。

> **说明**：轻聊不提供端到端加密（E2EE）。聊天内容与媒体由服务端处理和保存；昵称可以重复，不能作为身份证明。

## 目录

- [功能特性](#功能特性)
- [界面预览](#界面预览)
- [系统架构](#系统架构)
- [技术栈](#技术栈)
- [目录结构](#目录结构)
- [快速开始](#快速开始)
- [配置](#配置)
- [部署](#部署)
- [API 概览](#api-概览)
- [安全与隐私](#安全与隐私)
- [相关文档](#相关文档)
- [贡献与许可](#贡献与许可)

## 功能特性

### 账号与身份

- 匿名模式：输入昵称即可进入公共大厅或私人房间，无需注册。
- 账号模式：支持注册、登录与修改密码；账号数据保存在服务端 D1，密码使用 PBKDF2-SHA256 加盐哈希存储。
- 会话保持：账号会话与匿名会话均支持跨重启恢复；退出登录会清理本机凭据。

### 房间与消息

- 公共大厅与口令保护的私人房间，单房间最多 8 人。
- 支持文字、图片、语音、视频与普通文件消息。
- 创建房间时可指定 3–24 位字母、数字或连字符的自定义房号。
- 消息发送采用本地 Outbox，支持离线草稿、自动重试、取消与重发。
- 支持历史消息分页、房间内搜索并定位、消息删除、在线成员与「正在输入」提示。
- 支持未读计数、会话置顶、静音、归档、全部已读与本地会话清理。

### 好友

- 好友码以 `QLF1.` 开头，包含好友房号与口令，可通过复制、粘贴或系统分享添加好友。
- 登录账号或同一会话重复获取好友码时复用同一个好友房。
- 支持好友备注、好友资料与独立好友会话。

### 媒体与通话

- 图片：气泡内显示缩略图，支持全屏查看、缩放、保存与分享。
- 语音：应用内录音（AAC/M4A，最长 60 秒）与气泡内播放。
- 视频与文件：视频内嵌播放，文件可保存至系统下载目录。
- 音视频通话：基于 WebRTC 与 Cloudflare Realtime SFU，支持语音/视频通话、接听/拒绝、静音、摄像头开关与远端画面。
- 实时协作：支持屏幕共享与大文件直传，优先 P2P，可按需启用 TURN 中继。

### 客户端

- Android：Kotlin + Jetpack Compose，单 Activity 架构，支持浅色/深色/跟随系统主题、自定义头像与本地 Room 数据库。
- 网页版：原生 HTML/CSS/JavaScript，支持消息、媒体、搜索、成员列表与深链加入房间。切换房间时按房间暂存未发送的文字，刷新或关闭页面后清除。连接中断后自动退避重连并同步历史。
- 两端共用同一套会话、账号、房间、消息、上传与通话接口。

## 界面预览

| 聊天（浅色） | 聊天（深色） | 桌面端 |
| :---: | :---: | :---: |
| ![浅色聊天](docs/screenshots/chat-light.png) | ![深色聊天](docs/screenshots/chat-dark.png) | ![桌面端聊天](docs/screenshots/chat-desktop.png) |

## 系统架构

```text
┌──────────────────────┐      ┌──────────────────────┐
│  Android             │      │  Web (public/)       │
│  Kotlin + Compose    │      │  Vanilla JS + CSS    │
│  Room + OkHttp       │      │  WebRTC / MediaRec.  │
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
└───────┬───────┘               └────────────────────┘
        ▼
┌───────────────┐      ┌─────────────────────────────┐
│ R2 私有存储    │      │ Cloudflare Realtime SFU     │
│ 聊天媒体       │      │ 音视频通话（WebRTC）          │
└───────────────┘      └─────────────────────────────┘
```

| 组件 | 职责 |
| --- | --- |
| Cloudflare Worker | HTTP API、静态资源、会话与权限校验 |
| D1 | 账号、会话、房间、消息、上传与通话记录 |
| R2 | 私有聊天媒体存储，下载使用短期签名票据 |
| Durable Objects | 房间实时连接与广播、原子限流 |
| Realtime SFU | 音视频通话媒体转发 |
| WebRTC DataChannel | 大文件直传与屏幕共享信令通道 |

详细说明见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 技术栈

| 层 | 技术 |
| --- | --- |
| Android | Kotlin 2.0.21、Jetpack Compose（BOM 2024.12.01）、Material 3、Room 2.6.1、KSP、OkHttp 4.12、Media3 1.5.1、WorkManager 2.10、Google WebRTC SDK |
| 后端 | TypeScript、Cloudflare Workers、D1、R2、Durable Objects、Realtime SFU / TURN |
| 网页 | 原生 HTML / CSS / JavaScript、WebRTC |
| 测试 | JUnit、Robolectric、MockWebServer、Turbine、Compose UI Test、Node Test Runner、Playwright |
| 工具 | Gradle 8.9、pnpm 10.32.1、wrangler 4.153.0 |

## 目录结构

```text
.
├── android/                    # Android 原生客户端
│   └── app/src/main/java/com/lyrnox/qingliao/
│       ├── core/               # 网络、存储、安全、主题与基础组件
│       ├── data/               # Repository 与领域模型
│       ├── feature/            # 业务功能模块
│       └── ui/                 # AppShell 与导航
├── src/                        # Cloudflare Worker 后端
│   ├── index.ts                # HTTP 入口、鉴权、账号与房间路由
│   ├── room.ts                 # ChatRoom Durable Object
│   ├── sfu.ts                  # Realtime SFU 通话服务
│   ├── live.ts                 # 屏幕共享与大文件直传信令
│   └── search.ts / shared.ts   # 搜索与公共工具
├── public/                     # 网页版静态资源
├── migrations/                 # D1 数据库迁移
├── tests/                      # 后端与实时链路测试
├── docs/                       # 架构与功能文档
├── wrangler.jsonc              # Worker 配置模板
└── package.json
```

## 快速开始

### 环境要求

- Node.js 22.15+（测试使用 `node:sqlite` 和 `node:module` 的 `registerHooks`）
- pnpm 10.32.1
- JDK 17（仅 Android 构建）
- Android SDK Platform 35 / Build-Tools 35.0.0（仅 Android 构建）

### 启动后端与网页

```bash
corepack enable
corepack prepare pnpm@10.32.1 --activate
pnpm install --frozen-lockfile
cp .dev.vars.example .dev.vars
# 编辑 .dev.vars，将 APP_SECRET 设置为至少 32 位随机字符串
pnpm db:local
pnpm dev
```

启动后访问 `http://localhost:8787`。本地示例配置使用 `DEV_LOCAL=true`，生产环境应使用 HTTPS。

### 构建 Android

```bash
cd android
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleDebug
```

构建产物位于 `android/app/build/outputs/apk/debug/app-debug.apk`。

常用检查命令：

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

发布构建需要配置以下环境变量（详见 `android/app/build.gradle.kts`）：

- `QINGLIAO_RELEASE_STORE_FILE`
- `QINGLIAO_RELEASE_STORE_PASSWORD`
- `QINGLIAO_RELEASE_KEY_ALIAS`
- `QINGLIAO_RELEASE_KEY_PASSWORD`
- `QINGLIAO_RELEASE_CERT_SHA256`

未配置时仅构建 debug 包。

### 运行测试

```bash
# 可分开运行，不需要本地 workerd
pnpm typecheck
pnpm test:unit   # SQLite 内存库、消息与分页、搜索、通话契约、直连路径
pnpm exec playwright install --only-shell chromium
pnpm test:web    # Chromium，模拟 HTTP / WebSocket 时序

# 包含以上测试、本地 Worker 集成测试、JS 语法检查和部署预演
pnpm check

# 实时协作测试（需要 Chromium）
pnpm test:live
```

完整集成测试需先按快速开始配置 `.dev.vars`，并保持 8787 端口空闲。部分 ARM / proot 环境启动 `workerd` 时可能出现内存映射错误，可先分别运行 `test:unit` 和 `test:web`；这两组测试不覆盖真实 D1、R2 或 WebSocket 升级。推送触发的 Worker 部署会先执行类型检查及这两组测试。

## 配置

### 服务端环境变量

| 变量 | 必填 | 说明 |
| --- | --- | --- |
| `APP_SECRET` | 是 | 至少 32 位随机字符串，用于会话签名与能力令牌 |
| `SFU_APP_ID` / `SFU_APP_SECRET` | 通话功能 | Cloudflare Realtime SFU 应用凭据 |
| `TURN_KEY_ID` / `TURN_API_TOKEN` | 否 | Cloudflare Realtime TURN 凭证 |
| `R2_ACCOUNT_ID` / `R2_ACCESS_KEY_ID` / `R2_SECRET_ACCESS_KEY` | 否 | S3 兼容直传 R2 的凭据；未配置时由 Worker 代理上传 |
| `R2_BUCKET` | 是 | R2 存储桶名称 |
| `DEV_LOCAL` | 否 | 仅本地开发设置为 `true` |
| `SFU_DIAGNOSTICS` | 否 | 是否返回详细 SFU 诊断信息 |
| `LIVE_RELAY_ENABLED` | 否 | 是否启用大文件/屏幕共享的服务器中继 |

### 数据库迁移

```bash
pnpm exec wrangler d1 migrations apply chat --remote
```

| 文件 | 说明 |
| --- | --- |
| `0001_initial.sql` | 房间、匿名会话、消息、上传、通话与限流表 |
| `0002_accounts_friend_custom.sql` | 账号表、会话/房间归属字段、好友码与自定义房号 |

## 部署

### 后端

1. 创建 D1 数据库与私有 R2 存储桶，将真实的 `database_id` 写入 `wrangler.jsonc` 或自定义部署配置。
2. 配置 Worker secrets：

```bash
pnpm exec wrangler secret put APP_SECRET
pnpm exec wrangler secret put SFU_APP_ID
pnpm exec wrangler secret put SFU_APP_SECRET
```

3. 应用数据库迁移并部署：

```bash
pnpm exec wrangler d1 migrations apply chat --remote
pnpm check
pnpm exec wrangler deploy
```

4. 将自定义域名路由到 Worker，示例配置见 `wrangler.test.jsonc`。

### Android

- 通过 `.github/workflows/android-release.yml` 手动触发发布构建。
- 未配置签名密钥时生成 debug APK；配置后生成签名 Release APK 并校验证书。
- 发布产物包含 APK、`signature.txt`、`apk-manifest.txt`、`SHA256SUMS.txt` 与 `source-commit.txt`。

最新版本见 [Releases](https://github.com/lyrnoxfan/cloudflare-anon-chat/releases)。

## API 概览

除 GET 请求外，`/api/*` 请求需要携带 `Origin` 头，并使用 `chat` HttpOnly Cookie 会话。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `POST` | `/api/session` | 匿名登录或更新昵称 |
| `GET` | `/api/session` | 获取当前会话、账号信息与能力限制 |
| `POST` | `/api/auth/register` | 注册账号 |
| `POST` | `/api/auth/login` | 账号密码登录 |
| `POST` | `/api/auth/password` | 修改密码 |
| `POST` | `/api/rooms` | 创建私人房间 |
| `POST` | `/api/friend-code` | 获取或复用好友码 |
| `POST` | `/api/r/{room}/join` | 凭口令加入房间 |
| `GET` | `/api/r/{room}/state` | 获取房间状态与成员 |
| `GET` | `/api/r/{room}/history` | 分页获取历史消息 |
| `GET` | `/api/r/{room}/search` | 搜索房间消息 |
| `POST` | `/api/r/{room}/send` | 发送文字消息 |
| `POST` | `/api/r/{room}/upload` | 申请上传附件 |
| `POST` | `/api/r/{room}/confirm-upload/{id}` | 确认上传并生成消息 |
| `GET` | `/api/r/{room}/download/{id}` | 获取带临时票据的下载地址 |
| `POST` | `/api/r/{room}/call-*` | 通话信令接口 |

## 安全与隐私

- 密码仅保存 PBKDF2-SHA256 加盐哈希，不保存明文；登录失败统一提示，不区分账号是否存在。
- 会话 Cookie 使用 `HttpOnly`、`SameSite=Strict`，生产环境启用 `Secure`；Android 端使用 Android Keystore 加密存储。
- 私人房间需要口令授权；媒体下载使用绑定会话、房间与消息的短期签名票据。
- 上传需先声明大小与类型，确认时校验实际对象；下载响应强制 `attachment` 与 `nosniff`。
- 非 GET 请求校验 `Origin`；Worker 返回 CSP、`X-Content-Type-Options`、`Referrer-Policy` 等安全响应头。
- 聊天内容与媒体由服务端处理和保存，不提供端到端加密承诺。
- 匿名昵称可以重复，不能作为身份证明；账号用户名唯一且不区分大小写。

## 相关文档

- [架构说明](docs/ARCHITECTURE.md)
- [好友使用说明](docs/FRIENDS.md)
- [实时协作说明](docs/LIVE-TOOLS.md)
- [贡献指南](CONTRIBUTING.md)
- [安全策略](SECURITY.md)

## 贡献与许可

欢迎通过 Issue 与 Pull Request 参与改进。提交前请阅读 [贡献指南](CONTRIBUTING.md)；安全问题请按 [安全策略](SECURITY.md) 私下反馈。

本项目基于 [MIT License](LICENSE) 开源。
