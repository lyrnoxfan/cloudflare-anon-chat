# 轻聊 Android 1.3.1 — 本地文件上传加固

- versionCode 59 / versionName 1.3.1
- 录音/本地 file:// URI 上传改为直接读取 File，避免 ContentResolver 对 file 方案兼容差异导致语音发送失败
- 清理 MediaRecorder 弃用编译警告
