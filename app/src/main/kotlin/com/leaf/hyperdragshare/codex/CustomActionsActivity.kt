package com.leaf.hyperdragshare.codex

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID

class CustomActionsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = DragShareSettings.readLocal(this).colorMode == DragShareSettings.COLOR_DARK
        val systemBars = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = systemBars, navigationBarStyle = systemBars)
        val colors = if (dark) darkColorScheme(primary = Color(0xFF75DABA))
            else lightColorScheme(primary = Color(0xFF137A5A))
        setContent {
            var rules by remember { mutableStateOf(CustomActions.decode(CustomActions.encoded(this))) }
            MaterialTheme(colorScheme = colors) {
                CustomActionsScreen(rules, onBack = ::finish) { updated ->
                    CustomActions.save(this, updated)
                    rules = updated
                }
            }
        }
    }
}

private const val NEW_RULE = "new"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomActionsScreen(
    rules: List<CustomActions.Rule>,
    onBack: () -> Unit,
    onRulesChange: (List<CustomActions.Rule>) -> Unit,
) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val dismissEditor = { editingId = null }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("自定义文字动作") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { editingId = NEW_RULE }, enabled = rules.size < CustomActions.MAX_RULES) {
                        Text("添加")
                    }
                },
            )
        },
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize().verticalScroll(rememberScrollState())) {
            Text(
                "松手选中动作后，会把拖动的文字交给该动作指定的网站。可添加 ${CustomActions.MAX_RULES} 条，每次最多显示前 ${CustomActions.MAX_VISIBLE} 条匹配的动作。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
            rules.forEach { rule ->
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                ListItem(
                    headlineContent = { Text(rule.name) },
                    supportingContent = {
                        val match = if (rule.keyword.isEmpty()) "匹配任意文字" else "包含「${rule.keyword}」时匹配"
                        Text("$match\n${rule.template}", maxLines = 3, overflow = TextOverflow.Ellipsis)
                    },
                    trailingContent = {
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { enabled ->
                                onRulesChange(rules.map { if (it.id == rule.id) it.copy(enabled = enabled) else it })
                            },
                            modifier = Modifier.semantics { contentDescription = "启用 ${rule.name}" },
                        )
                    },
                    modifier = Modifier.clickable(onClickLabel = "编辑 ${rule.name}") { editingId = rule.id },
                )
            }
        }
    }
    editingId?.let { id ->
        val original = rules.firstOrNull { it.id == id }
        if (original != null || id == NEW_RULE && rules.size < CustomActions.MAX_RULES) {
            key(id) {
                CustomActionEditor(
                    original = original,
                    onDismiss = dismissEditor,
                    onSave = { rule ->
                        val updated = if (original == null) rules + rule
                            else rules.map { if (it.id == rule.id) rule else it }
                        onRulesChange(updated)
                        dismissEditor()
                    },
                    onDelete = {
                        onRulesChange(rules.filterNot { it.id == id })
                        dismissEditor()
                    },
                )
            }
        }
    }
}

private val customActionPresets = listOf(
    "B站搜索" to "https://search.bilibili.com/all?keyword={text}",
    "百度搜索" to "https://www.baidu.com/s?wd={text}",
    "必应搜索" to "https://www.bing.com/search?q={text}",
)

@Composable
private fun CustomActionEditor(
    original: CustomActions.Rule?,
    onDismiss: () -> Unit,
    onSave: (CustomActions.Rule) -> Unit,
    onDelete: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var keyword by rememberSaveable { mutableStateOf(original?.keyword.orEmpty()) }
    var template by rememberSaveable { mutableStateOf(original?.template.orEmpty()) }
    var showErrors by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val invalid = CustomActions.invalidField(name.trim(), keyword.trim(), template.trim())
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除「${original?.name}」？") },
            confirmButton = { TextButton(onClick = onDelete) { Text("删除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (original == null) "添加文字动作" else "编辑文字动作") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (original == null) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        customActionPresets.forEach { (presetName, presetTemplate) ->
                            AssistChip(
                                onClick = {
                                    name = presetName
                                    template = presetTemplate
                                },
                                label = { Text(presetName) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(CustomActions.MAX_NAME * 2 + 1) },
                    label = { Text("名称") },
                    isError = showErrors && invalid == CustomActions.InvalidField.NAME,
                    supportingText = { Text("请输入 1–${CustomActions.MAX_NAME} 个字符") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it.take(CustomActions.MAX_KEYWORD + 1) },
                    label = { Text("匹配关键词（可选）") },
                    isError = showErrors && invalid == CustomActions.InvalidField.KEYWORD,
                    supportingText = {
                        Text(if (showErrors && invalid == CustomActions.InvalidField.KEYWORD) {
                            "请填写 ${CustomActions.MAX_KEYWORD} 字符以内的有效关键词"
                        } else "不区分大小写，留空匹配任意文字")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = template,
                    onValueChange = { template = it.take(CustomActions.MAX_TEMPLATE + 1) },
                    label = { Text("HTTPS 搜索模板") },
                    isError = showErrors && invalid == CustomActions.InvalidField.TEMPLATE,
                    supportingText = {
                        Text(if (showErrors && invalid == CustomActions.InvalidField.TEMPLATE) {
                            "请输入有效的 HTTPS 地址，在查询参数值中填写一次 ${CustomActions.PLACEHOLDER}"
                        } else "例如 https://www.bing.com/search?q=${CustomActions.PLACEHOLDER}")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (original != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("删除动作", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                showErrors = true
                if (invalid == null) {
                    onSave(CustomActions.Rule(
                        id = original?.id ?: UUID.randomUUID().toString(),
                        name = name.trim(),
                        keyword = keyword.trim(),
                        template = template.trim(),
                        enabled = original?.enabled ?: true,
                    ))
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
