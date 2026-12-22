package com.lyrnox.qingliao

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lyrnox.qingliao.core.ui.QingliaoTheme as AppTheme
import com.lyrnox.qingliao.ui.AppShell
import com.lyrnox.qingliao.ui.navigation.AppShellViewModel as ShellViewModel
import com.lyrnox.qingliao.ui.navigation.parseRoomDeepLink

/**
 * 2.0 单 Activity 宿主：
 * - 依赖全部来自 QingliaoApplication.container（唯一 OkHttpClient / Room / Repository）；
 * - 启动迁移与 AuthRepository.restore() 由 AppShellViewModel 驱动；
 * - 主题三档（跟随系统 / 浅色 / 深色）立即生效并同步状态栏、导航栏图标明暗；
 * - 深链 `https://chat.lyrnox.com/?room=<id>` 交给 AppShellViewModel.pendingJoinRoom。
 */
class MainActivity : ComponentActivity() {

    private lateinit var shellViewModel: ShellViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as QingliaoApplication).container
        shellViewModel = ViewModelProvider(
            this,
            ShellViewModel.factory(container),
        )[ShellViewModel::class.java]
        handleDeepLink(intent)
        setContent {
            val state by shellViewModel.state.collectAsStateWithLifecycle()
            val dark = when (state.themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
            AppTheme(darkTheme = dark) {
                AppShell(viewModel = shellViewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        shellViewModel.onAppForeground()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            shellViewModel.onAppBackground()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val roomId = parseRoomDeepLink(intent?.data) ?: return
        shellViewModel.requestJoinRoom(roomId)
    }
}
