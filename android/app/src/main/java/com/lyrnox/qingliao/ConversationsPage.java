package com.lyrnox.qingliao;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** 0.5.0 会话列表页：搜索 + 筛选 + 长按管理 + 未读。 */
final class ConversationsPage {
  private final HomeFragment host;
  private final LinearLayout root;
  private final ListView list;
  private final TextView emptyTitle, emptyHint;
  private final TextView filterAll, filterUnread, filterRoom;
  private final ArrayList<ConversationStore.Chat> items = new ArrayList<>();
  private final Adapter adapter = new Adapter();
  private int filter = 0; // 0 全部, 1 未读, 2 房间
  private String query = "";

  ConversationsPage(HomeFragment host) {
    this.host = host;
    Context ctx = host.pageContext();
    UiKit.Colors c = UiKit.colors(ctx);
    root = new LinearLayout(ctx);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(c.bg);

    LinearLayout filters = new LinearLayout(ctx);
    filters.setOrientation(LinearLayout.HORIZONTAL);
    filters.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 6), UiKit.dp(ctx, 12), UiKit.dp(ctx, 4));
    filterAll = chip(ctx, "全部", 0);
    filterUnread = chip(ctx, "未读", 1);
    filterRoom = chip(ctx, "房间", 2);
    filters.addView(filterAll, weighted());
    filters.addView(filterUnread, weighted());
    filters.addView(filterRoom, weighted());
    root.addView(filters);

    list = new ListView(ctx);
    list.setDivider(null);
    list.setDividerHeight(0);
    list.setBackgroundColor(c.surface);
    list.setAdapter(adapter);
    root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

    LinearLayout emptyBox = new LinearLayout(ctx);
    emptyBox.setOrientation(LinearLayout.VERTICAL);
    emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
    emptyBox.setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 40), UiKit.dp(ctx, 24), 0);
    emptyTitle = UiKit.text(ctx, "", 16, c.ink);
    emptyTitle.setGravity(Gravity.CENTER);
    emptyTitle.setTypeface(null, Typeface.BOLD);
    emptyHint = UiKit.text(ctx, "", 13, c.muted);
    emptyHint.setGravity(Gravity.CENTER);
    emptyBox.addView(emptyTitle);
    LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
    hp.topMargin = UiKit.dp(ctx, 6);
    emptyBox.addView(emptyHint, hp);
    root.addView(emptyBox, new LinearLayout.LayoutParams(-1, -2));
    refresh();
  }

  private LinearLayout.LayoutParams weighted() {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, UiKit.dp(host.pageContext(), 34), 1f);
    p.setMargins(UiKit.dp(host.pageContext(), 3), 0, UiKit.dp(host.pageContext(), 3), 0);
    return p;
  }

  private TextView chip(Context ctx, String label, int index) {
    UiKit.Colors c = UiKit.colors(ctx);
    TextView v = UiKit.text(ctx, label, 13, c.muted);
    v.setGravity(Gravity.CENTER);
    v.setBackground(UiKit.rounded(ctx, c.surfaceAlt, 14));
    v.setContentDescription("筛选：" + label);
    v.setOnClickListener(x -> { filter = index; refresh(); });
    return v;
  }

  View view() { return root; }

  void onQuery(String value) { query = value == null ? "" : value.trim(); refresh(); }

  void refresh() {
    if (host.pageContext() == null) return;
    Context ctx = host.pageContext();
    UiKit.Colors c = UiKit.colors(ctx);
    List<ConversationStore.Chat> all = host.pageStore().chats();
    items.clear();
    String q = query.toLowerCase();
    for (ConversationStore.Chat chat : all) {
      if (filter == 1 && chat.unread <= 0) continue;
      if (filter == 2 && !"room".equals(chat.kind)) continue;
      if (!q.isEmpty()) {
        String hay = (chat.name + " " + chat.preview).toLowerCase();
        if (!hay.contains(q)) continue;
      }
      items.add(chat);
    }
    adapter.notifyDataSetChanged();
    filterAll.setTextColor(filter == 0 ? c.accent : c.muted);
    filterUnread.setTextColor(filter == 1 ? c.accent : c.muted);
    filterRoom.setTextColor(filter == 2 ? c.accent : c.muted);
    filterAll.setTypeface(null, filter == 0 ? Typeface.BOLD : Typeface.NORMAL);
    filterUnread.setTypeface(null, filter == 1 ? Typeface.BOLD : Typeface.NORMAL);
    filterRoom.setTypeface(null, filter == 2 ? Typeface.BOLD : Typeface.NORMAL);
    if (items.isEmpty()) {
      list.setVisibility(View.GONE);
      if (!q.isEmpty()) {
        emptyTitle.setText("没有找到会话");
        emptyHint.setText("换一个关键词试试。");
      } else if (filter == 1) {
        emptyTitle.setText("没有未读消息");
        emptyHint.setText("所有会话都看过了。");
      } else if (filter == 2) {
        emptyTitle.setText("还没有房间");
        emptyHint.setText("点右上角 ＋ 创建私人房间或加入。");
      } else {
        emptyTitle.setText("还没有会话");
        emptyHint.setText("点右上角 ＋ 添加好友，或到「联系人」粘贴好友码。");
      }
      emptyTitle.setVisibility(View.VISIBLE);
      emptyHint.setVisibility(View.VISIBLE);
    } else {
      list.setVisibility(View.VISIBLE);
      emptyTitle.setVisibility(View.GONE);
      emptyHint.setVisibility(View.GONE);
    }
  }

  private final class Adapter extends BaseAdapter {
    public int getCount() { return items.size(); }
    public Object getItem(int i) { return items.get(i); }
    public long getItemId(int i) { return i; }

    public View getView(int position, View convertView, ViewGroup parent) {
      Context ctx = host.pageContext();
      UiKit.Colors c = UiKit.colors(ctx);
      ConversationStore.Chat chat = items.get(position);

      LinearLayout outer = new LinearLayout(ctx);
      outer.setOrientation(LinearLayout.VERTICAL);
      outer.setBackgroundColor(c.surface);

      LinearLayout row = new LinearLayout(ctx);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
      row.setContentDescription(chat.name + "，会话");

      TextView avatar = UiKit.avatar(ctx, chat.name, chat.roomId, 48);
      row.addView(avatar, new LinearLayout.LayoutParams(UiKit.dp(ctx, 48), UiKit.dp(ctx, 48)));

      LinearLayout col = new LinearLayout(ctx);
      col.setOrientation(LinearLayout.VERTICAL);
      LinearLayout.LayoutParams colp = new LinearLayout.LayoutParams(0, -2, 1f);
      colp.leftMargin = UiKit.dp(ctx, 12);
      row.addView(col, colp);

      TextView name = UiKit.text(ctx, chat.name == null ? "" : chat.name, 16, c.ink);
      name.setTypeface(null, Typeface.BOLD);
      name.setSingleLine(true);
      name.setEllipsize(TextUtils.TruncateAt.END);
      col.addView(name);

      String preview = chat.preview == null || chat.preview.isEmpty()
          ? (("lobby".equals(chat.kind)) ? "公开大厅 · 所有在线的人" : "暂无消息")
          : chat.preview;
      TextView pv = UiKit.text(ctx, preview, 13, c.muted);
      pv.setSingleLine(true);
      pv.setEllipsize(TextUtils.TruncateAt.END);
      col.addView(pv);

      LinearLayout right = new LinearLayout(ctx);
      right.setOrientation(LinearLayout.VERTICAL);
      right.setGravity(Gravity.END);
      TextView time = UiKit.text(ctx, UiKit.timeLabel(chat.time), 11, c.muted);
      time.setGravity(Gravity.END);
      right.addView(time);
      if (chat.unread > 0) {
        TextView badge = UiKit.badge(ctx, chat.unread, c);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.topMargin = UiKit.dp(ctx, 4);
        bp.gravity = Gravity.END;
        right.addView(badge, bp);
      }
      LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
      rp.leftMargin = UiKit.dp(ctx, 8);
      row.addView(right, rp);

      outer.addView(row);
      View sep = UiKit.divider(ctx, c.line);
      LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 1);
      sp.leftMargin = UiKit.dp(ctx, 74);
      outer.addView(sep, sp);

      row.setOnClickListener(v -> host.openConversation(chat.roomId, chat.name, chat.password));
      row.setOnLongClickListener(v -> { showMenu(chat); return true; });
      return outer;
    }
  }

  private void showMenu(final ConversationStore.Chat chat) {
    boolean isLobby = "lobby".equals(chat.kind);
    if (isLobby) {
      host.pageToast("公共大厅始终置顶");
      return;
    }
    String[] labels = new String[] {
      chat.pinned ? "取消置顶" : "置顶会话",
      chat.muted ? "取消免打扰" : "消息免打扰",
      "标记为已读",
      chat.archived ? "取消归档" : "归档会话",
      "删除会话"
    };
    new AlertDialog.Builder(host.pageContext())
        .setTitle(chat.name)
        .setItems(labels, (d, which) -> {
          ConversationStore s = host.pageStore();
          switch (which) {
            case 0: s.setPinned(chat.roomId, !chat.pinned); break;
            case 1: s.setMuted(chat.roomId, !chat.muted); break;
            case 2: s.markRead(chat.roomId); break;
            case 3: s.setArchived(chat.roomId, !chat.archived); break;
            default:
              new AlertDialog.Builder(host.pageContext())
                  .setTitle("删除会话")
                  .setMessage("删除本地会话记录？不会删除服务器上的消息。")
                  .setPositiveButton("删除", (dd, w) -> { s.removeConversation(chat.roomId); host.refreshHome(); })
                  .setNegativeButton("取消", null).show();
              break;
          }
          host.refreshHome();
        })
        .show();
  }
}
