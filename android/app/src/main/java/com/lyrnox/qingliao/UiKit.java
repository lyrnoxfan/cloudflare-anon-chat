package com.lyrnox.qingliao;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONObject;

/** 0.5.0 统一 UI 组件：暖白 + 赭绿品牌色，同时支持夜间。 */
final class UiKit {
  private UiKit() {}

  static final class Colors {
    int bg, surface, surfaceAlt, ink, muted, accent, accentSoft, line, outgoing, danger, online;
  }

  private static final int[] AVATAR_COLORS = {
    0xffc66a3a, 0xff4e8d9c, 0xff8a7bb5, 0xffb5893a,
    0xff5e9c6b, 0xffb15d7a, 0xff6e7e93, 0xffa85e3c
  };

  static Colors colors(Context context) {
    Colors c = new Colors();
    boolean night =
        (context.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    if (night) {
      c.bg = 0xff201b17;
      c.surface = 0xff2a211b;
      c.surfaceAlt = 0xff3e3128;
      c.ink = 0xfff7ecdf;
      c.muted = 0xffc7b9aa;
      c.accent = 0xffefaa82;
      c.accentSoft = 0xff3e3128;
      c.line = 0xff514137;
      c.outgoing = 0xff35552e;
      c.danger = 0xfff2b8b5;
      c.online = 0xff7dd87d;
    } else {
      c.bg = 0xfffcf5eb;
      c.surface = 0xffffffff;
      c.surfaceAlt = 0xfff1e7d8;
      c.ink = 0xff201b15;
      c.muted = 0xff6f6254;
      c.accent = 0xffa4532b;
      c.accentSoft = 0xfff1e7d8;
      c.line = 0xffece2d2;
      c.outgoing = 0xff95ec69;
      c.danger = 0xffb3261e;
      c.online = 0xff4c9a50;
    }
    return c;
  }

  static int dp(Context context, float value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
  }

  static GradientDrawable rounded(Context context, int color, float radiusDp) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(context, radiusDp));
    return d;
  }

  static TextView text(Context context, String value, float sp, int color) {
    TextView t = new TextView(context);
    t.setText(value);
    t.setTextSize(sp);
    t.setTextColor(color);
    t.setFontFeatureSettings("kern");
    return t;
  }

  static TextView title(Context context, String value) {
    TextView t = text(context, value, 22, colors(context).ink);
    t.setTypeface(null, Typeface.BOLD);
    return t;
  }

  /** 圆形首字头像：同一 identity/name 颜色稳定。 */
  static TextView avatar(Context context, String name, String identity, int sizeDp) {
    Colors c = colors(context);
    String initial = first(name);
    TextView v = text(context, initial, Math.round(sizeDp * 0.40f), Color.WHITE);
    v.setGravity(Gravity.CENTER);
    v.setTypeface(null, Typeface.BOLD);
    String key = identity == null || identity.isEmpty() ? (name == null ? "" : name) : identity;
    int idx = Math.floorMod(key.hashCode(), AVATAR_COLORS.length);
    v.setBackground(rounded(context, AVATAR_COLORS[idx], sizeDp / 2f));
    v.setContentDescription(name == null ? "" : name);
    return v;
  }

  static TextView badge(Context context, int count, Colors c) {
    TextView v = text(context, count > 99 ? "99+" : String.valueOf(count), 11, Color.WHITE);
    v.setGravity(Gravity.CENTER);
    v.setTypeface(null, Typeface.BOLD);
    v.setMinWidth(dp(context, 20));
    v.setPadding(dp(context, 5), dp(context, 1), dp(context, 5), dp(context, 1));
    v.setBackground(rounded(context, c.accent, 11));
    return v;
  }

  static Button primaryButton(Context context, String label, Runnable action) {
    Button b = baseButton(context, label, action);
    b.setBackground(rounded(context, colors(context).accent, 22));
    b.setTextColor(Color.WHITE);
    b.setTypeface(null, Typeface.BOLD);
    return b;
  }

  static Button secondaryButton(Context context, String label, Runnable action) {
    Button b = baseButton(context, label, action);
    b.setBackground(rounded(context, colors(context).surfaceAlt, 16));
    return b;
  }

  private static Button baseButton(Context context, String label, Runnable action) {
    Button b = new Button(context);
    b.setText(label);
    b.setTextSize(14);
    b.setAllCaps(false);
    b.setTextColor(colors(context).ink);
    b.setMinWidth(0);
    b.setMinimumWidth(0);
    b.setMinHeight(0);
    b.setMinimumHeight(0);
    b.setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
    b.setContentDescription(label);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  /** 底部导航项：上图标下文字，返回后可改颜色和字重。 */
  static TextView navItem(Context context, String glyph, String label, Runnable action) {
    Colors c = colors(context);
    TextView v = text(context, glyph + "\n" + label, 11, c.muted);
    v.setGravity(Gravity.CENTER);
    v.setLineSpacing(dp(context, 2), 1f);
    v.setPadding(0, dp(context, 6), 0, dp(context, 6));
    v.setContentDescription(label + " 标签页");
    v.setOnClickListener(v1 -> action.run());
    return v;
  }

  static View divider(Context context, int color) {
    View v = new View(context);
    v.setBackgroundColor(color);
    return v;
  }

  static String first(String value) {
    if (value == null) return "?";
    String t = value.trim();
    if (t.isEmpty()) return "?";
    return t.substring(0, 1).toUpperCase(Locale.ROOT);
  }

  static String timeLabel(long timestamp) {
    if (timestamp <= 0) return "";
    Date d = new Date(timestamp);
    Date now = new Date();
    SimpleDateFormat day = new SimpleDateFormat("yyyyMMdd", Locale.US);
    if (day.format(d).equals(day.format(now))) return new SimpleDateFormat("HH:mm", Locale.US).format(d);
    long diff = now.getTime() - timestamp;
    if (diff > 0 && diff < 2 * 86400000L) return "昨天";
    if (diff > 0 && diff < 7 * 86400000L) {
      SimpleDateFormat week = new SimpleDateFormat("E", Locale.CHINA);
      return week.format(d);
    }
    return new SimpleDateFormat("yyyy/MM/dd", Locale.US).format(d);
  }

  /** 消息摘要：文字截断，媒体显示占位。 */
  static String previewForMessage(JSONObject message) {
    if (message == null) return "";
    if (message.optInt("deleted") != 0) return "消息已删除";
    String kind = message.optString("kind", "text");
    if ("text".equals(kind) || "system".equals(kind)) {
      String value = message.optString("text", "").replace('\n', ' ').replace('\r', ' ').trim();
      return value.length() > 60 ? value.substring(0, 60) + "…" : value;
    }
    if ("image".equals(kind)) return "[图片]";
    if ("audio".equals(kind)) return "[语音]";
    if ("video".equals(kind)) return "[视频]";
    if ("file".equals(kind)) {
      String name = message.optString("filename", "").trim();
      return name.isEmpty() ? "[文件]" : "[文件] " + name;
    }
    return "[消息]";
  }

  static String ellipsize(String value, int max) {
    if (value == null) return "";
    if (value.length() <= max) return value;
    return value.substring(0, max) + "…";
  }
}
