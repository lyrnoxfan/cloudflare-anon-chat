# 架构说明

轻聊由三个部分组成：原生 Android 客户端、网页端，以及部署在 Cloudflare 上的后端。两端共用同一套 HTTP / WebSocket 接口。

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
│ 账号 / 房间 /  │               │ ChatRoom / Guard   │
│ 消息 / 上传    │               │ 实时广播 / 限流     │
└───────┬───────┘               └────────────────────┘
        ▼
┌───────────────┐      ┌─────────────────────────────┐
│ R2 私有存储    │      │ Cloudflare Realtime SFU     │
│ 聊天媒体       │      │ 音视频通话（WebRTC）          │
└───────────────┘      └─────────────────────────────┘
```

## 后端

- `src/index.ts`：HTTP 入口，负责匿名会话、账号注册 / 登录 / 改密、房间创建、好友码、上传确认与下载票据。
- `src/room.ts`：`ChatRoom` Durable Object，负责房间内 WebSocket 广播、历史分页、搜索、消息发送 / 删除、上传授权、通话信令与在线成员。
- `src/sfu.ts`：Cloudflare Realtime SFU 通话会话与轨道管理。
- `src/live.ts`：屏幕共享与大文件直传的 WebRTC 信令校验。
- `src/search.ts` / `src/shared.ts`：搜索转义、片段截取、公共校验与限流工具。
- `migrations/`：D1 数据库迁移。

## 数据存储

| 资源 | 用途 |
| --- | --- |
| D1 | 账号、匿名会话、房间、房间授权、消息、上传记录、通话记录与限流状态 |
| R2 | 私有存储聊天图片、语音、视频与普通文件；下载通过短期签名票据访问 |
| Durable Objects | `ChatRoom` 管理房间实时连接与广播；`Guard` 提供原子限流计数 |

## Android 客户端

Android 端使用单 Activity + Jetpack Compose，源码位于 `android/app/src/main/java/com/lyrnox/qingliao/`：

- `core/`：网络客户端、WebSocket 状态机、Room 数据库、加密存储、主题与通用组件。
- `data/`：Repository 与领域模型，封装会话、聊天、媒体、账号等数据访问。
- `feature/`：按功能划分的页面与状态管理（auth / chat / contacts / home / media / call / settings）。
- `ui/`：AppShell、导航与路由。
- `app/src/test/` 与 `app/src/androidTest/`：JVM、Robolectric、Compose 与设备测试。

客户端通过 OkHttp 调用 Worker 接口，会话 Cookie 使用 Android Keystore 加密后落盘；消息、会话、好友与草稿保存在 Room 数据库，离线时由 Outbox 重试发送。

## 实时链路

- 聊天消息、在线成员与「正在输入」通过 WebSocket 经 `ChatRoom` 广播。
- 音视频通话使用 WebRTC，通过 Cloudflare Realtime SFU 转发媒体。
- 屏幕共享与大文件直传使用独立 WebRTC DataChannel / 视频轨，信令经聊天室转发，载荷不进入 D1 或 R2；默认优先 P2P，可显式启用 TURN 中继。

## 安全边界

- 匿名会话与账号会话都使用 HttpOnly、SameSite=Strict 的 Cookie；数据库只保存会话 token 的哈希。
- 私人房间口令使用 PBKDF2-SHA256 与独立盐保存，加入授权有有效期。
- 媒体上传需要先声明大小与类型，确认时校验实际对象后写入不可覆盖的 key；下载使用绑定会话、房间与消息的短期票据。
- 非 GET 请求校验 `Origin`；Worker 返回 CSP、`X-Content-Type-Options`、`Referrer-Policy` 等安全响应头。
- 聊天内容与媒体由服务端处理并保存，不提供端到端加密承诺。
