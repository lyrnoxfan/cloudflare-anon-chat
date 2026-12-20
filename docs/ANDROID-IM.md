# 轻聊 Android · 好友通讯录与 Telegram 式布局设计

状态：已实现（2026-12-21，Android 0.4.0）
范围：只改 `android/` 原生客户端。服务端（Cloudflare Worker：`src/`、`public/`、`migrations/`）**保持不变**，不新增、不修改任何接口。

## 1. 目标

在已有「公共大厅 + 私人房间」之外，补上即时通讯软件的社交层：

- **好友通讯录**：好友列表、备注名、最近消息、未读、在线入口。
- **好友码**：`QLF1.` 开头的分享文本，粘贴即可加好友。
- **会话列表（Telegram 式首页）**：公共大厅置顶，好友与最近私房按时间排序，带摘要和时间。
- **底部三 Tab**：聊天 / 联系人 / 我的。

## 2. 不变量：后端不动

- 不给 Worker 增加任何路由、表或字段。
- 「好友」是**本机通讯录记录**，好友会话的底层就是一个普通 private room：
  - 房号 = roomId；口令 = 客户端随机生成的 16 位 `A-Za-z0-9`。
  - 私房授权 2 小时过期（服务端 `grantMs`），客户端用本地保存的口令自动
    `POST /api/r/{roomId}/join` 续授权。
- 好友码只是 `roomId + password + 显示名` 的 Base64URL 打包；拿到好友码即可加入好友房。

## 3. 本地数据层：ConversationStore

文件：`android/app/src/main/java/com/lyrnox/qingliao/ConversationStore.java`

```java
final class ConversationStore {
  static final String LOBBY_ID = "lobby";
  static ConversationStore get(Context context);

  static final class Friend {
    String roomId, name, note, password;
    long addedAt, lastAt;
    String lastText;
    int unread;
  }
  static final class Chat {
    String roomId, name, kind, preview, password;
    long time;
    int unread;
  }

  String nickname();  void setNickname(String v);
  String identity();  void setIdentity(String v);

  java.util.List<Friend> friends();          // 按 lastAt 倒序（同值按 name）
  Friend friend(String roomId);               // 不是好友返回 null
  Friend addFriend(String roomId, String name, String password);
  void removeFriend(String roomId);
  void setFriendNote(String roomId, String note);

  java.util.List<Chat> chats();               // 第一项固定是公共大厅
  void touchRoom(String roomId, String name, String password);
  void noteMessage(String roomId, String preview, long at, boolean incoming);
  void markRead(String roomId);
  int totalUnread();
  void removeConversation(String roomId);
  void setLobbyPreview(String preview, long at);
}
```

语义：

- 持久化：`context.getApplicationContext().getSharedPreferences("qingliao_conversations", Context.MODE_PRIVATE)`，
  key `state` 存一整个 JSON：
  `{"profile":{"nickname":"","identity":""},"lobbyPreview":"","lobbyAt":0,"friends":[...],"rooms":[...]}`
- `chats()`：第一项固定 `{roomId:"lobby", name:"公共大厅", kind:"lobby", preview: lobbyPreview 或 "公开大厅 · 所有在线的人", time: lobbyAt, unread:0}`；
  其余为 friends（`kind:"friend"`，显示名 = note 为空时用 name）与 rooms（`kind:"room"`），按 lastAt 倒序，去重。
- `noteMessage`：更新对应好友或房间记录的 `lastText`、`lastAt`；`incoming == true` 时 `unread++`；
  `roomId == "lobby"` 时更新 `lobbyPreview`/`lobbyAt`。
- `markRead(roomId)`：unread 置 0。`totalUnread()`：friends + rooms 的 unread 之和（不含 lobby）。
- `touchRoom`：upsert（已存在则更新 name/password），不改 lastAt。
- 所有方法 `synchronized`，每次操作读写 SharedPreferences 里最新的 JSON。

## 4. 好友码：FriendCode

文件：`android/app/src/main/java/com/lyrnox/qingliao/FriendCode.java`

```java
final class FriendCode {
  static String encode(String roomId, String name, String password);
  static Parsed parse(String text);          // 无效抛 IllegalArgumentException("好友码无效")
  static final class Parsed { public String roomId, name, password; }
}
```

- 格式：`QLF1.` + Base64（URL-safe、无填充）的 UTF-8 JSON `{"v":1,"r":roomId,"n":name,"p":password}`。
- `parse` 接受整段分享文本：找到其中 `QLF1.` 开头的 token。
- 校验：`v == 1`；roomId `[A-Za-z0-9-]{1,80}`；name 1..80；password 1..128。

## 5. 首页 HomeFragment（Telegram 式）

布局示意（设计稿，非真机截图）：[`docs/screenshots/android-0.4.0-home-mock.png`](screenshots/android-0.4.0-home-mock.png)。

新文件：`android/app/src/main/java/com/lyrnox/qingliao/HomeFragment.java`（`android.app.Fragment`）。
由 `MainActivity` 作为根页面；点会话调 `MainActivity.openConversation(roomId, roomName, password)`。

布局：

- 顶部栏：左「轻聊」22sp 粗体；右 `＋` 打开菜单（创建私人房间 / 通过房号加入 / 添加好友）。
- 内容区三页，默认「聊天」：
  - **聊天**：会话列表。行 = 44dp 圆形头像（名字首字）+ 名称 16sp 粗体 + 摘要 13sp 单行 + 右侧时间（今日 HH:mm，否则 MM-dd）+ 未读圆徽标（1–99+）。点行进入会话；空态提示。
  - **联系人**：顶部两个按钮「添加好友」「我的好友码」；下面好友列表（头像 + 备注名 + 副标题「好友」），点击进会话；长按：设置备注 / 删除好友。
  - **我的**：大头像（昵称首字）、昵称、`ID #xxxxxxxx`；按钮：修改昵称（POST /api/session）、我的好友码、关于。
- 底部导航三个 tab：「聊天」「联系人」「我的」；选中用现有绿色 `green` 加粗。
- 配色沿用 `ChatFragment.applyPalette()` 的暖白 / 夜间色板；无新依赖。
- `onResume()` 刷新（从聊天页返回后摘要、未读要更新）。

添加好友：粘贴好友码 → `FriendCode.parse` → `net.api("/api/r/" + roomId + "/join", {"password": ...})`
→ 成功 `store.addFriend(roomId, name, password)` → Toast「已添加好友」并刷新。

我的好友码：随机 16 位口令 → `net.api("/api/rooms", {"name": nickname + " 的好友房", "password": pwd})`
→ `FriendCode.encode(id, nickname, pwd)` → 弹窗显示（可选中、可复制）→ `store.touchRoom(id, name, pwd)`。

## 6. ChatFragment / MainActivity 接驳

`MainActivity`：

- 常量 `HOME_TAG = "home"`、`CHAT_TAG = "chat"`；`onCreate` 初始 Fragment 改为 `new HomeFragment()`。
- `void openConversation(String roomId, String roomName, String password)`：
  `ChatFragment.newInstance(...)` → `replace(CONTENT, chat, CHAT_TAG)` → `addToBackStack("chat")`。
- `void showHome()`：`popBackStack()`。
- `onBackPressed` 与 `onNewIntent` 适配（深链仍交给 `ChatFragment.handleLink`）。

`ChatFragment`：

- `static ChatFragment newInstance(String roomId, String roomName, String password)`，Bundle key：`room` / `roomName` / `roomPassword`。
- `onCreate` 读参数初始化 `room` / `roomName` / `roomPassword`。
- `enter()` 遇到 403 且 `roomPassword` 非空 → 自动 `join` 后重试一次。
- `back()`：先关 drawer / emoji 等；否则 `((MainActivity) getActivity()).showHome(); return true;`。
- 消息钩子：收到 / 加载消息 → `ConversationStore.get(ctx).noteMessage(room, preview, created, incoming)`；
  `render` 时 `markRead(room)`。
- `enter()` 成功 → `touchRoom(room, roomName, roomPassword)`、`setNickname(nickname)`、`setIdentity(session.id)`。
- 顶栏左侧按钮改为返回（调用 `showHome`），标题前加 36dp 圆形头像（首字）。

## 7. 验收要点

- 现有 `./gradlew assembleDebug`（具备 SDK 的环境）可通过，无新增依赖。
- 好友码 encode → parse 往返一致；store 的 friends/chats/unread 语义正确。
- Home 三 Tab 可切换；会话按时间排序；点会话进入 ChatFragment，返回回到 Home。
