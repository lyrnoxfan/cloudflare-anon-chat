package com.lyrnox.qingliao;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Local friend address book and conversation list.
 *
 * <p>Everything lives in one JSON document under the {@code qingliao_conversations} preferences
 * file. Every operation reads the latest document, changes it, and writes it back.
 */
final class ConversationStore {
  static final String LOBBY_ID = "lobby";
  static final String LOBBY_NAME = "公共大厅";
  static final String LOBBY_PREVIEW = "公开大厅 · 所有在线的人";

  private static final String PREFS = "qingliao_conversations";
  private static final String KEY_STATE = "state";

  private static ConversationStore shared;
  private static Context sharedContext;

  private final SharedPreferences prefs;

  private ConversationStore(Context context) {
    Context app = context.getApplicationContext();
    prefs = (app == null ? context : app).getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  static synchronized ConversationStore get(Context context) {
    Context app = context.getApplicationContext();
    if (app == null) app = context;
    if (shared == null || sharedContext != app) {
      shared = new ConversationStore(app);
      sharedContext = app;
    }
    return shared;
  }

  static final class Friend {
    String roomId, name, note, password;
    long addedAt, lastAt;
    String lastText;
    int unread;
    boolean pinned, muted, archived;
    String lastMessageId;
  }

  static final class Chat {
    String roomId, name, kind, preview, password;
    long time;
    int unread;
    boolean pinned, muted, archived;
    String lastMessageId;
  }

  synchronized String nickname() {
    JSONObject profile = read().optJSONObject("profile");
    return profile == null ? "" : text(profile, "nickname");
  }

  synchronized void setNickname(String v) {
    JSONObject state = read();
    JSONObject profile = state.optJSONObject("profile");
    if (profile == null) {
      profile = new JSONObject();
      put(state, "profile", profile);
    }
    put(profile, "nickname", v == null ? "" : v);
    write(state);
  }

  synchronized String identity() {
    JSONObject profile = read().optJSONObject("profile");
    return profile == null ? "" : text(profile, "identity");
  }

  synchronized void setIdentity(String v) {
    JSONObject state = read();
    JSONObject profile = state.optJSONObject("profile");
    if (profile == null) {
      profile = new JSONObject();
      put(state, "profile", profile);
    }
    put(profile, "identity", v == null ? "" : v);
    write(state);
  }

  synchronized List<Friend> friends() {
    JSONArray array = read().optJSONArray("friends");
    List<Friend> out = new ArrayList<>();
    if (array != null) {
      for (int i = 0; i < array.length(); i++) {
        JSONObject o = array.optJSONObject(i);
        if (o != null && !text(o, "roomId").isEmpty()) out.add(toFriend(o));
      }
    }
    Collections.sort(
        out,
        new Comparator<Friend>() {
          @Override
          public int compare(Friend a, Friend b) {
            if (a.lastAt != b.lastAt) return a.lastAt > b.lastAt ? -1 : 1;
            return safe(a.name).compareTo(safe(b.name));
          }
        });
    return out;
  }

  synchronized Friend friend(String roomId) {
    if (roomId == null) return null;
    JSONObject o = find(read().optJSONArray("friends"), roomId);
    return o == null ? null : toFriend(o);
  }

  synchronized Friend addFriend(String roomId, String name, String password) {
    JSONObject state = read();
    JSONArray list = state.optJSONArray("friends");
    if (list == null) {
      list = new JSONArray();
      put(state, "friends", list);
    }
    String id = roomId == null ? "" : roomId;
    JSONObject existing = find(list, id);
    if (existing == null) {
      JSONObject f = new JSONObject();
      put(f, "roomId", id);
      put(f, "name", name == null ? "" : name);
      put(f, "note", "");
      put(f, "password", password == null ? "" : password);
      long now = System.currentTimeMillis();
      put(f, "addedAt", now);
      put(f, "lastAt", now);
      put(f, "lastText", "");
      put(f, "unread", 0);
      put(f, "pinned", false);
      put(f, "muted", false);
      put(f, "archived", false);
      put(f, "lastMessageId", "");
      list.put(f);
      write(state);
      return toFriend(f);
    }
    put(existing, "name", name == null ? "" : name);
    put(existing, "password", password == null ? "" : password);
    write(state);
    return toFriend(existing);
  }

  synchronized void removeFriend(String roomId) {
    if (roomId == null) return;
    JSONObject state = read();
    JSONArray list = state.optJSONArray("friends");
    if (list == null || !removeById(list, roomId)) return;
    write(state);
  }

  synchronized void setFriendNote(String roomId, String note) {
    if (roomId == null) return;
    JSONObject state = read();
    JSONObject f = find(state.optJSONArray("friends"), roomId);
    if (f == null) return;
    put(f, "note", note == null ? "" : note);
    write(state);
  }

  synchronized List<Chat> chats() {
    return chats(false);
  }

  synchronized List<Chat> archivedChats() {
    return chats(true);
  }

  private List<Chat> chats(boolean archivedMode) {
    JSONObject state = read();
    List<Chat> out = new ArrayList<>();

    Chat lobby = new Chat();
    lobby.roomId = LOBBY_ID;
    lobby.name = LOBBY_NAME;
    lobby.kind = "lobby";
    String lobbyPreview = text(state, "lobbyPreview");
    lobby.preview = lobbyPreview.isEmpty() ? LOBBY_PREVIEW : lobbyPreview;
    lobby.password = "";
    lobby.time = number(state, "lobbyAt");
    lobby.unread = 0;
    lobby.lastMessageId = text(state, "lobbyLastMessageId");
    if (!archivedMode) out.add(lobby);

    LinkedHashMap<String, Chat> rest = new LinkedHashMap<>();
    JSONArray friends = state.optJSONArray("friends");
    if (friends != null) {
      for (int i = 0; i < friends.length(); i++) {
        JSONObject o = friends.optJSONObject(i);
        if (o == null) continue;
        Friend f = toFriend(o);
        if (f.roomId.isEmpty() || LOBBY_ID.equals(f.roomId) || rest.containsKey(f.roomId)) continue;
        if (f.archived != archivedMode) continue;
        Chat c = new Chat();
        c.roomId = f.roomId;
        c.name = f.note == null || f.note.trim().isEmpty() ? f.name : f.note;
        c.kind = "friend";
        c.preview = f.lastText;
        c.password = f.password;
        c.time = f.lastAt;
        c.unread = f.unread;
        c.pinned = f.pinned;
        c.muted = f.muted;
        c.archived = f.archived;
        c.lastMessageId = f.lastMessageId;
        rest.put(c.roomId, c);
      }
    }
    JSONArray rooms = state.optJSONArray("rooms");
    if (rooms != null) {
      for (int i = 0; i < rooms.length(); i++) {
        JSONObject o = rooms.optJSONObject(i);
        if (o == null) continue;
        String id = text(o, "roomId");
        if (id.isEmpty() || LOBBY_ID.equals(id) || rest.containsKey(id)) continue;
        boolean isArchived = flag(o, "archived");
        if (isArchived != archivedMode) continue;
        Chat c = new Chat();
        c.roomId = id;
        c.name = text(o, "name");
        c.kind = "room";
        c.preview = text(o, "lastText");
        c.password = text(o, "password");
        c.time = number(o, "lastAt");
        c.unread = unread(o);
        c.pinned = flag(o, "pinned");
        c.muted = flag(o, "muted");
        c.archived = isArchived;
        c.lastMessageId = text(o, "lastMessageId");
        rest.put(id, c);
      }
    }
    List<Chat> sorted = new ArrayList<>(rest.values());
    Collections.sort(
        sorted,
        new Comparator<Chat>() {
          @Override
          public int compare(Chat a, Chat b) {
            if (a.pinned != b.pinned) return a.pinned ? -1 : 1;
            if (a.time != b.time) return a.time > b.time ? -1 : 1;
            int byName = safe(a.name).compareTo(safe(b.name));
            return byName != 0 ? byName : safe(a.roomId).compareTo(safe(b.roomId));
          }
        });
    out.addAll(sorted);
    return out;
  }

  synchronized void touchRoom(String roomId, String name, String password) {
    if (roomId == null || roomId.isEmpty() || LOBBY_ID.equals(roomId)) return;
    JSONObject state = read();
    JSONObject friend = find(state.optJSONArray("friends"), roomId);
    if (friend != null) {
      if (name != null) put(friend, "name", name);
      if (password != null) put(friend, "password", password);
      write(state);
      return;
    }
    JSONArray rooms = state.optJSONArray("rooms");
    if (rooms == null) {
      rooms = new JSONArray();
      put(state, "rooms", rooms);
    }
    JSONObject room = find(rooms, roomId);
    if (room == null) {
      room = new JSONObject();
      put(room, "roomId", roomId);
      put(room, "name", name == null ? "" : name);
      put(room, "password", password == null ? "" : password);
      put(room, "lastText", "");
      put(room, "lastAt", 0L);
      put(room, "unread", 0);
      put(room, "pinned", false);
      put(room, "muted", false);
      put(room, "archived", false);
      put(room, "lastMessageId", "");
      rooms.put(room);
    } else {
      if (name != null) put(room, "name", name);
      if (password != null) put(room, "password", password);
    }
    write(state);
  }

  synchronized void noteMessage(String roomId, String preview, long at, boolean incoming) {
    noteMessage(roomId, preview, at, incoming, null);
  }

  /** 实时消息：同一 messageId 只记一次；旧于当前预览的消息不覆盖。 */
  synchronized void noteMessage(String roomId, String preview, long at, boolean incoming, String messageId) {
    applyMessage(roomId, preview, at, incoming, messageId, true);
  }

  /** 历史/回填：只更新预览与时间，绝不增加未读。 */
  synchronized void updatePreview(String roomId, String preview, long at, String messageId) {
    applyMessage(roomId, preview, at, false, messageId, false);
  }

  private void applyMessage(String roomId, String preview, long at, boolean incoming,
      String messageId, boolean countUnread) {
    if (roomId == null) return;
    JSONObject state = read();
    String value = preview == null ? "" : preview;
    String mid = messageId == null ? "" : messageId;
    if (LOBBY_ID.equals(roomId)) {
      String oldId = text(state, "lobbyLastMessageId");
      if (!mid.isEmpty() && mid.equals(oldId)) return;
      long oldAt = number(state, "lobbyAt");
      if (at < oldAt) return;
      put(state, "lobbyPreview", value);
      put(state, "lobbyAt", at);
      if (!mid.isEmpty()) put(state, "lobbyLastMessageId", mid);
      write(state);
      return;
    }
    JSONObject record = find(state.optJSONArray("friends"), roomId);
    if (record == null) {
      JSONArray rooms = state.optJSONArray("rooms");
      if (rooms == null) {
        rooms = new JSONArray();
        put(state, "rooms", rooms);
      }
      record = find(rooms, roomId);
      if (record == null) {
        record = new JSONObject();
        put(record, "roomId", roomId);
        put(record, "name", roomId);
        put(record, "password", "");
        put(record, "lastText", "");
        put(record, "lastAt", 0L);
        put(record, "unread", 0);
        rooms.put(record);
      }
    }
    String oldId = text(record, "lastMessageId");
    if (!mid.isEmpty() && mid.equals(oldId)) return;
    long oldAt = number(record, "lastAt");
    if (at < oldAt) return;
    put(record, "lastText", value);
    put(record, "lastAt", at);
    if (!mid.isEmpty()) put(record, "lastMessageId", mid);
    if (countUnread && incoming) put(record, "unread", unread(record) + 1);
    write(state);
  }

  private JSONObject record(JSONObject state, String roomId) {
    JSONObject f = find(state.optJSONArray("friends"), roomId);
    if (f != null) return f;
    return find(state.optJSONArray("rooms"), roomId);
  }

  synchronized void setPinned(String roomId, boolean value) {
    JSONObject state = read();
    JSONObject r = record(state, roomId);
    if (r == null) return;
    put(r, "pinned", value);
    write(state);
  }

  synchronized void setArchived(String roomId, boolean value) {
    JSONObject state = read();
    JSONObject r = record(state, roomId);
    if (r == null) return;
    put(r, "archived", value);
    write(state);
  }

  synchronized void setMuted(String roomId, boolean value) {
    JSONObject state = read();
    JSONObject r = record(state, roomId);
    if (r == null) return;
    put(r, "muted", value);
    write(state);
  }

  synchronized int friendCount() {
    JSONArray list = read().optJSONArray("friends");
    return list == null ? 0 : list.length();
  }

  synchronized String ownFriendRoomId() { return text(read(), "ownFriendRoomId"); }
  synchronized String ownFriendPassword() { return text(read(), "ownFriendPassword"); }
  synchronized String ownFriendCode() { return text(read(), "ownFriendCode"); }

  synchronized void setOwnFriendCode(String roomId, String name, String password) {
    JSONObject state = read();
    put(state, "ownFriendRoomId", roomId == null ? "" : roomId);
    put(state, "ownFriendName", name == null ? "" : name);
    put(state, "ownFriendPassword", password == null ? "" : password);
    put(state, "ownFriendCode", FriendCode.encode(roomId, name, password));
    write(state);
  }

  synchronized void clearOwnFriendCode() {
    JSONObject state = read();
    put(state, "ownFriendRoomId", "");
    put(state, "ownFriendName", "");
    put(state, "ownFriendPassword", "");
    put(state, "ownFriendCode", "");
    write(state);
  }

  synchronized void markRead(String roomId) {
    if (roomId == null) return;
    JSONObject state = read();
    boolean changed = false;
    JSONArray friends = state.optJSONArray("friends");
    if (friends != null) {
      JSONObject f = find(friends, roomId);
      if (f != null && unread(f) != 0) {
        put(f, "unread", 0);
        changed = true;
      }
    }
    JSONArray rooms = state.optJSONArray("rooms");
    if (rooms != null) {
      JSONObject r = find(rooms, roomId);
      if (r != null && unread(r) != 0) {
        put(r, "unread", 0);
        changed = true;
      }
    }
    if (changed) write(state);
  }

  synchronized int totalUnread() {
    JSONObject state = read();
    long total = 0;
    JSONArray friends = state.optJSONArray("friends");
    if (friends != null) {
      for (int i = 0; i < friends.length(); i++) {
        JSONObject o = friends.optJSONObject(i);
        if (o != null) total += unread(o);
      }
    }
    JSONArray rooms = state.optJSONArray("rooms");
    if (rooms != null) {
      for (int i = 0; i < rooms.length(); i++) {
        JSONObject o = rooms.optJSONObject(i);
        if (o != null && !LOBBY_ID.equals(text(o, "roomId"))) total += unread(o);
      }
    }
    return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
  }

  synchronized void removeConversation(String roomId) {
    if (roomId == null || LOBBY_ID.equals(roomId)) return;
    JSONObject state = read();
    boolean changed = false;
    JSONArray friends = state.optJSONArray("friends");
    if (friends != null) changed |= removeById(friends, roomId);
    JSONArray rooms = state.optJSONArray("rooms");
    if (rooms != null) changed |= removeById(rooms, roomId);
    if (changed) write(state);
  }

  synchronized void setLobbyPreview(String preview, long at) {
    JSONObject state = read();
    put(state, "lobbyPreview", preview == null ? "" : preview);
    put(state, "lobbyAt", at);
    write(state);
  }

  /** 0.4.0 的「我的好友码」每点一次新建一个同名好友房；升级到 0.5.0 后清理这些历史重复。 */
  synchronized void repairLegacyFriendRooms() {
    JSONObject state = read();
    JSONArray rooms = state.optJSONArray("rooms");
    if (rooms == null || rooms.length() == 0) return;
    String own = text(state, "ownFriendRoomId");
    JSONObject chosen = own.isEmpty() ? null : find(rooms, own);
    if (chosen == null) {
      for (int i = rooms.length() - 1; i >= 0; i--) {
        JSONObject o = rooms.optJSONObject(i);
        if (o == null) continue;
        String n = text(o, "name");
        if (n.endsWith("的好友房") && !text(o, "password").isEmpty()) { chosen = o; break; }
      }
    }
    if (chosen == null) return;
    String id = text(chosen, "roomId"), name = text(chosen, "name"), pwd = text(chosen, "password");
    if (text(state, "ownFriendCode").isEmpty() && !id.isEmpty()) {
      put(state, "ownFriendRoomId", id);
      put(state, "ownFriendName", name);
      put(state, "ownFriendPassword", pwd);
      put(state, "ownFriendCode", FriendCode.encode(id, name, pwd));
    }
    JSONArray keep = new JSONArray();
    for (int i = 0; i < rooms.length(); i++) {
      JSONObject o = rooms.optJSONObject(i);
      if (o == null) continue;
      boolean same = o == chosen || id.equals(text(o, "roomId"));
      boolean isOwnRoomName = text(o, "name").endsWith("的好友房");
      if (same || !isOwnRoomName) keep.put(o);
    }
    put(state, "rooms", keep);
    write(state);
  }

  private JSONObject read() {
    String raw = null;
    try {
      raw = prefs.getString(KEY_STATE, "");
    } catch (Exception ignored) {
    }
    JSONObject state = null;
    if (raw != null && !raw.isEmpty()) {
      try {
        state = new JSONObject(raw);
      } catch (Exception ignored) {
      }
    }
    if (state == null) state = new JSONObject();
    if (!(state.opt("profile") instanceof JSONObject)) put(state, "profile", new JSONObject());
    if (!(state.opt("friends") instanceof JSONArray)) put(state, "friends", new JSONArray());
    if (!(state.opt("rooms") instanceof JSONArray)) put(state, "rooms", new JSONArray());
    if (!(state.opt("lobbyPreview") instanceof String)) put(state, "lobbyPreview", "");
    if (!(state.opt("lobbyAt") instanceof Number)) put(state, "lobbyAt", 0L);
    return state;
  }

  private void write(JSONObject state) {
    try {
      prefs.edit().putString(KEY_STATE, state.toString()).apply();
    } catch (Exception ignored) {
    }
  }

  private static Friend toFriend(JSONObject o) {
    Friend f = new Friend();
    f.roomId = text(o, "roomId");
    f.name = text(o, "name");
    f.note = text(o, "note");
    f.password = text(o, "password");
    f.addedAt = number(o, "addedAt");
    f.lastAt = number(o, "lastAt");
    f.lastText = text(o, "lastText");
    f.unread = unread(o);
    f.pinned = flag(o, "pinned");
    f.muted = flag(o, "muted");
    f.archived = flag(o, "archived");
    f.lastMessageId = text(o, "lastMessageId");
    return f;
  }

  private static JSONObject find(JSONArray array, String roomId) {
    if (array == null || roomId == null) return null;
    for (int i = 0; i < array.length(); i++) {
      JSONObject o = array.optJSONObject(i);
      if (o != null && roomId.equals(text(o, "roomId"))) return o;
    }
    return null;
  }

  private static boolean removeById(JSONArray array, String roomId) {
    boolean changed = false;
    for (int i = array.length() - 1; i >= 0; i--) {
      JSONObject o = array.optJSONObject(i);
      if (o != null && roomId.equals(text(o, "roomId"))) {
        array.remove(i);
        changed = true;
      }
    }
    return changed;
  }

  private static String text(JSONObject o, String key) {
    Object v = o == null ? null : o.opt(key);
    return v instanceof String ? (String) v : "";
  }

  private static long number(JSONObject o, String key) {
    Object v = o == null ? null : o.opt(key);
    if (v instanceof Number) return ((Number) v).longValue();
    if (v instanceof String) {
      try {
        return Long.parseLong((String) v);
      } catch (NumberFormatException ignored) {
      }
    }
    return 0L;
  }

  private static int unread(JSONObject o) {
    long value = number(o, "unread");
    if (value <= 0) return 0;
    return value > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) value;
  }

  private static boolean flag(JSONObject o, String key) {
    return o != null && o.optBoolean(key, false);
  }

  private static String safe(String value) {
    return value == null ? "" : value;
  }

  private static void put(JSONObject o, String key, Object value) {
    if (o == null) return;
    try {
      o.put(key, value);
    } catch (JSONException ignored) {
    }
  }
}
