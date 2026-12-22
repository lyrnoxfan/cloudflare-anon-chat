# 轻聊 Android 1.0.0 — 全新重写验收记录

## 重写说明

- 完全删除 0.4/0.5 的 Java + JNI 旧实现（`android/app/src/main/java`、`cpp`、旧资源、旧 QA fixture、旧发布目录）。
- 全新 Kotlin + Jetpack Compose (Material 3) 单 Activity 客户端：
  - `MainActivity.kt` — `setContent { QingliaoTheme { QingliaoApp() } }`
  - `MainViewModel.kt` — 全部状态：session、会话列表、好友、聊天消息、WebSocket
  - `Api.kt` — OkHttp 4.12 HTTP + WebSocket（与现有 Cloudflare 后端接口完全一致，后端零改动）
  - `Store.kt` — SharedPreferences JSON：会话/好友/未读/好友码/旧数据修复
  - `AppUI.kt` — Compose 界面：欢迎页、三 Tab 首页、聊天页、全套对话框
  - `Theme.kt` — Material 3 浅色/夜间；`Models.kt` — 模型
- 包名仍是 `com.lyrnox.qingliao`；versionCode 28 / versionName 1.0.0。
- 依赖：Compose BOM 2024.12.01、activity-compose 1.9.3、lifecycle 2.8.7、okhttp 4.12.0、kotlinx-coroutines 1.9.0、Kotlin 2.0.21 + Compose plugin。

## 已做

- GitHub Actions `Android release APK` workflow_dispatch build：run 50669736290 成功（ref rewrite/compose-app）。
- `android-v1.0.0` Release：`qingliao-android-1.0.0-debug-e646fdf.apk`（10,150,870 B）
- 旧 release 的 0.4.0/0.5.0 assets 仅留档，不再链接；上一条 superseded APK 已从 v1.0.0 删除。
- 构建通过；manifest 核验 versionCode=28 versionName=1.0.0 compileSdk=35。

## 待做

- 真机安装走查（受本机手机操作通道限制，本轮未能安装）。
- 尚未实现：图片/语音/视频附件上传、通话、屏幕共享等旧 0.4 高级能力；1.0.0 聚焦文字聊天 + 好友 + 会话。
