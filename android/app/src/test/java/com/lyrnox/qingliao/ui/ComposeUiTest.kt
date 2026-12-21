package com.lyrnox.qingliao.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.lyrnox.qingliao.Conversation
import com.lyrnox.qingliao.HomeTab
import com.lyrnox.qingliao.core.ui.QingliaoTheme
import com.lyrnox.qingliao.feature.auth.AuthEvent
import com.lyrnox.qingliao.feature.auth.AuthScreen
import com.lyrnox.qingliao.feature.auth.AuthUiState
import com.lyrnox.qingliao.feature.chat.ui.ChatEmptyState
import com.lyrnox.qingliao.feature.chat.ui.ChatPalette
import com.lyrnox.qingliao.feature.chat.ui.chatPaletteFrom
import com.lyrnox.qingliao.feature.home.HomeShell
import com.lyrnox.qingliao.feature.home.HomeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config

/**
 * Compose UI 测试（Robolectric JVM，无需模拟器）：
 * 欢迎页、三 Tab 首页、聊天空态、深色模式。
 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleState(): HomeUiState {
        val lobby = Conversation(
            roomId = "lobby", name = "公共大厅", kind = "lobby",
            preview = "公开大厅 · 所有在线的人", time = 0L, unread = 0,
        )
        val friend = Conversation(
            roomId = "f1", name = "小红", kind = "friend",
            preview = "你好", time = 100L, unread = 2,
        )
        return HomeUiState(
            nickname = "测试用户",
            identity = "sid-12345678",
            conversations = listOf(lobby, friend),
            visibleConversations = listOf(lobby, friend),
            friends = listOf(friend),
            unreadTotal = 2,
            archivedCount = 0,
            signedIn = true,
        )
    }

    // ------------------------------------------------------------ 欢迎页

    @Test
    fun authScreen_rendersWelcomeAndEmitsSubmit() {
        val events = mutableListOf<AuthEvent>()
        composeRule.setContent {
            QingliaoTheme(darkTheme = false) {
                AuthScreen(state = AuthUiState(nickname = ""), onEvent = { events.add(it) })
            }
        }
        composeRule.onNodeWithText("轻聊").assertIsDisplayed()
        composeRule.onNodeWithText("先起个昵称").assertIsDisplayed()
        composeRule.onNodeWithText("进入轻聊").assertIsDisplayed()
        composeRule.onNodeWithText("进入轻聊").performClick()
        assertTrue(events.any { it == AuthEvent.Submit })
    }

    @Test
    fun authScreen_typingEmitsNicknameChanged() {
        val events = mutableListOf<AuthEvent>()
        composeRule.setContent {
            QingliaoTheme(darkTheme = false) {
                AuthScreen(state = AuthUiState(nickname = ""), onEvent = { events.add(it) })
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("小明")
        assertTrue(events.any { it is AuthEvent.NicknameChanged && it.value == "小明" })
    }

    @Test
    fun authScreen_errorBusyAndRestoringStates() {
        composeRule.setContent {
            QingliaoTheme(darkTheme = false) {
                AuthScreen(
                    state = AuthUiState(nickname = "", error = "请填写昵称"),
                    onEvent = {},
                )
            }
        }
        composeRule.onNodeWithText("请填写昵称").assertIsDisplayed()
    }

    @Test
    fun authScreen_busyShowsProgressText() {
        composeRule.setContent {
            QingliaoTheme(darkTheme = false) {
                AuthScreen(state = AuthUiState(nickname = "小明", busy = true), onEvent = {})
            }
        }
        composeRule.onNodeWithText("正在进入…").assertIsDisplayed()
    }

    @Test
    fun authScreen_restoringShowsStartupText() {
        composeRule.setContent {
            QingliaoTheme(darkTheme = false) {
                AuthScreen(state = AuthUiState(restoring = true), onEvent = {})
            }
        }
        composeRule.onNodeWithText("正在恢复会话…").assertIsDisplayed()
    }

    // ------------------------------------------------------------ 三 Tab

    @Test
    fun homeShell_threeTabsSwitchAndShowConversations() {
        composeRule.setContent {
            var tab by remember { mutableStateOf(HomeTab.CHATS) }
            QingliaoTheme(darkTheme = false) {
                HomeShell(
                    state = sampleState(),
                    activeTab = tab,
                    onTabSelected = { tab = it },
                    onEvent = {},
                    onOpenConversation = {},
                    wide = false,
                )
            }
        }
        // 默认聊天 Tab：大厅与好友会话可见
        composeRule.onNodeWithText("公共大厅").assertIsDisplayed()
        composeRule.onNodeWithText("小红").assertIsDisplayed()
        // 三个 Tab 入口均存在且可点击
        // 三个 Tab 入口均存在且可点击（切换后顶栏标题随之变化，故每次当前 Tab 名唯一）
        composeRule.onNode(hasText("聊天") and hasClickAction()).assertExists()
        composeRule.onNodeWithText("联系人").performClick()
        composeRule.onNodeWithText("小红").assertIsDisplayed()
        composeRule.onNodeWithText("我的").performClick()
        composeRule.onNodeWithText("测试用户").assertIsDisplayed()
        composeRule.onNodeWithText("全部标为已读").assertIsDisplayed()
        composeRule.onNode(hasText("聊天") and hasClickAction()).performClick()
        composeRule.onNodeWithText("公共大厅").assertIsDisplayed()
    }

    @Test
    fun homeShell_contactsEmptyState() {
        val state = sampleState().copy(friends = emptyList())
        composeRule.setContent {
            QingliaoTheme(darkTheme = false) {
                HomeShell(
                    state = state,
                    activeTab = HomeTab.CONTACTS,
                    onTabSelected = {},
                    onEvent = {},
                    onOpenConversation = {},
                    wide = false,
                )
            }
        }
        composeRule.onNodeWithText("还没有好友").assertIsDisplayed()
        composeRule.onNodeWithText("把好友码发给对方，或粘贴对方的好友码添加。").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w1000dp-h800dp")
    fun homeShell_wideShowsPlaceholder() {
        composeRule.setContent {
            QingliaoTheme(darkTheme = false) {
                HomeShell(
                    state = sampleState(),
                    activeTab = HomeTab.CHATS,
                    onTabSelected = {},
                    onEvent = {},
                    onOpenConversation = {},
                    wide = true,
                )
            }
        }
        composeRule.onNodeWithText("选择一个会话开始聊天").assertIsDisplayed()
    }

    // ------------------------------------------------------------ 聊天空态 + 深色模式

    @Test
    fun chatEmptyState_darkThemeRendersEmptyCopyAndDarkPalette() {
        var palette: ChatPalette? = null
        composeRule.setContent {
            QingliaoTheme(darkTheme = true) {
                val p = chatPaletteFrom(androidx.compose.material3.MaterialTheme.colorScheme)
                palette = p
                ChatEmptyState(palette = p)
            }
        }
        composeRule.onNodeWithText("还没有消息，打个招呼吧").assertIsDisplayed()
        composeRule.onNodeWithText("发送第一条消息，开始聊天").assertIsDisplayed()
        assertTrue(palette!!.isDark)
        assertTrue(palette!!.background.luminance() < 0.5f)
    }

    @Test
    fun chatEmptyState_lightThemeUsesLightPalette() {
        var palette: ChatPalette? = null
        composeRule.setContent {
            QingliaoTheme(darkTheme = false) {
                val p = chatPaletteFrom(androidx.compose.material3.MaterialTheme.colorScheme)
                palette = p
                ChatEmptyState(palette = p)
            }
        }
        composeRule.onNodeWithText("还没有消息，打个招呼吧").assertIsDisplayed()
        assertFalse(palette!!.isDark)
        assertTrue(palette!!.background.luminance() > 0.5f)
    }
}
