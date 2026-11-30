package com.lyrnox.qingliao;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import java.util.UUID;

/** Visibility and local emergency stop for one user-approved MediaProjection session. */
public final class ScreenShareService extends Service {
  private static final String CHANNEL = "screen-sharing";
  private static final int ID = 108;
  private String stopAction;
  private Runnable stop;
  private boolean watching;
  private final BroadcastReceiver lock = new BroadcastReceiver() {
    @Override public void onReceive(Context context, Intent intent) {
      if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction()) && stop != null) stop.run();
    }
  };
  private final IBinder binder = new Local();

  final class Local extends Binder {
    boolean begin(Runnable callback) {
      if (stop != null) return false;
      NotificationManager manager = getSystemService(NotificationManager.class);
      manager.createNotificationChannel(new NotificationChannel(CHANNEL, "屏幕共享", NotificationManager.IMPORTANCE_LOW));
      NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
      if (!manager.areNotificationsEnabled() || channel == null || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
      stopAction = getPackageName() + ".STOP_SHARE." + UUID.randomUUID();
      PendingIntent action = PendingIntent.getService(ScreenShareService.this, 0,
          new Intent(ScreenShareService.this, ScreenShareService.class).setAction(stopAction), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
      Notification notification = new Notification.Builder(ScreenShareService.this, CHANNEL)
          .setSmallIcon(R.drawable.ic_launcher).setContentTitle("轻聊正在共享屏幕")
          .setContentText("仅共享画面；点此通知可立即结束")
          .setContentIntent(action).setDeleteIntent(action).setOngoing(true).setOnlyAlertOnce(true)
          .setVisibility(Notification.VISIBILITY_PUBLIC)
          .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ScreenShareService.this, R.drawable.ic_launcher), "停止共享", action).build()).build();
      if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
      else startForeground(ID, notification);
      stop = callback;
      IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
      if (Build.VERSION.SDK_INT >= 33) registerReceiver(lock, filter, Context.RECEIVER_NOT_EXPORTED);
      else registerReceiver(lock, filter);
      watching = true;
      return true;
    }
  }
  @Override public IBinder onBind(Intent intent) { return binder; }
  @Override public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent != null && stopAction != null && stopAction.equals(intent.getAction()) && stop != null) stop.run();
    stopSelf(startId);
    return START_NOT_STICKY;
  }
  @Override public boolean onUnbind(Intent intent) { terminate(); return false; }
  @Override public void onDestroy() { terminate(); super.onDestroy(); }
  private void terminate() {
    Runnable callback = stop;
    stop = null;
    stopAction = null;
    if (callback != null) callback.run();
    if (watching) { watching = false; unregisterReceiver(lock); }
    stopForeground(STOP_FOREGROUND_REMOVE);
  }
}
