package com.leaf.hyperdragshare.codex

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal object DropTools {
    const val SHELF = "builtin:shelf"
    const val RECOGNIZE = "builtin:recognize"
    // Gesture-only alternative to RECOGNIZE. It has no separate visibility setting.
    const val PICK_SCAN = "builtin:pick_scan"
    // Existing installations may have hidden just one of the two original actions.
    const val OCR = "builtin:ocr"
    const val QR = "builtin:qr"
    val keys = setOf(SHELF, RECOGNIZE)

    fun all(context: Context): List<ShareTarget> = keys.map { target(context, it) }

    fun visible(context: Context, prefs: DragShareSettings, image: Boolean): List<ShareTarget> =
        keys.filter { (image || it == SHELF) && prefs.isTargetVisible(it) }.map { target(context, it, prefs) }

    fun fileScan(context: Context, prefs: DragShareSettings, pick: Boolean): ShareTarget {
        if (!pick) return target(context, RECOGNIZE, prefs)
        val title = if (prefs.isTargetVisible(QR)) "选图扫码" else "选图提字"
        return ShareTarget.action(PICK_SCAN, title, ActionIcon.RECOGNIZE.drawable(context))
    }

    fun setVisible(hidden: MutableSet<String>, key: String?, checked: Boolean) {
        if (key == null) return
        if (!checked) {
            hidden.add(key)
            return
        }
        if (key == RECOGNIZE && hidden.remove(key)) {
            hidden.remove(OCR)
            hidden.remove(QR)
        } else hidden.remove(key)
    }

    private fun target(context: Context, key: String, prefs: DragShareSettings? = null): ShareTarget {
        val (title, icon) = when (key) {
            SHELF -> "存入暂存区" to ActionIcon.SHELF
            RECOGNIZE -> when {
                prefs?.isTargetVisible(QR) == false -> "提取文字"
                prefs?.isTargetVisible(OCR) == false -> "扫码"
                else -> "识图扫码"
            } to ActionIcon.RECOGNIZE
            else -> error("Unknown tool")
        }
        return ShareTarget.action(key, title, icon.drawable(context))
    }
}

internal object MoreTargets {
    const val METHOD = "create_target_picker"
    private const val PICKER = "picker"
    private const val TEXT = "text"
    private const val IMAGE = "image"
    private const val TOOL = "tool"

    fun create(context: Context, args: Bundle): Bundle {
        val text = args.getString(TEXT)
        val image = args.getParcelable(IMAGE, Uri::class.java)
        require((text != null) xor (image != null))
        if (image != null) {
            require(image.scheme == "content" && ImageStagingClient.isOwnAuthority(image))
            require(image.pathSegments.size == 2 && image.pathSegments.first() == "shared")
            require(ShareUriToken.parse(image.lastPathSegment) != null)
        }
        val key = args.getString(TOOL) ?: QuickMenu.MORE
        val destination = when (key) {
            QuickMenu.MORE -> MoreTargetsActivity::class.java
            DropTools.SHELF -> ShelfActivity::class.java
            DropTools.RECOGNIZE, DropTools.OCR, DropTools.QR -> {
                require(image != null)
                ScanActivity::class.java
            }
            else -> throw IllegalArgumentException("Unknown drop destination")
        }
        val intent = Intent(context, destination)
            .apply {
                when (key) {
                    DropTools.SHELF -> putExtra(ShelfActivity.EXTRA_REQUEST_ID, java.util.UUID.randomUUID().toString())
                    DropTools.OCR -> putExtra("scan_mode", "ocr")
                    DropTools.QR -> putExtra("scan_mode", "qr")
                }
            }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_STREAM, image)
        val picker = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        return Bundle().apply { putParcelable(PICKER, picker) }
    }

    @Suppress("DEPRECATION")
    fun open(context: Context, text: String?, image: Uri?, key: String = QuickMenu.MORE) {
        val data = Bundle().apply {
            putString(TEXT, text)
            putParcelable(IMAGE, image)
            putString(TOOL, key)
        }
        val reply = context.contentResolver.call(ImageStagingClient.BASE_URI, METHOD, null, data)
        val picker = requireNotNull(reply?.getParcelable(PICKER, PendingIntent::class.java))
        require(picker.creatorPackage == BuildConfig.APPLICATION_ID)
        // Send while the user-selected drag overlay is still visible.
        val opts = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) {
            opts.setPendingIntentBackgroundActivityStartMode(
                if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        }
        picker.send(context, 0, null, null, null, null, opts.toBundle())
    }
}

internal object PickerTargets {
    fun apps(
        context: Context, targets: List<ShareTarget>, settings: DragShareSettings, image: Boolean,
    ): List<ShareTarget> {
        val pins = settings.pinnedFor(image).withIndex().associate { it.value to it.index }
        return ShareTargetRepository.orderForSettings(targets, settings, image)
            .filter { it.component != null && !it.isBuiltIn() }
            .sortedBy { pins[it.key()] ?: Int.MAX_VALUE }
            .map { QuickMenu.decorate(context, it, settings) }
    }

    fun tools(context: Context, settings: DragShareSettings, payload: CapturedContent): List<ShareTarget> {
        val shelf = DropTools.visible(context, settings, image = false)
        return if (payload.isImage()) shelf else shelf + QuickMenu.textActions(context, settings, payload.text)
    }

    fun matches(target: ShareTarget, query: String): Boolean =
        target.label.toString().contains(query, true) ||
            (!target.isBuiltIn() && target.packageName().contains(query, true))

    // Only an application the user actually picked may receive a published image.
    fun choose(
        context: Context,
        payload: CapturedContent,
        staged: Uri?,
        target: ShareTarget,
        publish: (Context, Uri) -> Uri? = { ctx, uri -> ImageStagingClient.publishShared(ctx, uri) },
    ): Boolean {
        val key = target.key() ?: return false
        val prefs = DragShareSettings.readLocal(context)
        if (!prefs.isTargetVisible(key) || payload.isImage() != (staged != null)) return false
        if (!target.isBuiltIn()) {
            if (target.component == null) return false
            val shared = staged?.let { publish(context, it) }
            return ShareLauncher.launch(context, payload, target, shared ?: staged, staged, null)
        }
        if (key == DropTools.SHELF) {
            MoreTargets.open(context, payload.text, staged, key)
            return true
        }
        val text = payload.text ?: return false
        if (key.startsWith(CustomActions.PREFIX)) return CustomActions.launch(context, prefs.customActions, key, text)
        val action = target.suggestion ?: return false
        if (!prefs.suggestions) return false
        if (action.kind == SuggestedAction.Kind.COPY_LINK) {
            copyPrivateText(context, "链接", action.value)
        } else {
            context.startActivity(action.intent() ?: return false)
        }
        return true
    }
}

internal fun copyPrivateText(context: Context, label: String, text: String) {
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
    checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
}

/** Non-exported, opened only on an explicit choice. No public copy before app selection. */
class MoreTargetsActivity : ComponentActivity() {
    private var committed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setRecentsScreenshotEnabled(false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val staged = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        val payload = if (staged == null) CapturedContent.text(intent.getStringExtra(Intent.EXTRA_TEXT), null, null)
            else CapturedContent.stagedImage()
        if (payload == null) {
            finish()
            return
        }
        val prefs = DragShareSettings.readLocal(this)
        val dark = prefs.colorMode == DragShareSettings.COLOR_DARK
        fun choose(target: ShareTarget) {
            if (committed || isFinishing) return
            committed = true
            val ok = runCatching { PickerTargets.choose(this, payload, staged, target) }.getOrDefault(false)
            if (ok) finish() else {
                committed = false
                Toast.makeText(this, "无法使用该入口", Toast.LENGTH_SHORT).show()
            }
        }
        setContent {
            var apps by remember { mutableStateOf<List<ShareTarget>?>(null) }
            var tools by remember { mutableStateOf(emptyList<ShareTarget>()) }
            var query by rememberSaveable { mutableStateOf("") }
            var searchExpanded by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                tools = withContext(Dispatchers.IO) { PickerTargets.tools(applicationContext, prefs, payload) }
                apps = withContext(Dispatchers.IO) {
                    val targets = runCatching {
                        TargetCache.query(applicationContext, payload.mimeType())
                    }.getOrDefault(emptyList())
                    PickerTargets.apps(applicationContext, targets, prefs, payload.isImage())
                }
            }
            ToolTheme(dark) {
                ToolSheet(title = "更多应用", onDismiss = ::finish, fraction = 0.78f) {
                    val focus = LocalFocusManager.current
                    val term = query.trim()
                    val actions = tools.filter { PickerTargets.matches(it, term) }
                    val visible = apps?.filter { PickerTargets.matches(it, term) }
                    // The search field can scroll out of the way in landscape with the IME open.
                    LazyColumn(Modifier.fillMaxSize()) {
                        item(key = "search") {
                            InputField(
                                query = query,
                                onQueryChange = { query = it },
                                onSearch = {
                                    focus.clearFocus()
                                    searchExpanded = false
                                },
                                expanded = searchExpanded,
                                onExpandedChange = { searchExpanded = it },
                                label = if (LocalDensity.current.fontScale > 1.5f) "搜索" else "搜索操作或应用",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        pickerSection("操作", actions, ::choose)
                        pickerSection("分享给", visible.orEmpty(), ::choose)
                        if (visible == null || (actions.isEmpty() && visible.isEmpty())) {
                            item {
                                Text(
                                    text = if (visible == null) "加载中…" else "没有匹配的操作或应用",
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 20.dp),
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.pickerSection(title: String, targets: List<ShareTarget>, choose: (ShareTarget) -> Unit) {
    if (targets.isEmpty()) return
    item(key = title) {
        SmallTitle(text = title, insideMargin = PaddingValues(start = 4.dp, top = 16.dp, bottom = 4.dp))
    }
    items(targets, key = { it.key().orEmpty() }) { target ->
        BasicComponent(
            title = target.label.toString(),
            summary = if (target.isBuiltIn()) null else target.packageName(),
            startAction = { TargetIcon(target, modifier = Modifier.padding(end = 12.dp)) },
            insideMargin = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
            onClick = { choose(target) },
            role = Role.Button,
        )
    }
}
