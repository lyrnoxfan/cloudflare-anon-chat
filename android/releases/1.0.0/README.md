# 轻聊 Android 1.0.0 — 全新 Compose 客户端

完全重写，不再沿用旧 Java/JNI 实现。

- 技术栈：Kotlin 2.0 + Jetpack Compose (Material 3) + OkHttp 4.12
- versionCode 28 / versionName 1.0.0；minSdk 26 / targetSdk 35 / compileSdk 35
- 包名不变：com.lyrnox.qingliao
- 功能：匿名昵称登录、公共大厅、私人房间、好友通讯录、QLF1 好友码、会话列表、消息收发、未读
- 服务端（Cloudflare Worker）接口零改动

## 1.0.0 更新

- 全新单 Activity Compose UI：首页 聊天/联系人/我的 三个 Tab
- 全新 MainViewModel 状态机、OkHttp API 客户端、SharedPreferences 本地存储
- 重新实现 WebSocket 连接、历史消息、发送、未读、好友码
