# 轻聊 Android 1.0.2 — 附件与图片消息

- Kotlin + Jetpack Compose (Material 3) 客户端，后端接口不变
- versionCode 30 / versionName 1.0.2；minSdk 26 / targetSdk 35 / compileSdk 35

## 1.0.2 更新

- 新增：聊天页 📎 选择任意文件发送（POST upload → PUT → confirm-upload，与后端既有流程一致）
- 新增：图片消息在聊天气泡内直接加载显示（download ticket 接口，带授权）
- 新增：上传中按钮显示进度、上传失败提示
- 修复：键盘遮挡、气泡、搜索等 1.0.1 优化继续保留
