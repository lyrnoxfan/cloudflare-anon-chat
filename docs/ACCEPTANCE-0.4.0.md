# 轻聊 Android 0.4.0 验收记录

日期：2026-12-21
范围：`android/` 原生客户端的「好友通讯录 + Telegram 式三 Tab 首页」改版。
后端（`src/`、`public/`、`migrations/`）零改动。

## 改动文件

- 新增：`android/app/src/main/java/com/lyrnox/qingliao/ConversationStore.java`（本地会话/好友存储）
- 新增：`android/app/src/main/java/com/lyrnox/qingliao/FriendCode.java`（QLF1. 好友码）
- 新增：`android/app/src/main/java/com/lyrnox/qingliao/HomeFragment.java`（三 Tab 首页）
- 修改：`MainActivity.java`（Home 根页、openConversation/showHome）
- 修改：`ChatFragment.java`（newInstance 参数、403 自动 rejoin、回首页、消息摘要/未读）
- 修改：`android/app/build.gradle`（versionCode 26 / versionName 0.4.0）
- 文档：`docs/ANDROID-IM.md`、`docs/FRIENDS.md`、`README.md`、`android/README.md`

## 本机静态验证（已做）

- 全量 `com.lyrnox.qingliao` main 源码 `javac -source 17 -target 17`（`android-36/android.jar` +
  okhttp 4.12.0 / okio 3.6.0 / kotlin-stdlib 1.8.21 / webrtc-sdk 125.6422.07 classes）→
  **exit 0，0 error**（仅 deprecated API note）。
- `git diff --check` → clean。
- 纯 Java 自测（临时 shim，不入仓）：`FriendCode.encode → parse` 往返一致，非法输入抛
  `IllegalArgumentException("好友码无效")`；`ConversationStore` 的空态 / addFriend / noteMessage /
  unread / markRead / touchRoom / chats 排序 / 损坏 JSON 容错 全 PASS。

## 未在本机执行（需 CI / 真机）

- `./gradlew assembleDebug assembleQa lintDebug`：本机无 Android SDK 35 / NDK 27.2.12479018 /
  CMake 3.22.1，未跑完整 Gradle 构建。
- 模拟器 / 真机 UI 验收；0.3.x 的 `android/qa-fixture` 脚本按旧首屏（大厅）编写，0.4.0 首页改版后
  需要按新入口更新脚本，本轮未改 QA 脚本。

## 已发布

- GitHub Release `android-v0.4.0`：https://github.com/lyrnoxfan/qingliao-android/releases/tag/android-v0.4.0
- 资产：`qingliao-android-0.4.0-debug-da8efb7.apk`（29,218,635 B，SHA-256 `e1f403…301d`）、`SHA256SUMS.txt`、`signature.txt`、`apk-manifest.txt`、`source-commit.txt`
- workflow：`.github/workflows/android-release.yml`（workflow_dispatch）run 50664379321 → success
- 校验：`aapt` manifest 显示 versionCode 26 / versionName 0.4.0 / compileSdk 35；`apksigner` 为 Android Debug 证书。
