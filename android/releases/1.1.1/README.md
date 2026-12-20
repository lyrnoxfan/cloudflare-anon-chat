# 轻聊 Android 1.1.1 — 细节修复

- versionCode 39 / versionName 1.1.1
- 切换 Tab 时清空搜索关键词，避免串页过滤
- 「我的」页隐藏无用搜索框
- ViewModel 销毁时取消正在进行的录音，避免 MediaRecorder 泄漏
