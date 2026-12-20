package com.lyrnox.qingliao;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.json.JSONObject;

/** 轻聊 0.5.0 首页：会话 / 联系人 / 我的 三 Tab（Telegram 式布局）。 */
public final class HomeFragment extends android.app.Fragment {
  private static final int TAB_CHAT = 0, TAB_CONTACTS = 1, TAB_ME = 2;

  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private ChatNet net;
  private ConversationStore store;
  private boolean dead = false;
  private int tab = TAB_CHAT;
  private FrameLayout pageHolder;
  private LinearLayout root;
  private TextView[] navViews;
  private TextView headerAvatar, headerTitle, headerSub;
  private EditText searchField;
  private String query = "";
  private ConversationsPage conversationsPage;
  private ContactsPage contactsPage;
  private ProfilePage profilePage;
  private boolean onboardingPrompted = false;
  private boolean sessionSynced = false;

  // ---------------------------------------------------------------- lifecycle

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    net = new ChatNet(getActivity());
    store = ConversationStore.get(getActivity());
  }

  @Override
  public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
    Context ctx = getActivity();
    store = ConversationStore.get(ctx);
    store.repairLegacyFriendRooms();
    UiKit.Colors c = UiKit.colors(ctx);
    root = new LinearLayout(ctx);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(c.bg);

    LinearLayout header = new LinearLayout(ctx);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    header.setBackgroundColor(c.surface);
    header.setPadding(UiKit.dp(ctx, 16), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));

    String nick = store.nickname() == null ? "" : store.nickname().trim();
    headerAvatar = UiKit.avatar(ctx, nick.isEmpty() ? "轻聊" : nick, store.identity(), 38);
    headerAvatar.setOnClickListener(v -> selectTab(TAB_ME));
    header.addView(headerAvatar, new LinearLayout.LayoutParams(UiKit.dp(ctx, 38), UiKit.dp(ctx, 38)));

    LinearLayout titleCol = new LinearLayout(ctx);
    titleCol.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams tcp = new LinearLayout.LayoutParams(0, -2, 1f);
    tcp.leftMargin = UiKit.dp(ctx, 10);
    header.addView(titleCol, tcp);
    headerTitle = UiKit.text(ctx, "轻聊", 21, c.ink);
    headerTitle.setTypeface(null, Typeface.BOLD);
    titleCol.addView(headerTitle);
    headerSub = UiKit.text(ctx, nick.isEmpty() ? "未设置昵称" : nick, 11, c.muted);
    titleCol.addView(headerSub);

    TextView plus = UiKit.text(ctx, "＋", 24, c.accent);
    plus.setGravity(Gravity.CENTER);
    plus.setBackground(UiKit.rounded(ctx, c.accentSoft, 20));
    plus.setContentDescription("更多操作");
    plus.setOnClickListener(v -> showPlusMenu());
    header.addView(plus, new LinearLayout.LayoutParams(UiKit.dp(ctx, 40), UiKit.dp(ctx, 40)));
    root.addView(header, new LinearLayout.LayoutParams(-1, -2));

    searchField = new EditText(ctx);
    searchField.setSingleLine(true);
    searchField.setHint("搜索会话、好友");
    searchField.setHintTextColor(c.muted);
    searchField.setTextColor(c.ink);
    searchField.setTextSize(14);
    searchField.setPadding(UiKit.dp(ctx, 14), 0, UiKit.dp(ctx, 14), 0);
    searchField.setBackground(UiKit.rounded(ctx, c.surfaceAlt, 18));
    searchField.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int a, int b, int n) {}
          public void onTextChanged(CharSequence s, int a, int b, int c) {}
          public void afterTextChanged(Editable e) {
            query = e == null ? "" : e.toString().trim();
            applyQuery();
          }
        });
    LinearLayout.LayoutParams sfp = new LinearLayout.LayoutParams(-1, UiKit.dp(ctx, 40));
    sfp.setMargins(UiKit.dp(ctx, 12), UiKit.dp(ctx, 8), UiKit.dp(ctx, 12), UiKit.dp(ctx, 6));
    root.addView(searchField, sfp);

    pageHolder = new FrameLayout(ctx);
    root.addView(pageHolder, new LinearLayout.LayoutParams(-1, 0, 1f));

    View topLine = UiKit.divider(ctx, c.line);
    root.addView(topLine, new LinearLayout.LayoutParams(-1, 1));

    LinearLayout nav = new LinearLayout(ctx);
    nav.setOrientation(LinearLayout.HORIZONTAL);
    nav.setBackgroundColor(c.surface);
    navViews = new TextView[3];
    String[] glyphs = new String[] {"◉", "☺", "⚙"};
    String[] labels = new String[] {"聊天", "联系人", "我的"};
    for (int i = 0; i < 3; i++) {
      final int index = i;
      TextView item = UiKit.navItem(ctx, glyphs[i], labels[i], () -> selectTab(index));
      navViews[i] = item;
      nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
    }
    root.addView(nav, new LinearLayout.LayoutParams(-1, -2));

    refreshHome();
    return root;
  }

  @Override
  public void onResume() {
    super.onResume();
    if (store == null) store = ConversationStore.get(getActivity());
    refreshHome();
    if (!sessionSynced) {
      sessionSynced = true;
      restoreSession();
    }
    if (!onboardingPrompted && (store.nickname() == null || store.nickname().trim().isEmpty())) {
      onboardingPrompted = true;
      root.post(this::welcomeDialog);
    }
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    root = null;
    pageHolder = null;
    navViews = null;
    searchField = null;
  }

  @Override
  public void onDestroy() {
    dead = true;
    main.removeCallbacksAndMessages(null);
    if (net != null) net.close();
    io.shutdownNow();
    super.onDestroy();
  }

  // ---------------------------------------------------------------- host API for pages

  Context pageContext() { return getActivity(); }

  ConversationStore pageStore() { return store; }

  ChatNet pageNet() { return net; }

  void pageToast(String message) {
    if (getActivity() != null) Toast.makeText(getActivity(), message, Toast.LENGTH_SHORT).show();
  }

  void openConversation(String roomId, String roomName, String password) {
    if (getActivity() instanceof MainActivity) {
      ((MainActivity) getActivity()).openConversation(roomId, roomName, password);
    }
  }

  /** 页面共用后台任务：主线程回调 + 销毁保护。 */
  void runPageTask(Callable<Object> job, Consumer<Object> ok, Consumer<Exception> fail) {
    if (dead || getActivity() == null) return;
    io.execute(
        () -> {
          try {
            final Object value = job.call();
            main.post(
                () -> {
                  if (dead) return;
                  try {
                    if (ok != null) ok.accept(value);
                  } catch (Exception e) {
                    pageToast(e.getMessage() == null ? "操作失败" : e.getMessage());
                  }
                });
          } catch (final Exception e) {
            main.post(
                () -> {
                  if (dead) return;
                  if (fail != null) fail.accept(e);
                  else pageToast(e.getMessage() == null ? "网络请求失败" : e.getMessage());
                });
          }
        });
  }

  void refreshHome() {
    if (root == null || pageHolder == null || getActivity() == null) return;
    store = ConversationStore.get(getActivity());
    if (conversationsPage == null) {
      conversationsPage = new ConversationsPage(this);
      contactsPage = new ContactsPage(this);
      profilePage = new ProfilePage(this);
    }
    pageHolder.removeAllViews();
    View page;
    if (tab == TAB_CHAT) page = conversationsPage.view();
    else if (tab == TAB_CONTACTS) page = contactsPage.view();
    else page = profilePage.view();
    pageHolder.addView(page, new FrameLayout.LayoutParams(-1, -1));
    if (tab == TAB_CHAT) conversationsPage.refresh();
    else if (tab == TAB_CONTACTS) contactsPage.refresh();
    else profilePage.refresh();
    refreshHeader();
    refreshNav();
    applyQuery();
  }

  private void refreshHeader() {
    if (headerSub == null || getActivity() == null) return;
    String nick = store.nickname() == null ? "" : store.nickname().trim();
    headerSub.setText(nick.isEmpty() ? "未设置昵称" : nick);
  }

  private void refreshNav() {
    if (navViews == null || getActivity() == null) return;
    UiKit.Colors c = UiKit.colors(getActivity());
    int unread = store.totalUnread();
    for (int i = 0; i < navViews.length; i++) {
      navViews[i].setTextColor(i == tab ? c.accent : c.muted);
      navViews[i].setTypeface(null, i == tab ? Typeface.BOLD : Typeface.NORMAL);
    }
    String[] glyphs = new String[] {"◉", "☺", "⚙"};
    navViews[0].setText(glyphs[0] + "\n" + (unread > 0 ? "聊天 · " + (unread > 99 ? "99+" : unread) : "聊天"));
  }

  private void applyQuery() {
    if (conversationsPage == null) return;
    if (tab == TAB_CHAT) conversationsPage.onQuery(query);
    else if (tab == TAB_CONTACTS) contactsPage.onQuery(query);
  }

  void selectTab(int index) {
    if (index == tab) return;
    tab = index;
    query = "";
    if (searchField != null) {
      searchField.setText("");
      searchField.setHint(index == TAB_CONTACTS ? "搜索好友" : "搜索会话、好友");
    }
    refreshHome();
  }

  // ---------------------------------------------------------------- session / onboarding

  private void restoreSession() {
    runPageTask(
        () -> net.api("/api/session", null),
        value -> {
          JSONObject j = (JSONObject) value;
          if (!j.optString("nickname", "").isEmpty()) store.setNickname(j.optString("nickname"));
          if (!j.optString("id", "").isEmpty()) store.setIdentity(j.optString("id"));
          refreshHome();
        },
        error -> {});
  }

  private void welcomeDialog() {
    Context ctx = getActivity();
    if (ctx == null) return;
    LinearLayout body = new LinearLayout(ctx);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 20), UiKit.dp(ctx, 24), 0);
    TextView t = UiKit.text(ctx, "欢迎来到轻聊", 20, UiKit.colors(ctx).ink);
    t.setTypeface(null, Typeface.BOLD);
    body.addView(t);
    TextView d = UiKit.text(ctx, "起个昵称就可以开始聊天。昵称不是账号，可以重名。", 13, UiKit.colors(ctx).muted);
    d.setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 10));
    body.addView(d);
    final EditText input = new EditText(ctx);
    input.setSingleLine(true);
    input.setHint("昵称（最多 32 字）");
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(32)});
    body.addView(input);
    new AlertDialog.Builder(ctx)
        .setView(body)
        .setPositiveButton("进入聊天", (dlg, w) -> submitNickname(input.getText().toString().trim()))
        .setNegativeButton("稍后", null)
        .show();
  }

  private void submitNickname(final String value) {
    if (value.isEmpty()) { pageToast("请填写昵称"); return; }
    runPageTask(
        () -> net.api("/api/session", new JSONObject().put("nickname", value)),
        result -> {
          JSONObject j = (JSONObject) result;
          store.setNickname(value);
          if (!j.optString("id", "").isEmpty()) store.setIdentity(j.optString("id"));
          pageToast("欢迎，" + value);
          refreshHome();
        },
        error -> pageToast(error.getMessage() == null ? "设置昵称失败" : error.getMessage()));
  }

  // ---------------------------------------------------------------- plus menu / rooms / friends

  private void showPlusMenu() {
    if (getActivity() == null) return;
    new AlertDialog.Builder(getActivity())
        .setTitle("新建")
        .setItems(
            new String[] {"创建私人房间", "通过房号加入", "添加好友"},
            (d, w) -> {
              if (w == 0) showCreateRoom();
              else if (w == 1) showJoinRoom();
              else showAddFriend();
            })
        .show();
  }

  void showCreateRoom() {
    Context ctx = getActivity();
    if (ctx == null) return;
    LinearLayout body = new LinearLayout(ctx);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 16), UiKit.dp(ctx, 24), 0);
    final EditText name = new EditText(ctx), password = new EditText(ctx);
    name.setSingleLine(true); name.setHint("房间名称");
    password.setSingleLine(true); password.setHint("房间口令（至少 8 位）");
    name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
    password.setFilters(new InputFilter[] {new InputFilter.LengthFilter(128)});
    body.addView(UiKit.text(ctx, "房间名称", 12, UiKit.colors(ctx).muted));
    body.addView(name);
    body.addView(UiKit.text(ctx, "房间口令", 12, UiKit.colors(ctx).muted));
    body.addView(password);
    final AlertDialog d = new AlertDialog.Builder(ctx).setView(body)
        .setPositiveButton("创建", null).setNegativeButton("取消", null).create();
    d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      String rn = name.getText().toString().trim(), pw = password.getText().toString();
      if (rn.isEmpty()) { name.setError("请填写房间名称"); return; }
      if (pw.length() < 8) { password.setError("房间口令至少 8 个字符"); return; }
      d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
      runPageTask(() -> net.api("/api/rooms", new JSONObject().put("name", rn).put("password", pw)),
          value -> {
            JSONObject r = (JSONObject) value;
            String id = r.optString("id", "");
            String finalName = r.optString("name", rn);
            if (id.isEmpty()) { d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); pageToast("服务器没有返回房号"); return; }
            store.touchRoom(id, finalName, pw);
            d.dismiss();
            refreshHome();
            openConversation(id, finalName, pw);
          },
          error -> { d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); pageToast(error.getMessage() == null ? "创建房间失败" : error.getMessage()); });
    }));
    d.show();
  }

  void showJoinRoom() {
    Context ctx = getActivity();
    if (ctx == null) return;
    LinearLayout body = new LinearLayout(ctx);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 16), UiKit.dp(ctx, 24), 0);
    final EditText rid = new EditText(ctx), pw = new EditText(ctx);
    rid.setSingleLine(true); rid.setHint("房号");
    pw.setSingleLine(true); pw.setHint("房间口令");
    body.addView(UiKit.text(ctx, "房号", 12, UiKit.colors(ctx).muted));
    body.addView(rid);
    body.addView(UiKit.text(ctx, "房间口令", 12, UiKit.colors(ctx).muted));
    body.addView(pw);
    final AlertDialog d = new AlertDialog.Builder(ctx).setView(body)
        .setPositiveButton("加入房间", null).setNegativeButton("取消", null).create();
    d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      final String target = rid.getText().toString().trim(), password = pw.getText().toString();
      if (!target.matches("[A-Za-z0-9-]{1,80}")) { rid.setError("房号格式不正确"); return; }
      if (password.isEmpty()) { pw.setError("请填写房间口令"); return; }
      d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
      runPageTask(() -> net.api("/api/r/" + target + "/join", new JSONObject().put("password", password)),
          value -> {
            JSONObject r = (JSONObject) value;
            String name = r.optString("name", target);
            store.touchRoom(target, name, password);
            d.dismiss();
            refreshHome();
            openConversation(target, name, password);
          },
          error -> { d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); pageToast(error.getMessage() == null ? "加入房间失败" : error.getMessage()); });
    }));
    d.show();
  }

  void showAddFriend() {
    Context ctx = getActivity();
    if (ctx == null) return;
    LinearLayout body = new LinearLayout(ctx);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 16), UiKit.dp(ctx, 24), 0);
    body.addView(UiKit.text(ctx, "粘贴对方的好友码（QLF1. 开头）", 13, UiKit.colors(ctx).muted));
    final EditText input = new EditText(ctx);
    input.setSingleLine(true);
    input.setHint("QLF1.…");
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(4096)});
    body.addView(input);
    final AlertDialog d = new AlertDialog.Builder(ctx).setView(body)
        .setPositiveButton("添加", null).setNegativeButton("取消", null).create();
    d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      FriendCode.Parsed p;
      try { p = FriendCode.parse(input.getText().toString()); }
      catch (IllegalArgumentException e) { input.setError(e.getMessage() == null ? "好友码无效" : e.getMessage()); return; }
      d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
      runPageTask(() -> net.api("/api/r/" + p.roomId + "/join", new JSONObject().put("password", p.password)),
          value -> {
            store.addFriend(p.roomId, p.name, p.password);
            store.touchRoom(p.roomId, p.name, p.password);
            d.dismiss();
            pageToast("已添加好友");
            refreshHome();
          },
          error -> { d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); pageToast(error.getMessage() == null ? "添加好友失败" : error.getMessage()); });
    }));
    d.show();
  }

  void showFriendCode() {
    String existing = store.ownFriendCode();
    if (existing != null && !existing.isEmpty()) {
      showFriendCodeDialog(existing);
      return;
    }
    createOwnFriendCode();
  }

  private void createOwnFriendCode() {
    Context ctx = getActivity();
    if (ctx == null) return;
    String nick = store.nickname() == null ? "" : store.nickname().trim();
    if (nick.isEmpty()) { pageToast("请先设置昵称"); welcomeDialog(); return; }
    final String roomName = nick + " 的好友房";
    final String pwd = randomPassword(16);
    runPageTask(() -> net.api("/api/rooms", new JSONObject().put("name", roomName).put("password", pwd)),
        value -> {
          JSONObject r = (JSONObject) value;
          String id = r.optString("id", "");
          if (id.isEmpty()) { pageToast("服务器没有返回房号"); return; }
          store.setOwnFriendCode(id, nick, pwd);
          store.touchRoom(id, roomName, pwd);
          refreshHome();
          showFriendCodeDialog(FriendCode.encode(id, nick, pwd));
        },
        error -> pageToast(error.getMessage() == null ? "生成好友码失败" : error.getMessage()));
  }

  private void showFriendCodeDialog(final String code) {
    Context ctx = getActivity();
    if (ctx == null) return;
    LinearLayout body = new LinearLayout(ctx);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 16), UiKit.dp(ctx, 24), 0);
    body.addView(UiKit.text(ctx, "把好友码发给对方，对方在「联系人 → 添加好友」里粘贴即可。", 13, UiKit.colors(ctx).muted));
    TextView codeView = UiKit.text(ctx, code, 14, UiKit.colors(ctx).ink);
    codeView.setTypeface(Typeface.MONOSPACE);
    codeView.setTextIsSelectable(true);
    codeView.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
    codeView.setBackground(UiKit.rounded(ctx, UiKit.colors(ctx).surfaceAlt, 12));
    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
    cp.topMargin = UiKit.dp(ctx, 10);
    body.addView(codeView, cp);
    new AlertDialog.Builder(ctx).setView(body)
        .setPositiveButton("复制好友码", (d, w) -> {
          ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
          if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("轻聊好友码", code));
          pageToast("好友码已复制");
        })
        .setNegativeButton("关闭", null)
        .show();
  }

  private static String randomPassword(int length) {
    final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    SecureRandom random = new SecureRandom();
    StringBuilder sb = new StringBuilder(length);
    for (int i = 0; i < length; i++) sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
    return sb.toString();
  }
}
