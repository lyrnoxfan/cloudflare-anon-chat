package com.lyrnox.qingliao.data

import com.lyrnox.qingliao.core.storage.AppPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 主题模式读写：0 跟随系统 / 1 浅色 / 2 深色。 */
class SettingsRepository(
    private val prefs: AppPreferences,
) {
    private val _themeMode = MutableStateFlow(prefs.themeMode().coerceIn(0, 2))
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    suspend fun setThemeMode(mode: Int) {
        val clamped = mode.coerceIn(0, 2)
        prefs.setThemeMode(clamped)
        _themeMode.value = clamped
    }
}
