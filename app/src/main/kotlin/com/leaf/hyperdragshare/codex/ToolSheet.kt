package com.leaf.hyperdragshare.codex

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.window.WindowBottomSheet

/** Match the appearance explicitly selected on the home screen, including in translucent activities. */
@Composable
internal fun ToolTheme(dark: Boolean, content: @Composable () -> Unit) {
    val controller = remember(dark) {
        ThemeController(if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
    }
    MiuixTheme(controller = controller) {
        SyncSystemBars(dark)
        content()
    }
}

@Composable
internal fun ToolSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    fraction: Float = 0.54f,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val screen = LocalConfiguration.current
    val compact = screen.screenHeightDp < 480
    val colors = MiuixTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale
    WindowBottomSheet(
        show = true,
        onDismissRequest = onDismiss,
        backgroundColor = colors.surface,
        insideMargin = DpSize.Zero,
        sheetMaxWidth = 580.dp,
        enableNestedScroll = false,
    ) {
        // Keep the natural panel height when a keyboard opens, then let the window constrain it.
        Column(
            modifier.fillMaxWidth().height((screen.screenHeightDp * (if (compact) 0.86f else fraction)).dp)
                .semantics { paneTitle = title }
                .padding(horizontal = 20.dp).padding(bottom = if (compact) 6.dp else 12.dp),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, Modifier.weight(1f).semantics { heading() },
                    color = colors.onSurface,
                    fontSize = if (fontScale > 1.5f) 17.sp else 20.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                trailing?.invoke()
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Box(Modifier.size(32.dp).background(colors.surfaceContainer, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(MiuixIcons.Close, contentDescription = "关闭", tint = colors.onSurface,
                            modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (!compact) Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
internal fun ToolButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    TextButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        minWidth = 48.dp, minHeight = 48.dp,
        insideMargin = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        colors = if (primary) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors(),
    )
}
