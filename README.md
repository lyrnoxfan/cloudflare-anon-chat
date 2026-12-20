# 轻聊 Qingliao

> 本仓库是「轻聊 Android 客户端」开发仓库：APK 的主战场在 [`android/`](android/)，后端（`src/`、`public/`、`migrations/`）沿用 cloudflare-anon-chat 保持不变，本仓库不改后端。

> 下载安装：[Releases · android-v0.5.0](https://github.com/lyrnoxfan/qingliao-android/releases/tag/android-v0.5.0)（`qingliao-android-0.5.0-debug-563dad5.apk`，debug 签名测试包）。

免注册的匿名聊天室：输入昵称即可进入公共大厅，也可以凭口令加入私人房间。仓库包含 Cloudflare Worker、移动端优先的网页和原生 Android 客户端。

> 匿名不等于端到端加密：服务端处理并保存聊天内容和媒体。昵称可以重复，不能用昵称确认对方身份。

## 功能与边界

- 房间与聊天：公共大厅、口令保护的私人房间、在线成员、WebSocket 消息和分页历史；支持文字、图片、录音、视频和文件。
- 查找与输入状态：房间内可按文字或文件名搜索历史消息（结果可跳回原消息并高亮）；「正在输入」只通过 WebSocket 广播给同房间的其他会话，不写入数据库、不进入聊天记录。
- 音视频：通过 Cloudflare Realtime SFU 的通话代码路径；实际使用需要配置 SFU，并按网络及设备条件验证。
- 屏幕共享和大文件直传：同房间在线用户先确认邀请，再通过 WebRTC 传输。Android 屏幕共享为发送画面，网页可接收；屏幕共享不包含远程控制。连接建立后状态栏会显示实际选中的链路：同一局域网、NAT 穿透或服务器中继，便于确认是否走了 P2P。大文件独立于聊天附件，不进入聊天历史或 R2；断开后不支持断点续传。浏览器与 Android 的操作、支持条件和中继配置见 [实时协作说明](docs/LIVE-TOOLS.md)。
- Android：原生 Java 与 JNI/C++ 客户端，不是 WebView 壳；源码见 [`android/`](android/) 。与网页使用各自的匿名会话。
- Android 0.5.0 好友通讯录：Telegram 式三 Tab 首页（聊天 / 联系人 / 我的）与会话列表；好友通讯录、`QLF1.` 开头的好友码加好友。好友会话底层是普通私人房间，详见 [好友使用说明](docs/FRIENDS.md)。

直传可选 P2P；TURN 中继默认关闭，需要自行配置并显式启用。实际路径、传输能力和费用取决于网络、浏览器、设备和中继服务。传输信令仍需要聊天室在线，不能把局域网直传理解为离线功能。

## 架构

| 部件 | 用途 |
| --- | --- |
| Workers + Assets | 同源网页和 API、匿名会话、授权及媒体处理 |
| Durable Objects | 房间实时连接与广播、限流 |
| D1 | 房间、会话、消息、上传与通话相关数据 |
| 私有 R2 | 普通聊天媒体；支持配置 S3 预签名直传 |
| Realtime SFU / WebRTC | 音视频通话；屏幕共享与大文件使用独立 WebRTC 通道 |

应用普通附件的大小上限为图片和语音各 10 MiB、视频 100 MiB、普通文件 50 MiB；文字 4000 字符，房间成员上限 8。具体限制见 [`src/shared.ts`](src/shared.ts)，大文件直传不使用这些普通附件上限。

## 本地运行

需要 Node.js 22 或更新版本和 pnpm 10.32.1。

```bash
corepack enable
corepack prepare pnpm@10.32.1 --activate
pnpm install --frozen-lockfile
cp .dev.vars.example .dev.vars
# 编辑 .dev.vars，将 APP_SECRET 换成至少 32 字符的随机值
# 例如用 openssl rand -hex 32 生成；不要提交 .dev.vars
pnpm db:local
pnpm dev
```

打开 `http://localhost:8787`。本地示例设置 `DEV_LOCAL=true`；生产环境应使用 HTTPS，不能启用该开发开关。真实音视频通话还需要 Realtime SFU 的应用配置；本地数据库和存储不能替代真实 Cloudflare 或真机验收。

## 部署到 Cloudflare

以下是新环境的基本步骤，会创建或修改 Cloudflare 资源；先核对目标账号、名称、权限及当前费用。`wrangler.jsonc` 是模板，不能直接使用占位数据库 ID 部署。

1. 登录 Cloudflare，创建 D1 数据库和私有 R2 bucket：

   ```bash
   pnpm exec wrangler login
   pnpm exec wrangler d1 create chat
   pnpm exec wrangler r2 bucket create anonymous-chat-media
   ```

2. 将返回的 D1 `database_id` 填入 `wrangler.jsonc`。如果更换资源名称，同时修改数据库名称、R2 绑定与 `R2_BUCKET`；保留代码所用绑定 `DB`、`MEDIA`、`ROOMS`、`GUARD` 和 `ASSETS`。配置自己的 Worker 名称及自定义域名；确认目标环境和迁移版本。
3. 应用远程 D1 迁移、设置随机应用密钥，然后按需配置音视频：

   ```bash
   pnpm db:remote
   pnpm exec wrangler secret put APP_SECRET
   # 使用 Realtime SFU 时：
   pnpm exec wrangler secret put SFU_APP_ID
   pnpm exec wrangler secret put SFU_APP_SECRET
   ```

4. 先预检，再部署：

   ```bash
   pnpm check
   pnpm exec wrangler deploy
   ```

R2 不应公开访问。如需浏览器经 S3 预签名 URL 直传，设置 `R2_ACCOUNT_ID`、`R2_ACCESS_KEY_ID`、`R2_SECRET_ACCESS_KEY`，并参考 [`r2-cors.example.json`](r2-cors.example.json) 限定实际站点来源；未提供直传凭据时，代码使用同源 Worker 上传路径。不要将访问密钥、`.dev.vars` 或 SFU 密钥提交仓库。

Realtime SFU 需要在 Cloudflare 创建对应应用并配置 `SFU_APP_ID`、`SFU_APP_SECRET`。直播工具的 TURN 中继还需要 `LIVE_RELAY_ENABLED=true` 和 Cloudflare TURN 凭据或自管 TURN 地址与密钥，仅对私人房间启用；具体条件及安全配置见 [实时协作说明](docs/LIVE-TOOLS.md)。

仓库另有 `wrangler.test.jsonc` 和独立部署工作流。该配置指向特定测试资源；复制到其他账号前先替换并核实绑定，不要把测试资源当成通用生产配置。主线部署工作流只在其列出的应用代码或配置路径变更时自动运行，单改根目录 README 不在其触发路径内。

## Android 构建

当前 `android/app/build.gradle` 的版本为 0.5.0，最低 Android 8.0（API 26）；包含 `arm64-v8a` 和 `x86_64`，不包含 32 位 ABI。构建需要 JDK 17、Android SDK 35、NDK 27.2.12479018 和 CMake 3.22.1：

```bash
cd android
./gradlew assembleDebug
```

签名发布构建由 `.github/workflows/qingliao-android-sign-polish.yml` 使用仓库配置的签名密钥完成，并上传 Actions 产物；工作流通过不等于 APK 已发布到 GitHub Release，也不等于真机验收。详细构建和历史验收参考 [Android 文档](android/README.md)、[对照说明](android/G29-PARITY.md)；其中版本描述可能是历史版本，以当前构建配置为准。

## 测试

```bash
pnpm typecheck       # TypeScript 检查
pnpm test            # 搜索单元测试 + 本地集成 + SFU 契约测试
pnpm check           # 类型、测试、网页语法及 Wrangler 打包预检
pnpm test:live       # 实时协作用例；部分环境依赖见下方文档
```

`pnpm test:remote` 面向隔离测试服务，会产生真实测试写入，不应直接指向生产环境。中继与跨机测试的依赖及边界见 [中继测试](docs/STREAM_RELAY_TESTING.md)。自动化、模拟器和隔离 Worker 的通过结果不等同于 Android 真机、真实 SFU、同 Wi-Fi 实体设备或公网 TURN 已验收；相关环境需要单独验证。

## 安全、费用与更多文档

- 服务端校验私人房间口令和访问授权，限制接口频率；媒体访问需要授权。通话媒体与文件直传的转发服务仍可能处理连接元数据，不能把不写入聊天记录等同于所有服务都不留数据。
- Cloudflare Workers、Durable Objects、D1、R2、Realtime SFU 和 TURN 的用量可能产生费用，尤其是媒体及中继流量；部署前核对 [Cloudflare 定价](https://www.cloudflare.com/plans/developer-platform/) 和相应产品的最新配额。
- [验收清单](docs/ACCEPTANCE.md) · [部署状态](docs/DEPLOYMENT_STATUS.md) · [安全说明](SECURITY.md) · [贡献指南](CONTRIBUTING.md) · [好友使用说明](docs/FRIENDS.md)
- 许可条款见 [LICENSE](LICENSE)。
