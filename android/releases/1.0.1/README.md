# 轻聊 Android 1.0.1 — Compose 客户端稳定性与界面更新

- 全新 Kotlin + Jetpack Compose (Material 3) 客户端，继续沿用 Cloudflare 后端接口
- versionCode 29 / versionName 1.0.1；minSdk 26 / targetSdk 35 / compileSdk 35
- 包名：com.lyrnox.qingliao；debug 签名测试包

## 1.0.1 更新

- 修复：会话失效自动用本地昵称续期；私房 403 自动用保存口令重新加入
- 修复：WebSocket 断线自动退避重连并补齐历史；聊天页键盘遮挡输入框
- 新增：聊天内搜索、成员列表、长按消息复制/删除、日期分隔、气泡圆角与更精致首页
- 新增：加载更早消息按 chatHasMore 控制
- 数据层容错与历史重复好友房清理
