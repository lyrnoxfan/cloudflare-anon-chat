package com.lyrnox.qingliao.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyrnox.qingliao.HomeTab
import com.lyrnox.qingliao.core.ui.Avatar

/** 宽屏（双栏）断点：≥ 840dp。 */
const val WIDE_BREAKPOINT_DP = 840

val HomeTab.title: String
    get() = when (this) {
        HomeTab.CHATS -> "轻聊"
        HomeTab.CONTACTS -> "联系人"
        HomeTab.SETTINGS -> "我的"
    }

/** 底部导航 / 侧边导航 Tab 文案（契约：聊天 / 联系人 / 我的）；顶栏品牌标题仍用 [title]。 */
val HomeTab.navLabel: String
    get() = when (this) {
        HomeTab.CHATS -> "聊天"
        HomeTab.CONTACTS -> "联系人"
        HomeTab.SETTINGS -> "我的"
    }

val HomeTab.icon: QIconType
    get() = when (this) {
        HomeTab.CHATS -> QIconType.CHATS
        HomeTab.CONTACTS -> QIconType.CONTACTS
        HomeTab.SETTINGS -> QIconType.PROFILE
    }

/** 首页跨栏动作回调集合；未提供的入口自动隐藏或降级。 */
data class HomeActions(
    val submitCreateRoom: ((String, String, String, (String?, String?) -> Unit) -> Unit)? = null,
    val submitJoinRoom: ((String, String, (String?, String?) -> Unit) -> Unit)? = null,
    val submitAddFriend: ((String, (String?) -> Unit) -> Unit)? = null,
    val loadMyFriendCode: ((onDone: (String?, String?) -> Unit) -> Unit)? = null,
    val saveFriendNote: ((String, String, (String?) -> Unit) -> Unit)? = null,
    val onEditNickname: (() -> Unit)? = null,
    val onOpenArchived: (() -> Unit)? = null,
    val onChooseTheme: (() -> Unit)? = null,
    val onSignOut: (() -> Unit)? = null,
    val onAbout: (() -> Unit)? = null,
    val onClearLocalRooms: (() -> Unit)? = null,
)

@Composable
fun HomeTopBar(
    tab: HomeTab,
    state: HomeUiState,
    modifier: Modifier = Modifier,
    onCreateRoom: (() -> Unit)? = null,
    onJoinRoom: (() -> Unit)? = null,
    onAddFriend: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    var plusMenu by remember { mutableStateOf(false) }
    val showPlus = when (tab) {
        HomeTab.CHATS -> onCreateRoom != null || onJoinRoom != null || onAddFriend != null
        HomeTab.CONTACTS -> onAddFriend != null
        HomeTab.SETTINGS -> false
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tab == HomeTab.CHATS) {
                Avatar(state.nickname.ifBlank { "轻聊" }, 40.dp, useUserAvatar = true)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = tab.title,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when (tab) {
                        HomeTab.CHATS -> state.nickname.ifBlank { "未设置昵称" }
                        HomeTab.CONTACTS -> "好友与好友码"
                        HomeTab.SETTINGS -> "资料与设置"
                    },
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showPlus) {
                Box {
                    Surface(
                        onClick = {
                            if (tab == HomeTab.CONTACTS) {
                                onAddFriend?.invoke()
                            } else {
                                plusMenu = true
                            }
                        },
                        shape = CircleShape,
                        color = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer,
                        modifier = Modifier
                            .size(40.dp)
                            .semantics { contentDescription = if (tab == HomeTab.CONTACTS) "添加好友" else "新建" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            QIcon(QIconType.PLUS, size = 20.dp)
                        }
                    }
                    DropdownMenu(
                        expanded = plusMenu,
                        onDismissRequest = { plusMenu = false },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = colors.surfaceContainerHigh,
                    ) {
                        if (onCreateRoom != null) {
                            DropdownMenuItem(
                                text = { Text("新建房间") },
                                leadingIcon = { QIcon(QIconType.ROOM, size = 18.dp) },
                                onClick = {
                                    plusMenu = false
                                    onCreateRoom()
                                },
                            )
                        }
                        if (onJoinRoom != null) {
                            DropdownMenuItem(
                                text = { Text("加入房间") },
                                leadingIcon = { QIcon(QIconType.LOCK, size = 18.dp) },
                                onClick = {
                                    plusMenu = false
                                    onJoinRoom()
                                },
                            )
                        }
                        if (onAddFriend != null) {
                            DropdownMenuItem(
                                text = { Text("添加好友") },
                                leadingIcon = { QIcon(QIconType.FRIEND, size = 18.dp) },
                                onClick = {
                                    plusMenu = false
                                    onAddFriend()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HomeNavigationBar(
    activeTab: HomeTab,
    unreadTotal: Int,
    onTabSelected: (HomeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    NavigationBar(
        modifier = modifier,
        containerColor = colors.surface,
        tonalElevation = 3.dp,
    ) {
        HomeTab.entries.forEach { tab ->
            val selected = tab == activeTab
            NavigationBarItem(
                selected = selected,
                onClick = { onTabSelected(tab) },
                icon = {
                    BadgedBox(
                        badge = {
                            if (tab == HomeTab.CHATS && unreadTotal > 0) {
                                Badge(containerColor = colors.error, contentColor = colors.onError) {
                                    Text(if (unreadTotal > 99) "99+" else "$unreadTotal")
                                }
                            }
                        },
                    ) {
                        QIcon(
                            type = tab.icon,
                            size = 22.dp,
                            tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        )
                    }
                },
                label = {
                    Text(
                        text = tab.navLabel,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colors.onSecondaryContainer,
                    selectedTextColor = colors.onSurface,
                    indicatorColor = colors.secondaryContainer,
                    unselectedIconColor = colors.onSurfaceVariant,
                    unselectedTextColor = colors.onSurfaceVariant,
                ),
            )
        }
    }
}

@Composable
fun HomeNavigationRail(
    activeTab: HomeTab,
    unreadTotal: Int,
    onTabSelected: (HomeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    NavigationRail(
        modifier = modifier.fillMaxHeight().width(84.dp),
        containerColor = colors.surface,
    ) {
        Spacer(Modifier.height(8.dp))
        HomeTab.entries.forEach { tab ->
            val selected = tab == activeTab
            NavigationRailItem(
                selected = selected,
                onClick = { onTabSelected(tab) },
                modifier = Modifier.padding(vertical = 4.dp),
                icon = {
                    BadgedBox(
                        badge = {
                            if (tab == HomeTab.CHATS && unreadTotal > 0) {
                                Badge(containerColor = colors.error, contentColor = colors.onError) {
                                    Text(if (unreadTotal > 99) "99+" else "$unreadTotal")
                                }
                            }
                        },
                    ) {
                        QIcon(
                            type = tab.icon,
                            size = 22.dp,
                            tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        )
                    }
                },
                label = {
                    Text(
                        text = tab.navLabel,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = colors.onSecondaryContainer,
                    selectedTextColor = colors.onSurface,
                    indicatorColor = colors.secondaryContainer,
                    unselectedIconColor = colors.onSurfaceVariant,
                    unselectedTextColor = colors.onSurfaceVariant,
                ),
            )
        }
    }
}

@Composable
fun WideDetailPlaceholder(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(colors.primaryContainer.copy(alpha = 0.65f)),
            contentAlignment = Alignment.Center,
        ) {
            QIcon(QIconType.CHATS, size = 38.dp, tint = colors.onPrimaryContainer)
        }
        Spacer(Modifier.height(16.dp))
        Text("选择一个会话开始聊天", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(
            "从左侧列表选择会话，消息会显示在这里。",
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
        )
    }
}

/**
 * 首页三 Tab 骨架：
 * - 窄屏（< 840dp）：顶部栏 + 底部三 Tab 导航 + 可选 FAB；
 * - 宽屏（≥ 840dp）：NavigationRail + 360dp 列表栏 + 右侧详情栏（[detail] 或占位）。
 */
@Composable
fun HomeShell(
    state: HomeUiState,
    activeTab: HomeTab,
    onTabSelected: (HomeTab) -> Unit,
    onEvent: (HomeEvent) -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    actions: HomeActions = HomeActions(),
    selectedRoomId: String? = null,
    detail: (@Composable () -> Unit)? = null,
    wide: Boolean? = null,
    contactsContent: (@Composable () -> Unit)? = null,
    settingsContent: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    var dialog by remember { mutableStateOf<HomeDialog?>(null) }

    val openCreateRoom: (() -> Unit)? = if (actions.submitCreateRoom != null) {
        { dialog = HomeDialog.CreateRoom }
    } else null
    val openJoinRoom: (() -> Unit)? = if (actions.submitJoinRoom != null) {
        { dialog = HomeDialog.JoinRoom }
    } else null
    val openAddFriend: (() -> Unit)? = when {
        actions.submitAddFriend != null -> { { dialog = HomeDialog.AddFriend } }
        else -> null
    }
    val openMyCode: (() -> Unit)? = if (actions.loadMyFriendCode != null) {
        { dialog = HomeDialog.MyFriendCode }
    } else null

    val tabContent: @Composable () -> Unit = {
        when (activeTab) {
            HomeTab.CHATS -> ChatsPaneContent(
                state = state,
                onEvent = onEvent,
                onOpenConversation = onOpenConversation,
                selectedRoomId = selectedRoomId,
                onCreateRoom = openCreateRoom,
                onJoinRoom = openJoinRoom,
            )
            HomeTab.CONTACTS -> if (contactsContent != null) {
                contactsContent()
            } else {
                ContactsTabContent(
                    state = state,
                    onEvent = onEvent,
                    onOpenConversation = onOpenConversation,
                    selectedRoomId = selectedRoomId,
                    onAddFriend = openAddFriend,
                    onMyCode = openMyCode,
                    onEditNote = if (actions.saveFriendNote != null) {
                        { c -> dialog = HomeDialog.FriendNote(c.roomId, "") }
                    } else null,
                )
            }
            HomeTab.SETTINGS -> if (settingsContent != null) {
                settingsContent()
            } else {
                SettingsTabContent(
                    state = state,
                    onEvent = onEvent,
                    onEditNickname = actions.onEditNickname,
                    onMyCode = openMyCode,
                    onOpenArchived = actions.onOpenArchived,
                    onChooseTheme = actions.onChooseTheme,
                    onSignOut = actions.onSignOut,
                    onAbout = actions.onAbout,
                    onClearLocalRooms = actions.onClearLocalRooms,
                )
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().background(colors.background)) {
        val isWide = wide ?: (maxWidth >= WIDE_BREAKPOINT_DP.dp)
        if (isWide) {
            val listPaneWidth = (maxWidth * 0.42f).coerceAtMost(360.dp)
            Row(Modifier.fillMaxSize()) {
                HomeNavigationRail(
                    activeTab = activeTab,
                    unreadTotal = state.unreadTotal,
                    onTabSelected = onTabSelected,
                    modifier = Modifier.statusBarsPadding(),
                )
                VerticalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                Surface(
                    color = colors.surface,
                    modifier = Modifier.width(listPaneWidth).fillMaxHeight(),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        HomeTopBar(
                            tab = activeTab,
                            state = state,
                            onCreateRoom = openCreateRoom,
                            onJoinRoom = openJoinRoom,
                            onAddFriend = openAddFriend,
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) { tabContent() }
                    }
                }
                VerticalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(colors.surfaceContainerLowest),
                ) {
                    if (detail != null) {
                        detail()
                    } else {
                        WideDetailPlaceholder()
                    }
                }
            }
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = colors.background,
                topBar = {
                    HomeTopBar(
                        tab = activeTab,
                        state = state,
                        onCreateRoom = openCreateRoom,
                        onJoinRoom = openJoinRoom,
                        onAddFriend = openAddFriend,
                    )
                },
                bottomBar = {
                    HomeNavigationBar(
                        activeTab = activeTab,
                        unreadTotal = state.unreadTotal,
                        onTabSelected = onTabSelected,
                    )
                },
                floatingActionButton = {
                    if (activeTab == HomeTab.CHATS && openCreateRoom != null) {
                        FloatingActionButton(
                            onClick = openCreateRoom,
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            QIcon(QIconType.PLUS, size = 22.dp, contentDescription = "新建房间")
                        }
                    }
                },
            ) { innerPadding ->
                Box(Modifier.fillMaxSize().padding(innerPadding)) { tabContent() }
            }
        }
    }

    HomeDialogHost(
        dialog = dialog,
        onDismiss = { dialog = null },
        onOpenConversation = onOpenConversation,
        submitCreateRoom = actions.submitCreateRoom,
        submitJoinRoom = actions.submitJoinRoom,
        submitAddFriend = actions.submitAddFriend,
        loadMyFriendCode = actions.loadMyFriendCode,
        saveFriendNote = actions.saveFriendNote,
    )
}
