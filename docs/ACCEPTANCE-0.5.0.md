# 轻聊 Android 0.5.0 验收记录

日期：2026-12-21
分支：feat/android-0.5.0（合并 main 后发布 android-v0.5.0）

## 已复现并修复

- **返回闪退**：logcat 抓到的 FATAL —— `NetworkOnMainThreadException`，栈：`ChatNet.close(ChatNet.java:299)` → `ChatFragment.onDestroy`。原因是 `connectionPool().evictAll()` 在主线程做 socket 关闭。已改 `ChatNet.close()`：dispatcher 撤销/executor 关闭直接做，connectionPool 清退移到守护线程，且全程兜底异常。
- **我的好友码重复建房**：0.4.0 每点一次 POST /api/rooms。0.5.0 在 ConversationStore 新增 ownFriendCode 持久化；`HomeFragment.showFriendCode()` 有则复用、无才创建；`repairLegacyFriendRooms()` 清理历史同名好友房并认领为已有好友码。
- **历史未读错乱**：0.4.0 history 里调用 noteMessage 四参数 → 未读无脑 +1。0.5.0 ConversationStore 新增 `updatePreview(...)`（不增未读、按时间与 messageId 保护）与 `noteMessage(..., messageId)` 五参数去重；ChatFragment 历史走 updatePreview，实时走五参数。
- **markRead 过宽**：0.4.0 `render()` 无条件 `markRead(room)`。0.5.0 只在 `started && isAdded() && isVisible() && 接近底部` 时标记。
- **顶部头像显示自己昵称**：改成当前房间头像 firstCodePoint(roomName)。

## 0.5.0 新功能 / 界面

- 首页三 Tab：聊天（会话列表）/ 联系人（好友通讯录）/ 我的（资料 & 设置）。
- 会话列表：搜索框、全部/未读/房间筛选、置顶/归档/免打扰/删除（长按）、未读徽标、时间与摘要。
- 通讯录：好友数、搜索、添加好友、我的好友码、备注、置顶、免打扰、删除。
- 我的：好友/未读/归档统计、修改昵称、我的好友码、归档会话、全部标已读、清理本地会话、关于。
- UiKit 统一暖色/夜间配色：彩色首字头像、圆角徽标、分隔线列表、底部图标导航。
- 我的好友码：持久化复用（`ownFriendCode`/`ownFriendRoomId`）；0.4.0 的历史重复好友房自动清理。
- 导航：MainActivity 显式 replace（不再依赖 backStack）；系统返回/左上退回一律回首页（修复后不会退出 App 崩溃）。

## 验证

- 全量 Java main 源 `javac -source 17 -target 17`（android-36/android.jar + okhttp/okio/kotlin-stdlib/webrtc classes）→ exit 0，0 error。
- `git diff --check` → 干净。
- 真机走查：见本轮安装后记录（三 Tab、进入大厅返回首页、同好友码不重复、搜索）。
- 待办：旧 `android/qa-fixture` 脚本按 0.3.x 首屏编写，尚未按 0.5 首页更新。
