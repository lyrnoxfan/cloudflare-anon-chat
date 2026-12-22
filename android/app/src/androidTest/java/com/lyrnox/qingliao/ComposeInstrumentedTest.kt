package com.lyrnox.qingliao

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lyrnox.qingliao.core.ui.QingliaoTheme
import com.lyrnox.qingliao.feature.auth.AuthScreen
import com.lyrnox.qingliao.feature.auth.AuthUiState
import com.lyrnox.qingliao.feature.chat.ui.ChatEmptyState
import com.lyrnox.qingliao.feature.chat.ui.chatPaletteFrom
import androidx.compose.material3.MaterialTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 真机/模拟器 Compose 冒烟测试（L2）；完整 UI 行为由 JVM Robolectric 的 ComposeUiTest 覆盖。 */
@RunWith(AndroidJUnit4::class)
class ComposeInstrumentedTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun authScreen_smoke() {
        rule.setContent {
            QingliaoTheme(darkTheme = false) {
                AuthScreen(state = AuthUiState(nickname = ""), onEvent = {})
            }
        }
        rule.onNodeWithText("轻聊").assertIsDisplayed()
        rule.onNodeWithText("进入轻聊").assertIsDisplayed()
    }

    @Test
    fun chatEmptyState_darkTheme_smoke() {
        rule.setContent {
            QingliaoTheme(darkTheme = true) {
                ChatEmptyState(palette = chatPaletteFrom(MaterialTheme.colorScheme))
            }
        }
        rule.onNodeWithText("还没有消息，打个招呼吧").assertIsDisplayed()
    }
}
