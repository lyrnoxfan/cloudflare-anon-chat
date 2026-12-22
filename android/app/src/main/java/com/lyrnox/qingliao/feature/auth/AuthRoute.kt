package com.lyrnox.qingliao.feature.auth

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.MainViewModel
import com.lyrnox.qingliao.core.ui.PrimaryButton
import com.lyrnox.qingliao.core.ui.QingliaoIcons
import com.lyrnox.qingliao.core.ui.QingliaoTextField

/**
 * 契约入口：欢迎 / 登录页。
 * 内部用旧 MainViewModel 适配；T4 落地后可换成 AuthRepository 网关。
 */
@Composable
fun AuthRoute(onAuthenticated: () -> Unit) {
    val mainViewModel: MainViewModel = viewModel()
    val factory = remember(mainViewModel) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AuthViewModel(MainViewModelAuthGateway(mainViewModel)) as T
        }
    }
    val authViewModel: AuthViewModel = viewModel(key = "auth", factory = factory)
    AuthRoute(viewModel = authViewModel, onAuthenticated = onAuthenticated)
}

/** 可注入 fake AuthViewModel 的入口（Compose UI 测试用）。 */
@Composable
fun AuthRoute(viewModel: AuthViewModel, onAuthenticated: () -> Unit, onOpenAccountLogin: (() -> Unit)? = null) {
    val state by viewModel.state.collectAsState()
    // 每次进入欢迎页重置瞬时状态（退出登录后重新进入可再次提交）。
    LaunchedEffect(viewModel) {
        viewModel.onAuthScreenEntered()
    }
    // 一次性登录成功事件：不依赖持久状态，退出后重新进入不会立即触发。
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            if (effect is AuthEffect.Authenticated) onAuthenticated()
        }
    }
    AuthScreen(state = state, onEvent = viewModel::onEvent, onOpenAccountLogin = onOpenAccountLogin)
}

/** 纯无状态欢迎页，可直接喂 [AuthUiState] 做 UI 测试。 */
@Composable
fun AuthScreen(
    state: AuthUiState,
    onEvent: (AuthEvent) -> Unit,
    modifier: Modifier = Modifier,
    onOpenAccountLogin: (() -> Unit)? = null,
) {
    if (state.restoring) {
        AuthRestoringScreen(modifier)
        return
    }
    val colors = MaterialTheme.colorScheme
    val background = Brush.verticalGradient(
        0f to colors.primaryContainer.copy(alpha = 0.85f),
        0.42f to colors.background,
        1f to colors.background,
    )
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(background)
            .systemBarsPadding()
            .imePadding(),
    ) {
        // 轻量装饰光斑，贴近 Telegram 的柔和渐变背景。
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                color = colors.primary.copy(alpha = 0.07f),
                radius = size.minDimension * 0.42f,
                center = Offset(size.width * 0.92f, size.height * 0.10f),
            )
            drawCircle(
                color = colors.tertiary.copy(alpha = 0.06f),
                radius = size.minDimension * 0.36f,
                center = Offset(size.width * 0.04f, size.height * 0.88f),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.Transparent,
                    shadowElevation = 8.dp,
                    modifier = Modifier.size(52.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.linearGradient(listOf(colors.primary, colors.tertiary))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = QingliaoIcons.Send,
                            contentDescription = null,
                            tint = colors.onPrimary,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "轻聊",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp,
                    color = colors.onBackground,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "简单、私密、随时开聊",
                    color = colors.onSurfaceVariant,
                    fontSize = 13.sp,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AuthFeatureBadge("匿名昵称", Modifier.weight(1f))
                    AuthFeatureBadge("好友码", Modifier.weight(1f))
                    AuthFeatureBadge("房间", Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = colors.surface,
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "先起个昵称",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        QingliaoTextField(
                            value = state.nickname,
                            onValueChange = { onEvent(AuthEvent.NicknameChanged(it)) },
                            label = "昵称",
                            error = state.error,
                            placeholder = "例如：小明",
                            singleLine = true,
                            enabled = !state.busy,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { onEvent(AuthEvent.Submit) }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "昵称不是账号，可重名",
                                modifier = Modifier.weight(1f),
                                color = colors.onSurfaceVariant,
                                fontSize = 11.sp,
                            )
                            Text(
                                text = "${nicknameLength(state.nickname)}/$MAX_NICKNAME_LENGTH",
                                color = colors.onSurfaceVariant,
                                fontSize = 11.sp,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        PrimaryButton(
                            text = if (state.busy) "正在进入…" else "进入轻聊",
                            onClick = { onEvent(AuthEvent.Submit) },
                            enabled = !state.busy,
                            loading = state.busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (onOpenAccountLogin != null) {
                            TextButton(
                                onClick = onOpenAccountLogin,
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("账号密码登录 / 注册") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthFeatureBadge(title: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surface.copy(alpha = 0.82f),
        tonalElevation = 1.dp,
        modifier = modifier,
    ) {
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
        )
    }
}

/** 冷启动恢复会话期间的启动态。 */
@Composable
fun AuthRestoringScreen(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to colors.primaryContainer.copy(alpha = 0.85f),
                    0.5f to colors.background,
                    1f to colors.background,
                )
            )
            .systemBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = Color.Transparent,
                shadowElevation = 10.dp,
                modifier = Modifier.size(84.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(colors.primary, colors.tertiary))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = QingliaoIcons.Send,
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier.size(38.dp),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("轻聊", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, color = colors.onBackground)
            Spacer(Modifier.height(18.dp))
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = colors.primary)
            Spacer(Modifier.height(10.dp))
            Text("正在恢复会话…", fontSize = 13.sp, color = colors.onSurfaceVariant)
        }
    }
}
