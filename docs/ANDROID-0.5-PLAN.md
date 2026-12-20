# 轻聊 Android 0.5.0 整改计划

## 已复现缺陷

- 「我的好友码」每点一次都会创建新私人房，会话列表堆出多行同名房。
- 聊天页左上返回会直接离开 App，而不是稳定回到首页。
- 首页是 ScrollView + 简单控件堆叠：大行距大白卡、无搜索、无分组、无滑动/长按管理、空态粗糙。
- 历史加载会把旧消息当新消息累加未读，render 又立即清零，摘要和未读语义不可靠。
- 会话页头像使用自己的昵称而非当前房间；好友会话显示信息不统一。
- 首次启动没有完整的首页身份引导；首页网络错误只 Toast，状态不完整。

## 0.5.0 目标

版本：versionCode 27 / versionName 0.5.0。后端继续零改动。

1. **数据正确**：好友码复用同一个好友房；消息 ID 去重；历史只更新预览，不累计未读；支持置顶、归档、免打扰、最近会话删除。
2. **导航正确**：首页是会话根页；聊天页返回始终显式回首页；深链和冷启动不叠 Fragment。
3. **UI 完整**：统一 UiKit、彩色头像、细分隔线列表、搜索、筛选、空态、底部图标导航、未读徽标、专业对话框。
4. **IM 功能**：会话搜索/全部-未读-房间筛选、置顶/归档/免打扰/删除；好友搜索、备注、删除；个人资料、复制 ID、稳定好友码、数据管理。
5. **聊天体验**：房间头像、连接状态、输入区、空态、搜索入口、返回与授权续期修复，保留媒体/通话/大文件等原能力。
6. **验收**：真机走查首页三 Tab、好友码、会话进入返回、历史未读、搜索与设置；CI 构建并发布 APK。

## 共享代码契约

### UiKit（ui-kit 子代理）

`final class UiKit`，包 `com.lyrnox.qingliao`，静态方法：

```java
static final class Colors {
  int bg, surface, surfaceAlt, ink, muted, accent, accentSoft, line, outgoing, danger, online;
}
static Colors colors(android.content.Context context);
static int dp(android.content.Context context, float value);
static android.graphics.drawable.GradientDrawable rounded(android.content.Context context, int color, float radiusDp);
static android.widget.TextView text(android.content.Context context, String value, float sp, int color);
static android.widget.TextView title(android.content.Context context, String value);
static android.widget.TextView avatar(android.content.Context context, String name, String identity, int sizeDp);
static android.widget.TextView badge(android.content.Context context, int count, UiKit.Colors colors);
static android.widget.Button primaryButton(android.content.Context context, String label, Runnable action);
static android.widget.Button secondaryButton(android.content.Context context, String label, Runnable action);
static android.widget.TextView navItem(android.content.Context context, String glyph, String label, Runnable action);
static android.view.View divider(android.content.Context context, int color);
static String first(String value);
static String timeLabel(long timestamp);
static String previewForMessage(org.json.JSONObject message);
```

无第三方依赖；avatar 按 identity/name hash 稳定着色；时间今天 HH:mm、昨天、7 天内星期、其他 yyyy/MM/dd。

### ConversationStore（store-v2 子代理）

保留 0.4.0 全部公开 API 与字段，新增：

```java
// Chat 增加 public/package 字段：boolean pinned, archived, muted; String lastMessageId;
// Friend 增加：boolean pinned, archived, muted; String lastMessageId;
void updatePreview(String roomId, String preview, long at, String messageId); // 不累未读，只更新较新的消息
void noteMessage(String roomId, String preview, long at, boolean incoming, String messageId); // 实时消息，ID 去重
void setPinned(String roomId, boolean value);
void setArchived(String roomId, boolean value);
void setMuted(String roomId, boolean value);
String ownFriendRoomId();
String ownFriendPassword();
String ownFriendCode();
void setOwnFriendCode(String roomId, String name, String password);
void clearOwnFriendCode();
int friendCount();
```

旧 `noteMessage(4 参数)` 保留并委托五参数（messageId=null）。`chats()` 默认不含 archived；增加 `List<Chat> archivedChats()`。所有读取排序：lobby 固定第一，其后 pinned 优先、时间倒序。最近 message ID 去重并限制容量，损坏 JSON 容错。`removeConversation` 同时移除 friend/room 本地记录，但不清除自己的好友码。

### FriendCodeManager（friend-manager 子代理）

```java
final class FriendCodeManager {
  interface Callback { void done(String code, Exception error); }
  FriendCodeManager(android.content.Context context, ChatNet net);
  void getOrCreate(Callback callback); // 已有 ownFriendCode 直接返回；创建只发生一次；防并发重复
  void regenerate(Callback callback);  // 用户明确操作时调用
  void addByCode(String raw, Callback callback); // 成功 code 为好友显示名；失败 error 非空
}
```

网络必须后台执行，回调主线程；创建后 `store.setOwnFriendCode(...)` 并 `touchRoom`。添加好友调用 join 成功才写 store。

### HomeFragment 对外协作 API（home-shell 子代理）

页面构造：`new ConversationsPage(HomeFragment host)`、`new ContactsPage(HomeFragment host)`、`new ProfilePage(HomeFragment host)`。
每页实现：`android.view.View view()`、`void refresh()`；可选 `void onQuery(String query)`（三页都必须实现，空查询显示全部）。

HomeFragment 提供 package-private：

```java
android.content.Context pageContext();
ConversationStore pageStore();
ChatNet pageNet();
void openConversation(String roomId, String roomName, String password);
void runPageTask(java.util.concurrent.Callable<Object> job, java.util.function.Consumer<Object> success, java.util.function.Consumer<Exception> failure);
void pageToast(String message);
void refreshHome();
void showAddFriend();
void showFriendCode();
void showCreateRoom();
void showJoinRoom();
void showOnboardingIfNeeded();
```

`runPageTask` 后台执行、主线程回调、自动 dead 检查。三页只用这些 API，不自建导航。

### MainActivity（navigation 子代理）

保留 `openConversation` / `showHome` 签名；首页与聊天页都用显式 replace，不依赖 popBackStack；聊天页系统返回也一定回首页；首页系统返回才退出。深链冷启动和 onNewIntent 均可达 ChatFragment.handleLink，不叠加聊天页。

## 文件边界

- store-v2：ConversationStore.java / FriendCode.java
- ui-kit：UiKit.java（只新增）
- home-shell：HomeFragment.java
- conversations-ui：ConversationsPage.java（只新增）
- contacts-ui：ContactsPage.java（只新增）
- profile-ui：ProfilePage.java（只新增）
- friend-manager：FriendCodeManager.java（只新增）
- navigation：MainActivity.java
- chat-runtime-ui：ChatFragment.java / ChatIconDrawable.java（必要时）
- onboarding：WelcomeFragment.java / SessionController.java（只新增；HomeFragment 按需接入）
- qa-flow：android/qa-fixture/**
- host-tests：android/host-tests/**（只新增）
- docs：README.md / android/README.md / docs/**
- review：只读，不写文件

任何子代理不得修改边界外文件；接口有缺口时在结果里报告，由 lead 集成。
