package com.lyrnox.qingliao;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import org.json.JSONObject;

/** 0.5.0 我的/设置页：资料、昵称、好友码、归档、数据管理。 */
final class ProfilePage {
  private final HomeFragment host;
  private final ScrollView scroll;
  private final LinearLayout body;

  ProfilePage(HomeFragment host) {
    this.host = host;
    Context ctx = host.pageContext();
    UiKit.Colors c = UiKit.colors(ctx);
    scroll = new ScrollView(ctx);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.setBackgroundColor(c.bg);
    body = new LinearLayout(ctx);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(UiKit.dp(ctx, 16), UiKit.dp(ctx, 16), UiKit.dp(ctx, 16), UiKit.dp(ctx, 24));
    scroll.addView(body);
    refresh();
  }

  View view() { return scroll; }

  void onQuery(String value) {}

  void refresh() {
    if (host.pageContext() == null) return;
    Context ctx = host.pageContext();
    UiKit.Colors c = UiKit.colors(ctx);
    ConversationStore s = host.pageStore();
    body.removeAllViews();

    String nick = s.nickname() == null ? "" : s.nickname().trim();
    String shown = nick.isEmpty() ? "未设置昵称" : nick;

    LinearLayout hero = new LinearLayout(ctx);
    hero.setOrientation(LinearLayout.VERTICAL);
    hero.setGravity(Gravity.CENTER_HORIZONTAL);
    hero.addView(UiKit.avatar(ctx, nick.isEmpty() ? "我" : nick, s.identity(), 76),
        new LinearLayout.LayoutParams(UiKit.dp(ctx, 76), UiKit.dp(ctx, 76)));
    TextView name = UiKit.text(ctx, shown, 21, c.ink);
    name.setTypeface(null, Typeface.BOLD);
    name.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
    np.topMargin = UiKit.dp(ctx, 10);
    hero.addView(name, np);
    String identity = s.identity() == null ? "" : s.identity();
    String idText = identity.isEmpty() ? "ID #--------" : "ID #" + identity.substring(0, Math.min(8, identity.length()));
    TextView idView = UiKit.text(ctx, idText + "  ·  点击复制", 12, c.muted);
    idView.setGravity(Gravity.CENTER);
    idView.setPadding(0, UiKit.dp(ctx, 6), 0, 0);
    idView.setOnClickListener(v -> copy(ctx, "轻聊 ID", idText.replace("  ·  点击复制", "")));
    hero.addView(idView);
    body.addView(hero, new LinearLayout.LayoutParams(-1, -2));

    LinearLayout stats = new LinearLayout(ctx);
    stats.setOrientation(LinearLayout.HORIZONTAL);
    stats.setPadding(0, UiKit.dp(ctx, 14), 0, UiKit.dp(ctx, 8));
    stats.addView(stat(ctx, "好友", s.friendCount() + ""), weighted(ctx));
    stats.addView(stat(ctx, "未读", s.totalUnread() + ""), weighted(ctx));
    stats.addView(stat(ctx, "归档", s.archivedChats().size() + ""), weighted(ctx));
    body.addView(stats);

    section(ctx, "账号");
    row(ctx, "修改昵称", nick.isEmpty() ? "设置一个昵称开始聊天" : "当前：" + nick, this::nicknameDialog);
    row(ctx, "我的好友码", "生成一次，长期复用（不再重复建房）", () -> host.showFriendCode());

    section(ctx, "会话");
    row(ctx, "归档会话", "查看或恢复已归档的会话", this::archivedDialog);
    row(ctx, "全部标为已读", "把全部未读计数清零", () -> {
      for (ConversationStore.Chat chat : s.chats()) s.markRead(chat.roomId);
      host.refreshHome();
      host.pageToast("已全部标为已读");
    });
    row(ctx, "清理本地会话", "只删本地记录，不动服务器消息", this::clearLocalDialog);

    section(ctx, "关于");
    row(ctx, "轻聊 Android " + BuildConfig.VERSION_NAME, "原生客户端 · 后端沿用 cloudflare-anon-chat", this::aboutDialog);
    TextView tail = UiKit.text(ctx, "匿名不等于端到端加密。好友资料只保存在这台手机上，换设备需重新添加好友码。", 12, c.muted);
    tail.setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 16), 0, 0);
    body.addView(tail);
  }

  private LinearLayout.LayoutParams weighted(Context ctx) {
    return new LinearLayout.LayoutParams(0, -2, 1f);
  }

  private LinearLayout stat(Context ctx, String label, String value) {
    UiKit.Colors c = UiKit.colors(ctx);
    LinearLayout box = new LinearLayout(ctx);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setGravity(Gravity.CENTER);
    box.setBackground(UiKit.rounded(ctx, c.surface, 14));
    box.setPadding(0, UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 10));
    TextView v = UiKit.text(ctx, value, 18, c.accent);
    v.setTypeface(null, Typeface.BOLD);
    v.setGravity(Gravity.CENTER);
    TextView l = UiKit.text(ctx, label, 11, c.muted);
    l.setGravity(Gravity.CENTER);
    box.addView(v);
    box.addView(l);
    return box;
  }

  private void section(Context ctx, String title) {
    TextView t = UiKit.text(ctx, title, 12, UiKit.colors(ctx).muted);
    t.setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 18), 0, UiKit.dp(ctx, 6));
    body.addView(t);
  }

  private void row(Context ctx, String title, String sub, Runnable action) {
    UiKit.Colors c = UiKit.colors(ctx);
    LinearLayout row = new LinearLayout(ctx);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setBackground(UiKit.rounded(ctx, c.surface, 14));
    row.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 12), UiKit.dp(ctx, 12), UiKit.dp(ctx, 12));
    row.setContentDescription(title);
    LinearLayout col = new LinearLayout(ctx);
    col.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
    row.addView(col, lp);
    TextView t = UiKit.text(ctx, title, 15, c.ink);
    t.setTypeface(null, Typeface.BOLD);
    col.addView(t);
    if (sub != null && !sub.isEmpty()) col.addView(UiKit.text(ctx, sub, 12, c.muted));
    TextView arrow = UiKit.text(ctx, "›", 20, c.muted);
    row.addView(arrow);
    row.setOnClickListener(v -> action.run());
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
    params.topMargin = UiKit.dp(ctx, 6);
    body.addView(row, params);
  }

  private void nicknameDialog() {
    Context ctx = host.pageContext();
    final EditText input = new EditText(ctx);
    input.setSingleLine(true);
    input.setText(host.pageStore().nickname());
    input.setHint("昵称（最多 32 字）");
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(32)});
    new AlertDialog.Builder(ctx).setTitle("修改昵称").setView(input)
        .setPositiveButton("保存", (d, w) -> {
          final String value = input.getText().toString().trim();
          if (value.isEmpty()) { host.pageToast("请填写昵称"); return; }
          host.runPageTask(
              () -> host.pageNet().api("/api/session", new JSONObject().put("nickname", value)),
              result -> {
                JSONObject j = (JSONObject) result;
                host.pageStore().setNickname(value);
                if (!j.optString("id", "").isEmpty()) host.pageStore().setIdentity(j.optString("id", ""));
                host.pageToast("昵称已更新");
                host.refreshHome();
              },
              error -> host.pageToast(error.getMessage() == null ? "修改昵称失败" : error.getMessage()));
        })
        .setNegativeButton("取消", null).show();
  }

  private void archivedDialog() {
    final Context ctx = host.pageContext();
    final List<ConversationStore.Chat> archived = host.pageStore().archivedChats();
    if (archived.isEmpty()) { host.pageToast("没有已归档的会话"); return; }
    String[] labels = new String[archived.size()];
    for (int i = 0; i < archived.size(); i++) labels[i] = archived.get(i).name + "  ·  点击恢复";
    new AlertDialog.Builder(ctx).setTitle("归档会话").setItems(labels, (d, w) -> {
      host.pageStore().setArchived(archived.get(w).roomId, false);
      host.pageToast("已恢复「" + archived.get(w).name + "」");
      host.refreshHome();
    }).setNegativeButton("关闭", null).show();
  }

  private void clearLocalDialog() {
    new AlertDialog.Builder(host.pageContext())
        .setTitle("清理本地会话")
        .setMessage("只删除本机保存的最近会话与未读，不影响好友通讯录，也不删除服务器消息。")
        .setPositiveButton("清理", (d, w) -> {
          for (ConversationStore.Chat chat : host.pageStore().chats()) {
            if (!"lobby".equals(chat.kind) && !"friend".equals(chat.kind)) {
              host.pageStore().removeConversation(chat.roomId);
            }
          }
          host.refreshHome();
          host.pageToast("已清理本地会话");
        })
        .setNegativeButton("取消", null).show();
  }

  private void aboutDialog() {
    new AlertDialog.Builder(host.pageContext())
        .setTitle("关于轻聊")
        .setMessage("轻聊 " + BuildConfig.VERSION_NAME + "\n\n好友通讯录 · 好友码 · 会话列表\n好友资料只保存在这台手机上。\n匿名不等于端到端加密，服务端会保存聊天内容。")
        .setPositiveButton("好的", null).show();
  }

  private static void copy(Context ctx, String label, String value) {
    ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, value));
  }
}
