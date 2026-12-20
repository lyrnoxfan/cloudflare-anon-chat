package com.lyrnox.qingliao;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 轻聊 Telegram 式首页：聊天（会话列表）/ 联系人（好友通讯录）/ 我的，底部三 Tab。
 *
 * <p>数据来自 {@link ConversationStore}，好友码来自 {@link FriendCode}，网络走 {@link ChatNet}。
 * 配色与 {@code ChatFragment.applyPalette()} 的暖白色板一致，并跟随系统的夜间 uiMode 切换。
 */
@SuppressWarnings("deprecation")
public final class HomeFragment extends android.app.Fragment {
  private static final int TAB_CHAT = 0, TAB_CONTACTS = 1, TAB_ME = 2;

  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private ChatNet net;
  private ConversationStore store;
  private boolean dead = false;
  private int tab = TAB_CHAT;
  private FrameLayout pageHolder;
  private TextView[] tabViews;
  private LinearLayout root;

  // 与 ChatFragment.applyPalette() 相同的一套暖色 / 夜间色板。
  private int bg, topbar, ink, green, pale, mine, muted, line, emptyMark, chip, systemBubble, controlMuted;
  private boolean nightMode;

  private interface Job {
    Object run() throws Exception;
  }

  private interface Result {
    void done(Object value) throws Exception;
  }

  private interface Failure {
    void failed(Exception error);
  }

  // ---------------------------------------------------------------- lifecycle

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    applyPalette();
    net = new ChatNet(getActivity());
    store = ConversationStore.get(getActivity());
  }

  @Override
  public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
    applyPalette();
    root = new LinearLayout(getActivity());
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(bg);

    LinearLayout header = new LinearLayout(getActivity());
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    header.setBackgroundColor(topbar);
    header.setPadding(dp(20), dp(8), dp(12), dp(8));
    header.setMinimumHeight(dp(60));

    TextView brand = text("轻聊", 22, ink);
    brand.setTypeface(null, Typeface.BOLD);
    header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1f));

    Button plus = button("＋", this::showPlusMenu);
    plus.setTextSize(22);
    plus.setGravity(Gravity.CENTER);
    plus.setPadding(0, 0, 0, 0);
    plus.setBackground(shape(chip, 22));
    plus.setContentDescription("更多操作");
    header.addView(plus, new LinearLayout.LayoutParams(dp(44), dp(44)));
    root.addView(header, new LinearLayout.LayoutParams(-1, -2));

    View topLine = new View(getActivity());
    topLine.setBackgroundColor(line);
    root.addView(topLine, new LinearLayout.LayoutParams(-1, dp(1)));

    pageHolder = new FrameLayout(getActivity());
    root.addView(pageHolder, new LinearLayout.LayoutParams(-1, 0, 1f));

    View bottomLine = new View(getActivity());
    bottomLine.setBackgroundColor(line);
    root.addView(bottomLine, new LinearLayout.LayoutParams(-1, dp(1)));

    LinearLayout nav = new LinearLayout(getActivity());
    nav.setOrientation(LinearLayout.HORIZONTAL);
    nav.setBackgroundColor(topbar);
    nav.setPadding(0, dp(2), 0, dp(4));
    String[] labels = new String[] {"聊天", "联系人", "我的"};
    tabViews = new TextView[3];
    for (int i = 0; i < tabViews.length; i++) {
      final int index = i;
      TextView item = text(labels[i], 14, muted);
      item.setGravity(Gravity.CENTER);
      item.setPadding(0, dp(12), 0, dp(12));
      item.setContentDescription(labels[i] + " 标签页");
      item.setOnClickListener(v -> selectTab(index));
      tabViews[i] = item;
      nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
    }
    root.addView(nav, new LinearLayout.LayoutParams(-1, -2));

    refresh();
    return root;
  }

  @Override
  public void onResume() {
    super.onResume();
    refresh();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    root = null;
    pageHolder = null;
    tabViews = null;
  }

  @Override
  public void onDestroy() {
    dead = true;
    main.removeCallbacksAndMessages(null);
    if (net != null) net.close();
    io.shutdownNow();
    super.onDestroy();
  }

  // ---------------------------------------------------------------- palette / helpers

  private void applyPalette() {
    nightMode = (getResources().getConfiguration().uiMode &
        android.content.res.Configuration.UI_MODE_NIGHT_MASK)
        == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    if (nightMode) {
      bg = 0xff201b17;
      topbar = 0xff2a211b;
      ink = 0xfff7ecdf;
      green = 0xffefaa82;
      pale = 0xff312822;
      mine = 0xff35552e;
      muted = 0xffc7b9aa;
      line = 0xff514137;
      emptyMark = 0xffefaa82;
      chip = 0xff3e3128;
      systemBubble = 0xff4a3a30;
      controlMuted = 0xffc7b9aa;
    } else {
      bg = 0xfffcf5eb;
      topbar = 0xfffbf3e7;
      ink = 0xff201b15;
      green = 0xffa4532b;
      pale = Color.WHITE;
      mine = 0xff95ec69;
      muted = 0xff6f6254;
      line = 0xffece2d2;
      emptyMark = 0xffc66a3a;
      chip = 0xfff1e7d8;
      systemBubble = 0xffe9e0d1;
      controlMuted = 0xff77675a;
    }
  }

  private int dp(float n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable shape(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  private TextView text(String value, int size, int color) {
    TextView t = new TextView(getActivity());
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setFontFeatureSettings("kern");
    return t;
  }

  private Button button(String title, Runnable action) {
    Button b = new Button(getActivity());
    b.setText(title);
    b.setTextSize(14);
    b.setAllCaps(false);
    b.setTextColor(ink);
    b.setMinWidth(0);
    b.setMinimumWidth(0);
    b.setMinHeight(0);
    b.setMinimumHeight(0);
    b.setPadding(dp(12), dp(8), dp(12), dp(8));
    b.setBackground(shape(pale, 22));
    b.setContentDescription(title);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private EditText field(String hint, boolean password) {
    EditText e = new EditText(getActivity());
    e.setSingleLine(true);
    e.setTextSize(16);
    e.setPadding(dp(16), dp(12), dp(16), dp(12));
    e.setBackground(shape(pale, 20));
    e.setHint(hint);
    e.setTextColor(ink);
    e.setHintTextColor(muted);
    if (password) e.setInputType(129);
    return e;
  }

  private LinearLayout vertical() {
    LinearLayout l = new LinearLayout(getActivity());
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout dialogContent(String eyebrow, String title, String description) {
    LinearLayout body = vertical();
    body.setPadding(dp(24), dp(24), dp(24), dp(8));
    if (!eyebrow.isEmpty()) {
      TextView overline = text(eyebrow, 11, muted);
      overline.setPadding(0, 0, 0, dp(8));
      body.addView(overline);
    }
    TextView heading = text(title, 22, ink);
    heading.setTypeface(null, Typeface.BOLD);
    heading.setPadding(0, 0, 0, dp(16));
    body.addView(heading);
    if (!description.isEmpty()) {
      TextView detail = text(description, 13, muted);
      detail.setLineSpacing(dp(3), 1);
      detail.setPadding(0, 0, 0, dp(8));
      body.addView(detail);
    }
    return body;
  }

  private void addDialogField(LinearLayout body, String label, EditText input) {
    TextView caption = text(label, 12, ink);
    caption.setPadding(0, dp(6), 0, dp(5));
    body.addView(caption);
    body.addView(input, new LinearLayout.LayoutParams(-1, dp(48)));
  }

  private void showDialog(AlertDialog dialog) {
    dialog.show();
    Window window = dialog.getWindow();
    if (window != null) window.setLayout(
        Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(32)), -2);
    Button negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
    Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
    if (negative != null && positive != null && negative.getParent() instanceof LinearLayout
        && negative.getParent() == positive.getParent()) {
      LinearLayout bar = (LinearLayout) negative.getParent();
      bar.setOrientation(LinearLayout.HORIZONTAL);
      bar.setPadding(dp(24), dp(8), dp(24), dp(20));
      for (int i = 0; i < bar.getChildCount(); i++) {
        View child = bar.getChildAt(i);
        if (child != negative && child != positive) child.setVisibility(View.GONE);
      }
      for (Button button : new Button[] {negative, positive}) {
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1f);
        if (button == negative) params.rightMargin = dp(8);
        button.setLayoutParams(params);
      }
    }
  }

  private void toast(String s) {
    if (getActivity() != null) Toast.makeText(getActivity(), s, Toast.LENGTH_LONG).show();
  }

  private void showError(Exception e) {
    toast(e == null || e.getMessage() == null ? "网络请求失败，请重试" : e.getMessage());
  }

  private void task(Job job, Result result) {
    task(job, result, null);
  }

  private void task(Job job, Result result, Failure failure) {
    if (dead) return;
    io.execute(
        () -> {
          try {
            Object value = job.run();
            main.post(
                () -> {
                  if (dead) return;
                  try {
                    result.done(value);
                  } catch (Exception e) {
                    showError(e);
                  }
                });
          } catch (Exception e) {
            main.post(
                () -> {
                  if (dead) return;
                  if (failure != null) failure.failed(e);
                  else showError(e);
                });
          }
        });
  }

  private void openConversation(String roomId, String roomName, String password) {
    if (getActivity() instanceof MainActivity) {
      ((MainActivity) getActivity()).openConversation(roomId, roomName, password);
    }
  }

  // ---------------------------------------------------------------- rendering

  private void refresh() {
    if (pageHolder == null || getActivity() == null) return;
    store = ConversationStore.get(getActivity());
    pageHolder.removeAllViews();
    View page;
    if (tab == TAB_CHAT) page = buildChatPage();
    else if (tab == TAB_CONTACTS) page = buildContactsPage();
    else page = buildMePage();
    pageHolder.addView(page, new FrameLayout.LayoutParams(-1, -1));
    if (tabViews != null) {
      for (int i = 0; i < tabViews.length; i++) {
        tabViews[i].setTextColor(i == tab ? green : muted);
        tabViews[i].setTypeface(null, i == tab ? Typeface.BOLD : Typeface.NORMAL);
      }
    }
  }

  private void selectTab(int index) {
    if (index == tab) return;
    tab = index;
    refresh();
  }

  private LinearLayout.LayoutParams rowParams() {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.bottomMargin = dp(3);
    return p;
  }

  private TextView avatarView(String name, int sizeDp) {
    TextView v = text(firstChar(name), Math.round(sizeDp * 0.42f), green);
    v.setGravity(Gravity.CENTER);
    v.setTypeface(null, Typeface.BOLD);
    v.setBackground(shape(chip, sizeDp / 2));
    v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    return v;
  }

  private static String firstChar(String name) {
    if (name == null) return "?";
    String value = name.trim();
    if (value.isEmpty()) return "?";
    return value.substring(0, 1).toUpperCase(Locale.ROOT);
  }

  private static String timeLabel(long t) {
    if (t <= 0) return "";
    Date d = new Date(t);
    SimpleDateFormat day = new SimpleDateFormat("yyyyMMdd", Locale.US);
    SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.US);
    if (day.format(d).equals(day.format(new Date()))) return clock.format(d);
    return new SimpleDateFormat("MM-dd", Locale.US).format(d);
  }

  // ---------------------------------------------------------------- 聊天 tab

  private View buildChatPage() {
    ScrollView scroll = new ScrollView(getActivity());
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout body = vertical();
    body.setPadding(dp(12), dp(8), dp(12), dp(16));
    List<ConversationStore.Chat> chats = store.chats();
    if (chats == null) chats = new ArrayList<>();
    for (ConversationStore.Chat chat : chats) body.addView(chatRow(chat), rowParams());
    if (chats.size() <= 1) body.addView(chatEmptyHint());
    scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
    return scroll;
  }

  private View chatRow(final ConversationStore.Chat c) {
    String name = c.name == null ? "" : c.name;
    String preview = c.preview == null ? "" : c.preview;

    LinearLayout row = new LinearLayout(getActivity());
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(dp(12), dp(10), dp(12), dp(10));
    row.setBackground(shape(pale, 16));
    row.setContentDescription(name + "，会话");
    row.setOnClickListener(v -> openConversation(c.roomId, name, c.password));

    row.addView(avatarView(name, 44), new LinearLayout.LayoutParams(dp(44), dp(44)));

    LinearLayout textCol = vertical();
    TextView label = text(name, 16, ink);
    label.setTypeface(null, Typeface.BOLD);
    label.setSingleLine(true);
    label.setEllipsize(TextUtils.TruncateAt.END);
    TextView summary = text(preview, 13, muted);
    summary.setSingleLine(true);
    summary.setEllipsize(TextUtils.TruncateAt.END);
    textCol.addView(label);
    textCol.addView(summary);
    LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, -2, 1f);
    textParams.leftMargin = dp(12);
    row.addView(textCol, textParams);

    LinearLayout right = vertical();
    right.setGravity(Gravity.END);
    TextView when = text(timeLabel(c.time), 11, muted);
    when.setGravity(Gravity.END);
    right.addView(when);
    if (c.unread > 0) {
      TextView badge = text(c.unread > 99 ? "99+" : String.valueOf(c.unread), 11,
          nightMode ? 0xff201b17 : Color.WHITE);
      badge.setGravity(Gravity.CENTER);
      badge.setTypeface(null, Typeface.BOLD);
      badge.setMinWidth(dp(20));
      badge.setPadding(dp(6), dp(1), dp(6), dp(1));
      badge.setBackground(shape(green, 11));
      LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-2, -2);
      badgeParams.topMargin = dp(4);
      badgeParams.gravity = Gravity.END;
      right.addView(badge, badgeParams);
    }
    LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(-2, -2);
    rightParams.leftMargin = dp(8);
    row.addView(right, rightParams);
    return row;
  }

  private View chatEmptyHint() {
    LinearLayout box = vertical();
    box.setGravity(Gravity.CENTER_HORIZONTAL);
    box.setPadding(dp(12), dp(28), dp(12), dp(8));
    TextView title = text("还没有好友会话", 15, ink);
    title.setGravity(Gravity.CENTER);
    box.addView(title);
    TextView hint = text("点右上角 ＋ 添加好友，或到「联系人」粘贴好友码。", 13, muted);
    hint.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.topMargin = dp(4);
    box.addView(hint, p);
    return box;
  }

  // ---------------------------------------------------------------- 联系人 tab

  private View buildContactsPage() {
    ScrollView scroll = new ScrollView(getActivity());
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout body = vertical();
    body.setPadding(dp(12), dp(10), dp(12), dp(16));

    LinearLayout actions = new LinearLayout(getActivity());
    actions.setOrientation(LinearLayout.HORIZONTAL);
    Button addFriend = button("添加好友", this::addFriendDialog);
    Button myCode = button("我的好友码", this::myCodeDialog);
    for (Button b : new Button[] {addFriend, myCode}) {
      b.setGravity(Gravity.CENTER);
      b.setBackground(shape(pale, 14));
    }
    LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, dp(44), 1f);
    first.rightMargin = dp(8);
    actions.addView(addFriend, first);
    actions.addView(myCode, new LinearLayout.LayoutParams(0, dp(44), 1f));
    body.addView(actions);

    TextView section = text("好友", 12, muted);
    section.setPadding(dp(4), dp(18), 0, dp(6));
    body.addView(section);

    List<ConversationStore.Friend> friends = store.friends();
    if (friends == null) friends = new ArrayList<>();
    if (friends.isEmpty()) {
      body.addView(contactsEmptyHint());
    } else {
      for (ConversationStore.Friend friend : friends) body.addView(friendRow(friend), rowParams());
    }
    scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
    return scroll;
  }

  private View contactsEmptyHint() {
    LinearLayout box = vertical();
    box.setGravity(Gravity.CENTER_HORIZONTAL);
    box.setPadding(dp(12), dp(28), dp(12), dp(8));
    TextView title = text("还没有好友", 15, ink);
    title.setGravity(Gravity.CENTER);
    box.addView(title);
    TextView hint = text("点「添加好友」粘贴好友码，或在「我的」里分享你的好友码。", 13, muted);
    hint.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.topMargin = dp(4);
    box.addView(hint, p);
    return box;
  }

  private static String friendName(ConversationStore.Friend f) {
    if (f.note != null && !f.note.trim().isEmpty()) return f.note;
    return f.name == null ? "" : f.name;
  }

  private View friendRow(final ConversationStore.Friend f) {
    String name = friendName(f);
    LinearLayout row = new LinearLayout(getActivity());
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(dp(12), dp(10), dp(12), dp(10));
    row.setBackground(shape(pale, 16));
    row.setContentDescription(name + "，好友");
    row.setOnClickListener(v -> openConversation(f.roomId, name, f.password));
    row.setOnLongClickListener(
        v -> {
          friendMenu(f);
          return true;
        });

    row.addView(avatarView(name, 44), new LinearLayout.LayoutParams(dp(44), dp(44)));
    LinearLayout textCol = vertical();
    TextView label = text(name, 16, ink);
    label.setTypeface(null, Typeface.BOLD);
    label.setSingleLine(true);
    label.setEllipsize(TextUtils.TruncateAt.END);
    textCol.addView(label);
    textCol.addView(text("好友", 12, muted));
    LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, -2, 1f);
    textParams.leftMargin = dp(12);
    row.addView(textCol, textParams);
    return row;
  }

  private void friendMenu(final ConversationStore.Friend f) {
    if (getActivity() == null) return;
    new AlertDialog.Builder(getActivity())
        .setTitle(friendName(f))
        .setItems(
            new String[] {"设置备注", "删除好友"},
            (d, w) -> {
              if (w == 0) friendNoteDialog(f);
              else confirmRemoveFriend(f);
            })
        .show();
  }

  private void friendNoteDialog(final ConversationStore.Friend f) {
    if (getActivity() == null) return;
    EditText note = field("备注名（留空则显示原名）", false);
    note.setText(f.note == null ? "" : f.note);
    note.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
    LinearLayout body = dialogContent("好友备注", "设置备注", "备注只保存在这台手机上。");
    addDialogField(body, "备注名", note);
    final AlertDialog d =
        new AlertDialog.Builder(getActivity())
            .setView(body)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .create();
    d.setOnShowListener(
        x ->
            d.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      store.setFriendNote(f.roomId, note.getText().toString().trim());
                      d.dismiss();
                      toast("已保存备注");
                      refresh();
                    }));
    showDialog(d);
  }

  private void confirmRemoveFriend(final ConversationStore.Friend f) {
    if (getActivity() == null) return;
    new AlertDialog.Builder(getActivity())
        .setTitle("删除好友")
        .setMessage("确定删除好友「" + friendName(f) + "」？")
        .setPositiveButton(
            "删除",
            (d, w) -> {
              store.removeFriend(f.roomId);
              toast("已删除好友");
              refresh();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  // ---------------------------------------------------------------- 我的 tab

  private View buildMePage() {
    ScrollView scroll = new ScrollView(getActivity());
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout body = vertical();
    body.setGravity(Gravity.CENTER_HORIZONTAL);
    body.setPadding(dp(24), dp(28), dp(24), dp(24));

    String nickname = store.nickname() == null ? "" : store.nickname().trim();
    String shownName = nickname.isEmpty() ? "未设置昵称" : nickname;

    TextView avatar = avatarView(nickname.isEmpty() ? "我" : nickname, 76);
    body.addView(avatar, new LinearLayout.LayoutParams(dp(76), dp(76)));

    TextView nameView = text(shownName, 20, ink);
    nameView.setTypeface(null, Typeface.BOLD);
    nameView.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
    nameParams.topMargin = dp(12);
    body.addView(nameView, nameParams);

    String identity = store.identity() == null ? "" : store.identity();
    String idLabel = identity.isEmpty()
        ? "ID #--------"
        : "ID #" + identity.substring(0, Math.min(8, identity.length()));
    TextView idView = text(idLabel, 12, muted);
    idView.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams idParams = new LinearLayout.LayoutParams(-1, -2);
    idParams.topMargin = dp(4);
    body.addView(idView, idParams);

    Button rename = wideButton("修改昵称", this::nicknameDialog);
    Button myCode = wideButton("我的好友码", this::myCodeDialog);
    Button about = wideButton("关于", this::aboutDialog);
    LinearLayout.LayoutParams renameParams = new LinearLayout.LayoutParams(-1, dp(48));
    renameParams.topMargin = dp(10);
    body.addView(rename, renameParams);
    LinearLayout.LayoutParams myCodeParams = new LinearLayout.LayoutParams(-1, dp(48));
    myCodeParams.topMargin = dp(10);
    body.addView(myCode, myCodeParams);
    LinearLayout.LayoutParams aboutParams = new LinearLayout.LayoutParams(-1, dp(48));
    aboutParams.topMargin = dp(10);
    body.addView(about, aboutParams);

    scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
    return scroll;
  }

  private Button wideButton(String label, Runnable action) {
    Button b = button(label, action);
    b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    b.setPadding(dp(16), 0, dp(16), 0);
    b.setBackground(shape(pale, 14));
    return b;
  }

  private void nicknameDialog() {
    if (getActivity() == null) return;
    final String current = store.nickname() == null ? "" : store.nickname();
    EditText name = field("昵称（最多 32 字）", false);
    name.setText(current);
    name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(32)});
    LinearLayout body = dialogContent("保存在本机", "修改昵称", "");
    addDialogField(body, "昵称", name);
    final AlertDialog d =
        new AlertDialog.Builder(getActivity())
            .setView(body)
            .setPositiveButton("保存昵称", null)
            .setNegativeButton("取消", null)
            .create();
    d.setOnShowListener(
        x ->
            d.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      final String value = name.getText().toString().trim();
                      if (value.isEmpty()) {
                        name.setError("请填写昵称");
                        return;
                      }
                      d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                      task(
                          () -> net.api("/api/session", new JSONObject().put("nickname", value)),
                          result -> {
                            JSONObject j = (JSONObject) result;
                            store.setNickname(value);
                            if (!j.optString("id", "").isEmpty())
                              store.setIdentity(j.optString("id", ""));
                            d.dismiss();
                            toast("昵称已更新");
                            refresh();
                          },
                          error -> {
                            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                            toast(error.getMessage() == null ? "修改昵称失败" : error.getMessage());
                          });
                    }));
    showDialog(d);
  }

  private void aboutDialog() {
    if (getActivity() == null) return;
    new AlertDialog.Builder(getActivity())
        .setTitle("关于轻聊")
        .setMessage(
            "轻聊 " + BuildConfig.VERSION_NAME + "\n\n好友通讯录 · 好友码 · 会话列表\n好友资料只保存在这台手机上。")
        .setPositiveButton("好的", null)
        .show();
  }

  // ---------------------------------------------------------------- 好友码

  private static String randomPassword(int length) {
    final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    SecureRandom random = new SecureRandom();
    StringBuilder sb = new StringBuilder(length);
    for (int i = 0; i < length; i++) sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
    return sb.toString();
  }

  private void myCodeDialog() {
    if (getActivity() == null) return;
    String nick = store.nickname() == null ? "" : store.nickname().trim();
    if (nick.isEmpty()) {
      toast("请先设置昵称");
      nicknameDialog();
      return;
    }
    final String nickname = nick;
    final String roomName = nickname + " 的好友房";
    task(
        () -> {
          String pwd = randomPassword(16);
          JSONObject req = new JSONObject();
          req.put("name", roomName);
          req.put("password", pwd);
          JSONObject room = net.api("/api/rooms", req);
          String id = room.optString("id", "");
          if (id.isEmpty()) throw new IOException("服务器没有返回房号");
          return new Object[] {id, roomName, pwd, FriendCode.encode(id, nickname, pwd)};
        },
        value -> {
          Object[] parts = (Object[]) value;
          String id = (String) parts[0];
          String name = (String) parts[1];
          String pwd = (String) parts[2];
          String code = (String) parts[3];
          store.touchRoom(id, name, pwd);
          refresh();
          showFriendCode(code);
        });
  }

  private void showFriendCode(final String code) {
    LinearLayout body = dialogContent("好友码", "我的好友码",
        "把好友码发给对方，对方在「联系人 → 添加好友」里粘贴即可。");
    TextView codeView = text(code, 15, ink);
    codeView.setTypeface(Typeface.MONOSPACE);
    codeView.setTextIsSelectable(true);
    codeView.setPadding(dp(14), dp(12), dp(14), dp(12));
    codeView.setBackground(shape(chip, 14));
    body.addView(codeView, new LinearLayout.LayoutParams(-1, -2));
    final AlertDialog d =
        new AlertDialog.Builder(getActivity())
            .setView(body)
            .setPositiveButton("复制好友码", null)
            .setNegativeButton("关闭", null)
            .create();
    d.setOnShowListener(
        x ->
            d.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      copyText("好友码", code);
                      toast("好友码已复制");
                    }));
    showDialog(d);
  }

  private void copyText(String label, String value) {
    if (getActivity() == null) return;
    ClipboardManager cm =
        (ClipboardManager) getActivity().getSystemService(Context.CLIPBOARD_SERVICE);
    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, value));
  }

  private void addFriendDialog() {
    if (getActivity() == null) return;
    LinearLayout body = dialogContent("好友码", "添加好友", "粘贴好友码，双方即可进入同一个好友房。");
    EditText input = field("好友码（QLF1.…）", false);
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(4096)});
    addDialogField(body, "好友码", input);
    final AlertDialog d =
        new AlertDialog.Builder(getActivity())
            .setView(body)
            .setPositiveButton("添加", null)
            .setNegativeButton("取消", null)
            .create();
    d.setOnShowListener(
        x ->
            d.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      FriendCode.Parsed parsed;
                      try {
                        parsed = FriendCode.parse(input.getText().toString());
                      } catch (IllegalArgumentException e) {
                        input.setError(e.getMessage() == null ? "好友码无效" : e.getMessage());
                        return;
                      }
                      d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                      task(
                          () ->
                              net.api(
                                  "/api/r/" + parsed.roomId + "/join",
                                  new JSONObject().put("password", parsed.password)),
                          value -> {
                            store.addFriend(parsed.roomId, parsed.name, parsed.password);
                            d.dismiss();
                            toast("已添加好友");
                            refresh();
                          },
                          error -> {
                            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                            toast(error.getMessage() == null ? "添加好友失败" : error.getMessage());
                          });
                    }));
    showDialog(d);
  }

  // ---------------------------------------------------------------- ＋ 菜单

  private void showPlusMenu() {
    if (getActivity() == null) return;
    new AlertDialog.Builder(getActivity())
        .setTitle("新建")
        .setItems(
            new String[] {"创建私人房间", "通过房号加入", "添加好友"},
            (d, w) -> {
              if (w == 0) createRoomDialog();
              else if (w == 1) joinRoomDialog();
              else addFriendDialog();
            })
        .show();
  }

  private void createRoomDialog() {
    if (getActivity() == null) return;
    LinearLayout body = dialogContent("仅凭口令进入", "创建私人房间", "");
    final EditText name = field("房间名称", false);
    final EditText pw = field("房间口令（至少 8 位）", true);
    name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
    pw.setFilters(new InputFilter[] {new InputFilter.LengthFilter(128)});
    addDialogField(body, "房间名称", name);
    addDialogField(body, "房间口令", pw);
    final AlertDialog d =
        new AlertDialog.Builder(getActivity())
            .setView(body)
            .setPositiveButton("创建", null)
            .setNegativeButton("取消", null)
            .create();
    d.setOnShowListener(
        x ->
            d.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      final String roomName = name.getText().toString().trim();
                      final String password = pw.getText().toString();
                      if (roomName.isEmpty()) {
                        name.setError("请填写房间名称");
                        return;
                      }
                      if (password.length() < 8) {
                        pw.setError("房间口令至少 8 个字符");
                        return;
                      }
                      d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                      task(
                          () ->
                              net.api(
                                  "/api/rooms",
                                  new JSONObject().put("name", roomName).put("password", password)),
                          value -> {
                            JSONObject r = (JSONObject) value;
                            String id = r.optString("id", "");
                            if (id.isEmpty()) throw new IOException("服务器没有返回房号");
                            String finalName = r.optString("name", roomName);
                            store.touchRoom(id, finalName, password);
                            d.dismiss();
                            openConversation(id, finalName, password);
                          },
                          error -> {
                            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                            toast(error.getMessage() == null ? "创建房间失败" : error.getMessage());
                          });
                    }));
    showDialog(d);
  }

  private void joinRoomDialog() {
    if (getActivity() == null) return;
    LinearLayout body = dialogContent("私人房间", "通过房号加入", "");
    final EditText rid = field("房号", false);
    final EditText pw = field("房间口令", true);
    rid.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
    pw.setFilters(new InputFilter[] {new InputFilter.LengthFilter(128)});
    addDialogField(body, "房号", rid);
    addDialogField(body, "房间口令", pw);
    final AlertDialog d =
        new AlertDialog.Builder(getActivity())
            .setView(body)
            .setPositiveButton("加入房间", null)
            .setNegativeButton("取消", null)
            .create();
    d.setOnShowListener(
        x ->
            d.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      final String target = rid.getText().toString().trim();
                      if (!target.matches("[A-Za-z0-9-]{1,80}")) {
                        rid.setError("房号格式不正确");
                        return;
                      }
                      final String password = pw.getText().toString();
                      if (password.isEmpty()) {
                        pw.setError("请填写房间口令");
                        return;
                      }
                      d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                      task(
                          () ->
                              net.api(
                                  "/api/r/" + target + "/join",
                                  new JSONObject().put("password", password)),
                          value -> {
                            JSONObject r = (JSONObject) value;
                            String name = r.optString("name", target);
                            store.touchRoom(target, name, password);
                            d.dismiss();
                            openConversation(target, name, password);
                          },
                          error -> {
                            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                            toast(error.getMessage() == null ? "加入房间失败" : error.getMessage());
                          });
                    }));
    showDialog(d);
  }
}
