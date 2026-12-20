package com.lyrnox.qingliao;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.view.*;

public final class MainActivity extends Activity {
  static final int CONTENT = 0x514c;
  static final String HOME_TAG = "home";
  static final String CHAT_TAG = "chat";

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    boolean night = (getResources().getConfiguration().uiMode
        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
        == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    int bar = night ? 0xff2a211b : 0xfffbf3e7;
    getWindow().setStatusBarColor(bar);
    getWindow().setNavigationBarColor(bar);
    if (Build.VERSION.SDK_INT >= 23) {
      int flags = getWindow().getDecorView().getSystemUiVisibility();
      flags = night ? flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
          : flags | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
      if (Build.VERSION.SDK_INT >= 26) flags = night
          ? flags & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
          : flags | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
      getWindow().getDecorView().setSystemUiVisibility(flags);
    }
    android.widget.FrameLayout content = new android.widget.FrameLayout(this);
    content.setId(CONTENT);
    content.setBackgroundColor(bar);
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      content.setOnApplyWindowInsetsListener(
          (v, i) -> {
            android.graphics.Insets bars =
                i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return i;
          });
    } else content.setFitsSystemWindows(true);
    setContentView(content);
    if (state == null) {
      getFragmentManager().beginTransaction().replace(CONTENT, new HomeFragment(), HOME_TAG).commit();
      if (getIntent() != null && getIntent().getData() != null) forwardLink(getIntent());
    }
  }

  void openConversation(String roomId, String roomName, String password) {
    ChatFragment chat = ChatFragment.newInstance(roomId, roomName, password);
    getFragmentManager()
        .beginTransaction()
        .replace(CONTENT, chat, CHAT_TAG)
        .addToBackStack("chat")
        .commit();
  }

  void showHome() {
    if (getFragmentManager().getBackStackEntryCount() > 0) getFragmentManager().popBackStack();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    forwardLink(intent);
  }

  private void forwardLink(Intent intent) {
    ChatFragment chat = (ChatFragment) getFragmentManager().findFragmentByTag(CHAT_TAG);
    if (chat != null) {
      chat.handleLink(intent);
      return;
    }
    openConversation("lobby", "公共大厅", "");
    getFragmentManager().executePendingTransactions();
    chat = (ChatFragment) getFragmentManager().findFragmentByTag(CHAT_TAG);
    if (chat != null) chat.handleLink(intent);
  }

  @Override
  public void onBackPressed() {
    ChatFragment chat = (ChatFragment) getFragmentManager().findFragmentByTag(CHAT_TAG);
    if (chat != null && chat.back()) return;
    if (getFragmentManager().getBackStackEntryCount() > 0) {
      getFragmentManager().popBackStack();
      return;
    }
    super.onBackPressed();
  }
}
