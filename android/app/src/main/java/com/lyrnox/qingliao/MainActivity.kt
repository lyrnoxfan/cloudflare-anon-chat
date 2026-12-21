package com.lyrnox.qingliao

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val vm = ViewModelProvider(this)[MainViewModel::class.java]
        handleDeepLink(intent, vm)
        setContent {
            val dark = when (vm.themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
            QingliaoTheme(darkTheme = dark) { QingliaoApp(vm) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent, ViewModelProvider(this)[MainViewModel::class.java])
    }

    private fun handleDeepLink(intent: Intent?, vm: MainViewModel) {
        val data = intent?.data ?: return
        if (data.host != "chat.lyrnox.com") return
        val room = data.getQueryParameter("room")?.trim().orEmpty()
        if (room.matches(Regex("[A-Za-z0-9-]{1,80}"))) vm.pendingJoinRoom = room
    }
}
