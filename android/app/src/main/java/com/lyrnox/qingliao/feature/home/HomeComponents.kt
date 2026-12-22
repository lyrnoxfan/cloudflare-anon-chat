package com.lyrnox.qingliao.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyrnox.qingliao.core.ui.EmptyState
import com.lyrnox.qingliao.core.ui.PrimaryButton
import com.lyrnox.qingliao.core.ui.QingliaoIconButton
import com.lyrnox.qingliao.core.ui.QingliaoIcons

@Composable
fun HomeSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QIcon(QIconType.SEARCH, size = 18.dp, tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                placeholder,
                                color = colors.onSurfaceVariant,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            if (value.isNotEmpty()) {
                QingliaoIconButton(
                    icon = QingliaoIcons.Clear,
                    contentDescription = "清除搜索",
                    onClick = { onValueChange("") },
                    tint = colors.onSurfaceVariant,
                )
            } else {
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

@Composable
fun HomeFilterRow(
    selected: HomeFilter,
    onSelect: (HomeFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HomeFilter.entries.forEach { filter ->
            val active = filter == selected
            FilterChip(
                selected = active,
                onClick = { onSelect(filter) },
                label = { Text(filter.label, fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal) },
                shape = RoundedCornerShape(12.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = colors.primaryContainer,
                    selectedLabelColor = colors.onPrimaryContainer,
                    containerColor = colors.surfaceContainerLow,
                    labelColor = colors.onSurfaceVariant,
                ),
                border = null,
            )
        }
    }
}

private fun emptyStateIcon(icon: QIconType): ImageVector = when (icon) {
    QIconType.SEARCH -> QingliaoIcons.Search
    QIconType.CHATS -> QingliaoIcons.List
    QIconType.CONTACTS, QIconType.FRIEND -> QingliaoIcons.AccountCircle
    QIconType.PROFILE -> QingliaoIcons.Person
    QIconType.ROOM -> QingliaoIcons.Home
    QIconType.LOCK -> QingliaoIcons.Lock
    else -> QingliaoIcons.Info
}

@Composable
fun HomeEmptyState(
    icon: QIconType,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    EmptyState(
        title = title,
        subtitle = subtitle,
        icon = emptyStateIcon(icon),
        action = if (actionLabel != null && onAction != null) {
            { PrimaryButton(text = actionLabel, onClick = onAction) }
        } else null,
        modifier = modifier,
    )
}

@Composable
fun HomeBanner(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (isError) colors.errorContainer else colors.secondaryContainer
    val foreground = if (isError) colors.onErrorContainer else colors.onSecondaryContainer
    Surface(
        color = background,
        contentColor = foreground,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel, color = foreground, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun MenuActionRow(
    label: String,
    modifier: Modifier = Modifier,
    icon: QIconType? = null,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val content = if (danger) colors.error else colors.onSurface
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            QIcon(icon, size = 18.dp, tint = content)
            Spacer(Modifier.width(12.dp))
        }
        Text(label, fontSize = 15.sp, color = content, modifier = Modifier.weight(1f))
    }
}

@Composable
fun MenuDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    )
}
