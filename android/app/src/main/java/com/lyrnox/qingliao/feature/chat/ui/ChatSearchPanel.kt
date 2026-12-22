package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 聊天内搜索结果面板（激活搜索时替换消息列表）。
 *
 * 状态覆盖：空查询提示、搜索中、无结果、失败可重试、结果列表、加载更多、加载更多失败。
 * 点击结果通过 [onOpen] 上抛，由 ChatPane 按消息 id 定位并高亮。
 */
@Composable
fun ChatSearchPanel(
    query: String,
    results: List<ChatSearchHitUi>,
    searching: Boolean,
    error: String?,
    searched: Boolean = true,
    hasMore: Boolean,
    loadingMore: Boolean,
    palette: ChatPalette,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (ChatSearchHitUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trimmed = query.trim()
    when {
        trimmed.isEmpty() -> SearchHintState(
            title = "搜索聊天记录",
            subtitle = "输入关键词，支持搜索消息文字与文件名",
            palette = palette,
            modifier = modifier,
        )
        (searching || !searched) && results.isEmpty() -> Box(
            modifier = modifier.fillMaxSize().semantics { liveRegion = LiveRegionMode.Polite },
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Text("搜索中…", style = MaterialTheme.typography.bodyMedium, color = palette.topBarMuted)
            }
        }
        error != null && results.isEmpty() -> SearchErrorState(
            message = error,
            palette = palette,
            onRetry = onRetry,
            modifier = modifier,
        )
        !searching && searched && error == null && results.isEmpty() -> SearchHintState(
            title = "没有找到相关消息",
            subtitle = "换个关键词试试",
            palette = palette,
            modifier = modifier,
        )
        else -> Column(modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (searching) "正在搜索…" else "找到 ${results.size} 条消息",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.topBarMuted,
                    modifier = Modifier.weight(1f),
                )
                if (searching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(
                    items = results,
                    key = { _, hit ->
                        hit.id.ifBlank { "hit:${hit.createdAt}:${hit.snippet.hashCode()}" }
                    },
                ) { index, hit ->
                    ChatSearchResultRow(
                        hit = hit,
                        query = trimmed,
                        palette = palette,
                        onClick = { onOpen(hit) },
                    )
                    if (index < results.lastIndex) {
                        HorizontalDivider(
                            color = palette.divider,
                            modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                        )
                    }
                }
                item(key = "search-footer") {
                    when {
                        error != null -> Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                ChatIcons.Error,
                                contentDescription = "错误",
                                tint = palette.errorDot,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.errorDot,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(onClick = onRetry) { Text("重试") }
                        }
                        hasMore -> Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (loadingMore) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "加载更多…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.topBarMuted,
                                    )
                                }
                            } else {
                                TextButton(onClick = onLoadMore) { Text("加载更多结果") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatSearchResultRow(
    hit: ChatSearchHitUi,
    query: String,
    palette: ChatPalette,
    onClick: () -> Unit,
) {
    val displayName = hit.nickname.ifBlank { if (hit.mine) "我" else "匿名" }
    val snippet = hit.snippet.ifBlank { defaultSearchSnippet(hit) }
    val mediaPrefix = searchMediaPrefix(hit.kind)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "跳转到该消息", role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ChatAvatar(name = displayName, size = 36.dp, palette = palette)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (hit.mine) "我" else displayName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (hit.mine) MaterialTheme.colorScheme.primary else palette.topBarContent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                val time = formatSearchTime(hit.createdAt)
                if (time.isNotEmpty()) {
                    Text(
                        text = time,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.topBarMuted,
                        maxLines = 1,
                    )
                }
            }
            if (mediaPrefix != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = mediaPrefix + hit.filename,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.topBarMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = highlightQuery(snippet, query, palette.searchHighlight),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.topBarContent,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun searchMediaPrefix(kind: String): String? = when (kind) {
    "image" -> "[图片] "
    "video" -> "[视频] "
    "audio" -> "[语音] "
    "file" -> "[文件] "
    else -> null
}

private fun defaultSearchSnippet(hit: ChatSearchHitUi): String {
    val prefix = searchMediaPrefix(hit.kind)
    if (prefix != null) return prefix + hit.filename.ifBlank { "附件" }
    if (hit.kind == "system") return hit.snippet.ifBlank { "系统消息" }
    return hit.filename.ifBlank { "（无文字内容）" }
}

@Composable
private fun SearchHintState(
    title: String,
    subtitle: String,
    palette: ChatPalette,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier.size(68.dp).clip(CircleShape).background(palette.unreadPillBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ChatIcons.Search,
                contentDescription = null,
                tint = palette.unreadPillText,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.topBarContent,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.topBarMuted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SearchErrorState(
    message: String,
    palette: ChatPalette,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier.size(68.dp).clip(CircleShape).background(palette.errorContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ChatIcons.Error,
                contentDescription = null,
                tint = palette.onErrorContainer,
                modifier = Modifier.size(32.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = "搜索失败",
            style = MaterialTheme.typography.titleMedium,
            color = palette.topBarContent,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.topBarMuted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) {
            Icon(ChatIcons.Retry, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("重试")
        }
    }
}
