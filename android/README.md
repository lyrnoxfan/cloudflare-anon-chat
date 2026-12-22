# 轻聊 Android 1.3.3

轻聊的全新原生 Android 客户端：**Kotlin + Jetpack Compose (Material 3)**，单 Activity；不沿用旧 Java/JNI 实现，不是 WebView 壳。后端继续使用现有 Cloudflare Worker 接口，服务端代码不在本客户端仓库改动。

## 构建

需要 JDK 17、Android SDK 35（compileSdk 35）、Gradle 8.9。

```bash
cd android
./gradlew assembleDebug
```

发布由 `.github/workflows/android-release.yml`（workflow_dispatch）构建 debug APK 并发布到 GitHub Releases。

## 当前功能

- 匿名昵称登录、会话自动续期、离线保留本地登录态
- 三 Tab 首页：聊天 / 联系人 / 我的；搜索、全部/未读/房间筛选
- 会话列表：置顶、归档、免打扰、标为已读/未读、删除、草稿恢复
- 好友通讯录：QLF1 好友码（生成一次复用、复制/系统分享、剪贴板粘贴添加）、备注、置顶、免打扰、删除
- 聊天：文字、图片、任意文件上传（upload → PUT → confirm-upload）、语音录制与播放、图片气泡内显示/全屏查看
- 聊天：历史分页、日期分隔、消息分组、长按复制/删除/打开链接/保存媒体、聊天内搜索并定位消息、成员列表、输入中提示
- 连接：WebSocket 断线自动退避重连 + 手动重连、403 自动用保存口令重新加入、401 回到欢迎页
- 深链 `https://chat.lyrnox.com/?room=房号` 加入房间；分享/复制房间链接
- 外观：跟随系统 / 浅色 / 深色；自适应启动图标
- 媒体保存：Android 10+ 写入系统「下载/Qingliao」目录

## 结构

- `app/src/main/java/com/lyrnox/qingliao/`
  - `MainActivity.kt` — 单 Activity，处理深链与主题
  - `MainViewModel.kt` — 全部状态：会话、好友、消息、WebSocket 重连、录音、上传、草稿
  - `Api.kt` — OkHttp HTTP + WebSocket 客户端（后端接口不变）
  - `Store.kt` — SharedPreferences JSON：会话/好友/未读/草稿外的本地状态、`FriendCode` 编解码
  - `AppUI.kt` — Compose 页面与对话框
  - `Theme.kt` — Material 3 浅色/夜间配色与形状/字体
  - `Models.kt` — 数据模型

## 边界

匿名不等于端到端加密，服务端会保存聊天内容。图片/文件/语音会经服务端存储；通话、屏幕共享、大文件直传等旧能力不在当前重写版本内。
