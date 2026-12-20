package com.lyrnox.qingliao;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import okhttp3.*;
import org.json.*;

final class ChatNet implements Closeable {
  static final String BASE = BuildConfig.CHAT_BASE;
  final OkHttpClient client;
  final Context context;
  final boolean durable;
  private final ArrayList<Cookie> cookies = new ArrayList<>();
  static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  static class ApiError extends IOException {
    final int status;

    ApiError(int s, String m) {
      super(m);
      status = s;
    }
  }

  ChatNet(Context ctx) {
    this(ctx, true);
  }

  ChatNet(Context ctx, boolean durable) {
    context = ctx.getApplicationContext();
    this.durable = durable;
    if (durable) restore();
    client =
        new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .cookieJar(
                new CookieJar() {
                  public void saveFromResponse(HttpUrl url, List<Cookie> list) {
                    if (!url.host().equals(HttpUrl.get(BASE).host())) return;
                    synchronized (cookies) {
                      for (Cookie c : list)
                        if (c.name().equals("chat")) {
                          cookies.clear();
                          cookies.add(c);
                          if (ChatNet.this.durable) persist(c.toString());
                        }
                    }
                  }

                  public List<Cookie> loadForRequest(HttpUrl url) {
                    synchronized (cookies) {
                      ArrayList<Cookie> out = new ArrayList<>();
                      for (Cookie c : cookies)
                        if (c.expiresAt() > System.currentTimeMillis() && c.matches(url))
                          out.add(c);
                      return out;
                    }
                  }
                })
            .build();
  }

  private javax.crypto.SecretKey key() throws Exception {
    KeyStore store = KeyStore.getInstance("AndroidKeyStore");
    store.load(null);
    if (!store.containsAlias("qingliao.session")) {
      KeyGenerator gen =
          KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
      gen.init(
          new KeyGenParameterSpec.Builder(
                  "qingliao.session", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .build());
      gen.generateKey();
    }
    return (javax.crypto.SecretKey) store.getKey("qingliao.session", null);
  }

  private void persist(String s) {
    try {
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.ENCRYPT_MODE, key());
      String v =
          Base64.encodeToString(c.getIV(), Base64.NO_WRAP)
              + ":"
              + Base64.encodeToString(c.doFinal(s.getBytes("UTF-8")), Base64.NO_WRAP);
      context.getSharedPreferences("secure", 0).edit().putString("session", v).apply();
    } catch (Exception ignored) {
      context.getSharedPreferences("secure", 0).edit().remove("session").apply();
    }
  }

  private void restore() {
    try {
      String v = context.getSharedPreferences("secure", 0).getString("session", "");
      if (v.isEmpty()) return;
      String[] parts = v.split(":");
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(
          Cipher.DECRYPT_MODE,
          key(),
          new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
      Cookie cookie =
          Cookie.parse(
              HttpUrl.get(BASE),
              new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), "UTF-8"));
      if (cookie != null && cookie.expiresAt() > System.currentTimeMillis()) cookies.add(cookie);
    } catch (Exception ignored) {
      context.getSharedPreferences("secure", 0).edit().clear().apply();
    }
  }

  SessionProtocol.HttpResponse sessionPost(String path, JSONObject body) throws Exception {
    if (!"/api/session".equals(path) || body == null || !body.has("nickname"))
      throw new IOException("会话请求格式异常");
    Request request =
        new Request.Builder()
            .url(BASE + path)
            .header("Origin", BASE)
            .post(RequestBody.create(body.toString(), JSON))
            .build();
    try (Response response = client.newCall(request).execute()) {
      ResponseBody responseBody = response.body();
      if (responseBody == null) throw new IOException("服务器没有返回内容");
      return new SessionProtocol.HttpResponse(response.code(), responseBody.string());
    }
  }

  SessionProtocol.HttpResponse messagePost(String path, JSONObject body) throws Exception {
    if (path == null || !path.matches("/api/r/[A-Za-z0-9-]{1,80}/send")
        || body == null || body.length() != 2 || !body.has("text") || !body.has("clientId")
        || body.optString("text").isEmpty() || body.optString("text").length() > 4000
        || body.optString("clientId").isEmpty() || body.optString("clientId").length() > 80)
      throw new IOException("消息请求格式异常");
    Request request =
        new Request.Builder()
            .url(BASE + path)
            .header("Origin", BASE)
            .post(RequestBody.create(body.toString(), JSON))
            .build();
    try (Response response = client.newCall(request).execute()) {
      ResponseBody responseBody = response.body();
      if (responseBody == null) throw new IOException("服务器没有返回内容");
      String raw = responseBody.string();
      if (raw.length() > 65536) throw new IOException("消息响应过大");
      return new SessionProtocol.HttpResponse(response.code(), raw);
    }
  }

  JSONObject api(String path, JSONObject body) throws Exception {
    if (!path.startsWith("/api/")) throw new IOException("接口路径无效");
    Request.Builder b = new Request.Builder().url(BASE + path).header("Origin", BASE);
    if (body != null) b.post(RequestBody.create(body.toString(), JSON));
    try (Response r = client.newCall(b.build()).execute()) {
      ResponseBody rb = r.body();
      if (rb == null) throw new IOException("服务器没有返回内容");
      String text = rb.string();
      JSONObject j;
      try {
        j = new JSONObject(text);
      } catch (JSONException e) {
        throw new ApiError(r.code(), "服务器响应格式异常（" + r.code() + "）");
      }
      if (!r.isSuccessful()) throw new ApiError(r.code(), j.optString("error", "请求失败"));
      return j;
    }
  }

  JSONObject callApi(String room, String op, JSONObject body, String cap) throws Exception {
    if (room == null || !room.matches("[A-Za-z0-9-]{1,80}"))
      throw new IOException("房间标识无效");
    Set<String> allowed = new HashSet<>(Arrays.asList(
        "call-state", "call-start", "call-join", "call-publish", "call-ready",
        "call-heartbeat", "call-leave", "call-cancel", "call-decline",
        "call-subscribe", "call-answer", "call-reset-subscriber"));
    if (!allowed.contains(op)) throw new IOException("通话操作不受支持");
    boolean state = "call-state".equals(op);
    if (state != (body == null)) throw new IOException("通话请求方法无效");
    String path = "/api/r/" + room + "/" + op;
    Request.Builder request = new Request.Builder().url(BASE + path).header("Origin", BASE);
    if (cap != null && !cap.isEmpty()) {
      if (cap.length() > 512 || cap.indexOf('\r') >= 0 || cap.indexOf('\n') >= 0)
        throw new IOException("通话授权格式无效");
      request.header("x-call-cap", cap);
    }
    if (state) request.get();
    else request.post(RequestBody.create(body.toString(), JSON));
    try (Response response = client.newCall(request.build()).execute()) {
      ResponseBody responseBody = response.body();
      if (responseBody == null) throw new IOException("服务器没有返回通话响应");
      String raw = responseBody.string();
      if (raw.length() > 131072) throw new IOException("通话响应过大");
      JSONObject result;
      try { result = new JSONObject(raw); }
      catch (JSONException e) { throw new ApiError(response.code(), "通话响应格式异常（" + response.code() + "）"); }
      if (!response.isSuccessful()) throw new ApiError(response.code(), result.optString("error", "通话请求失败"));
      return result;
    }
  }

  WebSocket socket(String room, WebSocketListener l) {
    return client.newWebSocket(
        new Request.Builder()
            .url(BASE.replace("https:", "wss:").replace("http:", "ws:") + "/api/r/" + room + "/ws")
            .header("Origin", BASE)
            .build(),
        l);
  }

  private String allowed(String url, boolean upload) throws IOException {
    HttpUrl u = HttpUrl.parse(url.startsWith("/") ? BASE + url : url);
    if (u == null
        || !(u.isHttps() || (BuildConfig.DEBUG && u.scheme().equals("http") && u.host().equals(HttpUrl.get(BASE).host())))
        || (!(u.host().equals(HttpUrl.get(BASE).host()))
            && !(upload && u.host().endsWith(".r2.cloudflarestorage.com"))))
      throw new IOException("媒体地址不受信任");
    return u.toString();
  }

  interface UploadProgress { void onProgress(long sent, long total); }

  private static final class ProgressBody extends RequestBody {
    private final File file;
    private final MediaType type;
    private final UploadProgress progress;
    ProgressBody(File file, MediaType type, UploadProgress progress) {
      this.file = file; this.type = type; this.progress = progress;
    }
    @Override public MediaType contentType() { return type; }
    @Override public long contentLength() { return file.length(); }
    @Override public void writeTo(okio.BufferedSink sink) throws IOException {
      long total = contentLength(), sent = 0;
      byte[] buffer = new byte[32 * 1024];
      try (InputStream in = new FileInputStream(file)) {
        if (progress != null) progress.onProgress(0, total);
        int count;
        while ((count = in.read(buffer)) != -1) {
          sink.write(buffer, 0, count);
          sent += count;
          if (progress != null) progress.onProgress(sent, total);
        }
      }
    }
  }

  Call uploadCall(String url, File file, String mime, UploadProgress progress) throws Exception {
    Request r = new Request.Builder().url(allowed(url, true)).header("Origin", BASE)
        .put(new ProgressBody(file, MediaType.get(mime), progress)).build();
    return client.newCall(r);
  }

  void put(String url, File file, String mime) throws Exception {
    try (Response result = uploadCall(url, file, mime, null).execute()) {
      if (!result.isSuccessful())
        throw new ApiError(result.code(), "文件上传失败（" + result.code() + "）");
    }
  }

  File download(String path, long cap) throws Exception {
    JSONObject ticket = api(path, null);
    Request r = new Request.Builder().url(allowed(ticket.getString("url"), false)).build();
    File f = File.createTempFile("media-", ".bin", context.getCacheDir());
    boolean ok = false;
    try (Response res = client.newCall(r).execute()) {
      if (!res.isSuccessful() || res.body() == null) throw new ApiError(res.code(), "媒体读取失败");
      try (InputStream in = res.body().byteStream();
          OutputStream out = new FileOutputStream(f)) {
        byte[] buf = new byte[32768];
        long total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
          total += n;
          if (total > cap) throw new IOException("文件超过下载限制");
          out.write(buf, 0, n);
        }
      }
      ok = true;
      return f;
    } finally {
      if (!ok) f.delete();
    }
  }

  @Override
  public void close() {
    // connectionPool().evictAll() closes sockets and performs network I/O; Fragment.onDestroy
    // runs on the main thread, so evicting there throws NetworkOnMainThreadException (seen in 0.4.0).
    try { client.dispatcher().cancelAll(); } catch (Throwable ignored) {}
    try { client.dispatcher().executorService().shutdown(); } catch (Throwable ignored) {}
    try {
      if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        Thread t = new Thread(() -> { try { client.connectionPool().evictAll(); } catch (Throwable ignored) {} }, "chatnet-close");
        t.setDaemon(true);
        t.start();
      } else {
        client.connectionPool().evictAll();
      }
    } catch (Throwable ignored) {}
  }
}
