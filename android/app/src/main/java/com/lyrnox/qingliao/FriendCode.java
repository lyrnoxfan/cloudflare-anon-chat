package com.lyrnox.qingliao;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Shareable friend code: QLF1. + Base64URL(JSON {v,r,n,p}). */
final class FriendCode {
  private static final String PREFIX = "QLF1.";

  private FriendCode() {}

  static final class Parsed {
    public String roomId, name, password;
  }

  static String encode(String roomId, String name, String password) {
    String json =
        "{\"v\":1,\"r\":"
            + JSONObject.quote(roomId == null ? "" : roomId)
            + ",\"n\":"
            + JSONObject.quote(name == null ? "" : name)
            + ",\"p\":"
            + JSONObject.quote(password == null ? "" : password)
            + "}";
    byte[] raw = json.getBytes(StandardCharsets.UTF_8);
    return PREFIX
        + Base64.encodeToString(raw, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
  }

  static Parsed parse(String text) {
    if (text == null) throw new IllegalArgumentException("好友码无效");
    int from = 0;
    while (true) {
      int start = text.indexOf(PREFIX, from);
      if (start < 0) break;
      int begin = start + PREFIX.length();
      int end = begin;
      while (end < text.length()) {
        char c = text.charAt(end);
        boolean token =
            (c >= 'A' && c <= 'Z')
                || (c >= 'a' && c <= 'z')
                || (c >= '0' && c <= '9')
                || c == '-'
                || c == '_';
        if (!token) break;
        end++;
      }
      if (end > begin) {
        Parsed parsed = decode(text.substring(begin, end));
        if (parsed != null) return parsed;
      }
      from = begin;
    }
    throw new IllegalArgumentException("好友码无效");
  }

  private static Parsed decode(String token) {
    try {
      byte[] raw = Base64.decode(token, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
      if (raw == null) return null;
      JSONObject payload = new JSONObject(new String(raw, StandardCharsets.UTF_8));
      if (payload.optInt("v", -1) != 1) return null;
      String roomId = payload.optString("r", "");
      String name = payload.optString("n", "");
      String password = payload.optString("p", "");
      if (!roomId.matches("[A-Za-z0-9-]{1,80}")) return null;
      if (name.isEmpty() || name.length() > 80) return null;
      if (password.isEmpty() || password.length() > 128) return null;
      Parsed parsed = new Parsed();
      parsed.roomId = roomId;
      parsed.name = name;
      parsed.password = password;
      return parsed;
    } catch (Exception ignored) {
      return null;
    }
  }
}
