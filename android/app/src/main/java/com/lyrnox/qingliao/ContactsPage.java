package com.lyrnox.qingliao;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** 0.5.0 联系人页：好友通讯录、搜索、备注、置顶、删除。 */
final class ContactsPage {
  private final HomeFragment host;
  private final LinearLayout root;
  private final ListView list;
  private final TextView countView, emptyTitle, emptyHint;
  private final ArrayList<ConversationStore.Friend> items = new ArrayList<>();
  private final Adapter adapter = new Adapter();
  private String query = "";

  ContactsPage(HomeFragment host) {
    this.host = host;
    Context ctx = host.pageContext();
    UiKit.Colors c = UiKit.colors(ctx);
    root = new LinearLayout(ctx);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(c.bg);

    LinearLayout actions = new LinearLayout(ctx);
    actions.setOrientation(LinearLayout.HORIZONTAL);
    actions.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 8), UiKit.dp(ctx, 12), UiKit.dp(ctx, 8));
    TextView add = UiKit.text(ctx, "＋ 添加好友", 14, c.accent);
    add.setGravity(Gravity.CENTER);
    add.setBackground(UiKit.rounded(ctx, c.accentSoft, 18));
    add.setPadding(0, UiKit.dp(ctx, 11), 0, UiKit.dp(ctx, 11));
    add.setContentDescription("添加好友");
    add.setOnClickListener(v -> host.showAddFriend());
    TextView mine = UiKit.text(ctx, "我的好友码", 14, c.accent);
    mine.setGravity(Gravity.CENTER);
    mine.setBackground(UiKit.rounded(ctx, c.accentSoft, 18));
    mine.setPadding(0, UiKit.dp(ctx, 11), 0, UiKit.dp(ctx, 11));
    mine.setContentDescription("我的好友码");
    mine.setOnClickListener(v -> host.showFriendCode());
    LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -2, 1f);
    lp1.rightMargin = UiKit.dp(ctx, 8);
    actions.addView(add, lp1);
    actions.addView(mine, new LinearLayout.LayoutParams(0, -2, 1f));
    root.addView(actions);

    countView = UiKit.text(ctx, "好友", 12, c.muted);
    countView.setPadding(UiKit.dp(ctx, 20), UiKit.dp(ctx, 4), UiKit.dp(ctx, 20), UiKit.dp(ctx, 6));
    root.addView(countView);

    list = new ListView(ctx);
    list.setDivider(null);
    list.setDividerHeight(0);
    list.setBackgroundColor(c.surface);
    list.setAdapter(adapter);
    root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

    LinearLayout empty = new LinearLayout(ctx);
    empty.setOrientation(LinearLayout.VERTICAL);
    empty.setGravity(Gravity.CENTER_HORIZONTAL);
    empty.setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 32), UiKit.dp(ctx, 24), 0);
    emptyTitle = UiKit.text(ctx, "还没有好友", 16, c.ink);
    emptyTitle.setTypeface(null, Typeface.BOLD);
    emptyTitle.setGravity(Gravity.CENTER);
    emptyHint = UiKit.text(ctx, "点「添加好友」粘贴好友码，或在「我的」里分享你的好友码。", 13, c.muted);
    emptyHint.setGravity(Gravity.CENTER);
    empty.addView(emptyTitle);
    LinearLayout.LayoutParams eh = new LinearLayout.LayoutParams(-1, -2);
    eh.topMargin = UiKit.dp(ctx, 6);
    empty.addView(emptyHint, eh);
    root.addView(empty, new LinearLayout.LayoutParams(-1, -2));
    refresh();
  }

  View view() { return root; }

  void onQuery(String value) { query = value == null ? "" : value.trim(); refresh(); }

  void refresh() {
    if (host.pageContext() == null) return;
    Context ctx = host.pageContext();
    UiKit.Colors c = UiKit.colors(ctx);
    List<ConversationStore.Friend> all = host.pageStore().friends();
    items.clear();
    String q = query.toLowerCase();
    for (ConversationStore.Friend f : all) {
      String name = displayName(f);
      String hay = (name + " " + f.name + " " + (f.lastText == null ? "" : f.lastText)).toLowerCase();
      if (!q.isEmpty() && !hay.contains(q)) continue;
      items.add(f);
    }
    countView.setText("好友 · " + all.size());
    adapter.notifyDataSetChanged();
    boolean empty = items.isEmpty();
    list.setVisibility(empty ? View.GONE : View.VISIBLE);
    emptyTitle.setVisibility(empty ? View.VISIBLE : View.GONE);
    emptyHint.setVisibility(empty ? View.VISIBLE : View.GONE);
    if (empty) {
      emptyTitle.setText(q.isEmpty() ? "还没有好友" : "没有找到好友");
      emptyHint.setText(q.isEmpty()
          ? "点「添加好友」粘贴好友码，或在「我的」里分享你的好友码。"
          : "换一个关键词试试。");
    }
  }

  private static String displayName(ConversationStore.Friend f) {
    if (f.note != null && !f.note.trim().isEmpty()) return f.note;
    return f.name == null ? "" : f.name;
  }

  private final class Adapter extends BaseAdapter {
    public int getCount() { return items.size(); }
    public Object getItem(int i) { return items.get(i); }
    public long getItemId(int i) { return i; }

    public View getView(int position, View convertView, ViewGroup parent) {
      Context ctx = host.pageContext();
      UiKit.Colors c = UiKit.colors(ctx);
      final ConversationStore.Friend f = items.get(position);
      String name = displayName(f);

      LinearLayout outer = new LinearLayout(ctx);
      outer.setOrientation(LinearLayout.VERTICAL);
      outer.setBackgroundColor(c.surface);
      LinearLayout row = new LinearLayout(ctx);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
      row.setContentDescription(name + "，好友");

      row.addView(UiKit.avatar(ctx, name, f.roomId, 48),
          new LinearLayout.LayoutParams(UiKit.dp(ctx, 48), UiKit.dp(ctx, 48)));
      LinearLayout col = new LinearLayout(ctx);
      col.setOrientation(LinearLayout.VERTICAL);
      LinearLayout.LayoutParams colp = new LinearLayout.LayoutParams(0, -2, 1f);
      colp.leftMargin = UiKit.dp(ctx, 12);
      row.addView(col, colp);
      TextView label = UiKit.text(ctx, name, 16, c.ink);
      label.setTypeface(null, Typeface.BOLD);
      label.setSingleLine(true);
      label.setEllipsize(TextUtils.TruncateAt.END);
      col.addView(label);
      String sub = f.lastText == null || f.lastText.isEmpty() ? "好友" : f.lastText;
      TextView pv = UiKit.text(ctx, sub, 13, c.muted);
      pv.setSingleLine(true);
      pv.setEllipsize(TextUtils.TruncateAt.END);
      col.addView(pv);
      if (f.unread > 0) {
        TextView badge = UiKit.badge(ctx, f.unread, c);
        row.addView(badge);
      }

      outer.addView(row);
      View sep = UiKit.divider(ctx, c.line);
      LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 1);
      sp.leftMargin = UiKit.dp(ctx, 74);
      outer.addView(sep, sp);

      row.setOnClickListener(v -> host.openConversation(f.roomId, name, f.password));
      row.setOnLongClickListener(v -> { showMenu(f); return true; });
      return outer;
    }
  }

  private void showMenu(final ConversationStore.Friend f) {
    final String name = displayName(f);
    String[] labels = new String[] {
      "设置备注", f.pinned ? "取消置顶" : "置顶会话", f.muted ? "取消免打扰" : "消息免打扰", "删除好友"
    };
    new AlertDialog.Builder(host.pageContext())
        .setTitle(name)
        .setItems(labels, (d, which) -> {
          ConversationStore s = host.pageStore();
          if (which == 0) noteDialog(f);
          else if (which == 1) { s.setPinned(f.roomId, !f.pinned); host.refreshHome(); }
          else if (which == 2) { s.setMuted(f.roomId, !f.muted); host.refreshHome(); }
          else new AlertDialog.Builder(host.pageContext()).setTitle("删除好友")
              .setMessage("确定删除好友「" + name + "」？不会被对方收到通知。")
              .setPositiveButton("删除", (dd, w) -> { s.removeFriend(f.roomId); host.refreshHome(); })
              .setNegativeButton("取消", null).show();
        }).show();
  }

  private void noteDialog(final ConversationStore.Friend f) {
    final Context ctx = host.pageContext();
    final EditText input = new EditText(ctx);
    input.setSingleLine(true);
    input.setText(f.note == null ? "" : f.note);
    input.setHint("备注名（留空则显示原名）");
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
    new AlertDialog.Builder(ctx).setTitle("设置备注").setView(input)
        .setPositiveButton("保存", (d, w) -> {
          host.pageStore().setFriendNote(f.roomId, input.getText().toString().trim());
          host.refreshHome();
        }).setNegativeButton("取消", null).show();
  }
}
