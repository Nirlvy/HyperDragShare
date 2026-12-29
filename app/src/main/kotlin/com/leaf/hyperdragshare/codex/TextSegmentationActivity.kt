package com.leaf.hyperdragshare.codex

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.icon.extended.Share
import top.yukonga.miuix.kmp.theme.MiuixTheme

class TextSegmentationActivity : ComponentActivity() {
    private var request by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setRecentsScreenshotEnabled(false)
        enableEdgeToEdge()
        request = savedInstanceState?.getInt("request") ?: 0
        val dark = DragShareSettings.readLocal(this).colorMode == DragShareSettings.COLOR_DARK
        setContent {
            ToolTheme(dark) {
                key(request) {
                    val input = remember {
                        intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                            ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    }
                    if (input.isNullOrBlank()) {
                        LaunchedEffect(Unit) { finish() }
                    } else {
                        var loading by remember { mutableStateOf(true) }
                        var result by remember { mutableStateOf<WordSelection?>(null) }
                        // Replacing this intent cancels publication of any previous worker result.
                        LaunchedEffect(input) {
                            result = withContext(Dispatchers.Default) {
                                try {
                                    TextSegmenter.get(applicationContext).segment(input)
                                        ?.let { WordSelection(input, it) }
                                } catch (failure: Exception) {
                                    DragShareLog.w("DragShare/Words", "local segmentation failed", failure)
                                    null
                                } catch (failure: LinkageError) {
                                    DragShareLog.w("DragShare/Words", "segmenter unavailable", failure)
                                    null
                                }
                            }
                            loading = false
                        }
                        WordSheet(result, loading, ::perform, ::finish, ::performSuggestion)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request++
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("request", request)
        super.onSaveInstanceState(outState)
    }

    private fun performSuggestion(target: ShareTarget, value: String) {
        val content = CapturedContent.text(value, null, null) ?: return
        val launched = try {
            PickerTargets.choose(this, content, null, target)
        } catch (_: RuntimeException) {
            false
        }
        if (!launched) Toast.makeText(this, "此操作暂不可用", Toast.LENGTH_SHORT).show()
    }

    private fun perform(action: WordAction, value: String) {
        if (value.isBlank()) return
        when (action) {
            WordAction.COPY -> {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, value))
                Toast.makeText(this, R.string.copy_tips, Toast.LENGTH_SHORT).show()
                finish()
            }
            WordAction.SHARE -> {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, value)
                }
                try {
                    startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY))
                } catch (_: RuntimeException) {
                    Toast.makeText(this, "无法打开分享", Toast.LENGTH_SHORT).show()
                }
            }
            WordAction.SEARCH, WordAction.DICTIONARY -> {
                val query = if (action == WordAction.DICTIONARY) "$value 词典" else value
                try {
                    startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query))
                } catch (_: RuntimeException) {
                    val uri = Uri.Builder().scheme("https").authority("www.google.com")
                        .appendPath("search").appendQueryParameter("q", query).build()
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (_: RuntimeException) {
                        Toast.makeText(this, "无法打开搜索", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    companion object {
        fun createIntent(text: String): Intent = Intent(Intent.ACTION_SEND).apply {
            component = ComponentName(BuildConfig.APPLICATION_ID, TextSegmentationActivity::class.java.name)
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
    }
}

internal enum class WordAction { COPY, SEARCH, DICTIONARY, SHARE }

@Composable
internal fun WordSheet(
    result: WordSelection?,
    loading: Boolean,
    onAction: (WordAction, String) -> Unit,
    onDismiss: () -> Unit,
    onSuggestion: (ShareTarget, String) -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf(intArrayOf()) }
    var expanded by rememberSaveable { mutableStateOf(intArrayOf()) }
    ToolSheet(title = "文本分词", onDismiss = onDismiss) {
        if (result == null || result.initial.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator()
                else Text("没有可分词的文字", color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            return@ToolSheet
        }
        val words = remember(result, expanded) { result.expand(expanded.toSet()) }
        val selected = remember(chosen) { chosen.toSet() }
        val all = selected.size == words.size && selected.isNotEmpty()
        val active = selected.isNotEmpty()
        val canSplit = remember(words, selected) {
            words.any { it.first in selected && result.canSplit(it) }
        }
        // Keep the viewport and its edge-scroll thresholds fixed while a finger sweeps through words.
        var frozenActions by remember(result) { mutableStateOf<List<ShareTarget>?>(null) }
        val selectedText = if (frozenActions != null) "" else remember(result, words, selected) {
            result.selectedText(words, selected)
        }
        val context = LocalContext.current
        val actions = frozenActions ?: key(selectedText) {
            val targets by produceState<List<ShareTarget>>(emptyList()) {
                if (selectedText.isNotBlank()) {
                    value = withContext(Dispatchers.Default) {
                        val prefs = DragShareSettings.readLocal(context)
                        QuickMenu.textActions(context, prefs, selectedText, includeSearch = false)
                    }
                }
            }
            targets
        }
        fun send(action: WordAction) {
            if (selectedText.isNotBlank()) onAction(action, selectedText)
        }
        WordGrid(
            result.text, words, selected,
            onChange = { chosen = it.toIntArray() },
            onSweep = { sweeping -> frozenActions = if (sweeping) actions else null },
            modifier = Modifier.weight(1f),
        )
        if (actions.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (target in actions) {
                    TextToolAction(target, target.label.toString(), enabled = frozenActions == null) {
                        onSuggestion(target, selectedText)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (active) "已选 ${selected.size} 项" else "点按或滑动选词",
                modifier = Modifier.weight(1f),
                fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (canSplit) {
                WordCommand("拆字") {
                    val next = expanded.toMutableSet()
                    val selection = selected.toMutableSet()
                    for (word in words) {
                        if (word.first in selected && result.canSplit(word)) next.add(word.first)
                    }
                    val before = words.mapTo(mutableSetOf()) { it.first }
                    result.expand(next).forEach { if (it.first !in before) selection.add(it.first) }
                    expanded = next.toIntArray()
                    chosen = selection.toIntArray()
                }
            }
            WordCommand(if (all) "清空" else "全选") {
                chosen = if (all) intArrayOf() else IntArray(words.size) { words[it].first }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WordIcon("搜索", MiuixIcons.Search, active) { send(WordAction.SEARCH) }
            WordIcon("查词", Icons.AutoMirrored.Outlined.MenuBook, active) { send(WordAction.DICTIONARY) }
            WordIcon("分享", MiuixIcons.Share, active) { send(WordAction.SHARE) }
            ToolButton("复制", { send(WordAction.COPY) }, Modifier.weight(1f), primary = true, enabled = active)
        }
    }
}

@Composable
private fun WordCommand(text: String, onClick: () -> Unit) {
    Box(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .sizeIn(minHeight = 48.dp, minWidth = 48.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MiuixTheme.colorScheme.primary, fontSize = 14.sp)
    }
}

@Composable
private fun WordIcon(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val tint = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSecondary
    val showLabel = LocalDensity.current.fontScale <= 1.3f
    Column(
        Modifier.clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = if (showLabel) null else label, tint = tint, modifier = Modifier.size(22.dp))
        if (showLabel) Text(label, color = tint, fontSize = 11.sp)
    }
}
