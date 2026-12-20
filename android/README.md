# 轻聊 Android 1.0.3

轻聊的全新原生 Android 客户端：**Kotlin + Jetpack Compose**，单 Activity；不沿旧实现，不是 WebView 壳。

## 构建

需要 JDK 17、Android SDK 35（compileSdk 35）、Gradle 8.9。

```bash
cd android
./gradlew assembleDebug
```

## 结构

- `app/src/main/java/com/lyrnox/qingliao/`
  - `MainActivity.kt` — 单 Activity，`setContent { QingliaoTheme { QingliaoApp() } }`
  - `MainViewModel.kt` — 全部界面状态与聊天连接/发送/历史
  - `Api.kt` — OkHttp HTTP + WebSocket 客户端（后端接口不变）
  - `Store.kt` — SharedPreferences JSON 会话/好友/未读，`FriendCode` 编解码
  - `AppUI.kt` — Compose 页面与对话框（欢迎、聊天、联系人、我的、聊天页）
  - `Theme.kt` — Material 3 浅色/夜间配色
  - `Models.kt` — 数据模型

## 边界

匿名不等于端到端加密，服务端会保存聊天内容。
