package com.leaf.hyperdragshare.codex

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

class CustomActionsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = DragShareSettings.readLocal(this).colorMode == DragShareSettings.COLOR_DARK
        val systemBars = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = systemBars, navigationBarStyle = systemBars)
        setContent {
            var rules by remember { mutableStateOf(CustomActions.decode(CustomActions.encoded(this))) }
            ToolTheme(dark) {
                CustomActionsScreen(rules, onBack = ::finish) { updated ->
                    CustomActions.save(this, updated)
                    rules = updated
                }
            }
        }
    }
}

private const val NEW_RULE = "new"

@Composable
private fun CustomActionsScreen(
    rules: List<CustomActions.Rule>,
    onBack: () -> Unit,
    onRulesChange: (List<CustomActions.Rule>) -> Unit,
) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val dismissEditor = { editingId = null }
    val scrollBehavior = MiuixScrollBehavior()
    val canAdd = rules.size < CustomActions.MAX_RULES
    Scaffold(
        topBar = {
            TopAppBar(
                title = "自定义文字动作",
                largeTitle = "自定义文字动作",
                scrollBehavior = scrollBehavior,
                navigationIcon = { BackNavigationIcon(onClick = onBack) },
                actions = {
                    IconButton(onClick = { editingId = NEW_RULE }, enabled = canAdd) {
                        Icon(
                            imageVector = MiuixIcons.Add,
                            contentDescription = "添加",
                            tint = if (canAdd) MiuixTheme.colorScheme.onBackground
                                else MiuixTheme.colorScheme.disabledOnSurface,
                        )
                    }
                },
            )
        },
    ) { insets ->
        Column(
            modifier = Modifier.fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "将文字拖到动作上并松手，文字就会发送给指定网站。最多添加 ${CustomActions.MAX_RULES} 条动作，每次显示前 ${CustomActions.MAX_VISIBLE} 条匹配的动作。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            if (rules.isEmpty()) {
                Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                    Text("还没有文字动作", style = MiuixTheme.textStyles.title4)
                    Text(
                        "试试添加「B站搜索」，以后拖动文字就能在哔哩哔哩搜索。",
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        style = MiuixTheme.textStyles.body2,
                        modifier = Modifier.padding(top = 6.dp, bottom = 16.dp),
                    )
                    TextButton(
                        text = "添加文字动作",
                        onClick = { editingId = NEW_RULE },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
            rules.forEach { rule ->
                key(rule.id) {
                    CustomActionCard(
                        rule = rule,
                        onEdit = { editingId = rule.id },
                        onToggle = { enabled ->
                            onRulesChange(rules.map { if (it.id == rule.id) it.copy(enabled = enabled) else it })
                        },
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
}

@Composable
private fun CustomActionCard(rule: CustomActions.Rule, onEdit: () -> Unit, onToggle: (Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .clickable(onClickLabel = "编辑 ${rule.name}", onClick = onEdit)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(rule.name, style = MiuixTheme.textStyles.body1)
                Text(
                    if (rule.keyword.isEmpty()) "匹配任意文字" else "包含「${rule.keyword}」时匹配",
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    style = MiuixTheme.textStyles.body2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    rule.template,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    style = MiuixTheme.textStyles.footnote1,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = rule.enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.semantics { contentDescription = "启用 ${rule.name}" },
            )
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
    val fields = remember { CustomActions.InvalidField.entries.associateWith { FocusRequester() } }
    if (confirmDelete) {
        OverlayDialog(
            show = true,
            title = "删除「${original?.name}」？",
            onDismissRequest = { confirmDelete = false },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = { confirmDelete = false }, modifier = Modifier.weight(1f))
                TextButton(
                    text = "删除",
                    onClick = onDelete,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
                )
            }
        }
        return
    }

    OverlayDialog(
        show = true,
        title = if (original == null) "添加文字动作" else "编辑文字动作",
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (original == null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        customActionPresets.forEach { (presetName, presetTemplate) ->
                            TextButton(
                                text = presetName,
                                onClick = {
                                    name = presetName
                                    template = presetTemplate
                                },
                                minWidth = 0.dp,
                                minHeight = 40.dp,
                                insideMargin = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                textStyle = MiuixTheme.textStyles.body2,
                            )
                        }
                    }
                }
                ActionField(
                    value = name,
                    onValueChange = { name = it.take(CustomActions.MAX_NAME * 2 + 1) },
                    label = "名称",
                    hint = "请输入 1–${CustomActions.MAX_NAME} 个字符",
                    isError = showErrors && invalid == CustomActions.InvalidField.NAME,
                    focus = fields.getValue(CustomActions.InvalidField.NAME),
                )
                val invalidKeyword = showErrors && invalid == CustomActions.InvalidField.KEYWORD
                ActionField(
                    value = keyword,
                    onValueChange = { keyword = it.take(CustomActions.MAX_KEYWORD + 1) },
                    label = "关键词（可选）",
                    hint = if (invalidKeyword) "请填写 ${CustomActions.MAX_KEYWORD} 字符以内的有效关键词"
                        else "不区分大小写，留空匹配任意文字",
                    isError = invalidKeyword,
                    focus = fields.getValue(CustomActions.InvalidField.KEYWORD),
                )
                val invalidTemplate = showErrors && invalid == CustomActions.InvalidField.TEMPLATE
                ActionField(
                    value = template,
                    onValueChange = { template = it.take(CustomActions.MAX_TEMPLATE + 1) },
                    label = "HTTPS 搜索模板",
                    hint = if (invalidTemplate) "请输入有效的 HTTPS 地址，在查询参数值中填写一次 ${CustomActions.PLACEHOLDER}"
                        else "例如 https://www.bing.com/search?q=${CustomActions.PLACEHOLDER}",
                    isError = invalidTemplate,
                    focus = fields.getValue(CustomActions.InvalidField.TEMPLATE),
                    isUrl = true,
                )
                if (original != null) {
                    TextButton(
                        text = "删除动作",
                        onClick = { confirmDelete = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(
                    text = "保存",
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = {
                        showErrors = true
                        if (invalid == null) {
                            onSave(CustomActions.Rule(
                                id = original?.id ?: UUID.randomUUID().toString(),
                                name = name.trim(),
                                keyword = keyword.trim(),
                                template = template.trim(),
                                enabled = original?.enabled ?: true,
                            ))
                        } else {
                            fields.getValue(invalid).requestFocus()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ActionField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    hint: String,
    isError: Boolean,
    focus: FocusRequester,
    isUrl: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            colors = if (isError) TextFieldDefaults.textFieldColors(borderColor = MiuixTheme.colorScheme.error)
                else TextFieldDefaults.textFieldColors(),
            singleLine = !isUrl,
            maxLines = if (isUrl) 4 else 1,
            keyboardOptions = if (isUrl) KeyboardOptions(keyboardType = KeyboardType.Uri) else KeyboardOptions.Default,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { if (isError) error(hint) },
        )
        Text(
            text = hint,
            color = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.footnote1,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}
