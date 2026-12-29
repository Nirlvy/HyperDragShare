package com.leaf.hyperdragshare.codex

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

class ScanActivity : ScanPanelActivity() {
    companion object {
        private const val PICK_IMAGE = BuildConfig.APPLICATION_ID + ".PICK_SCAN"
        private const val SELECTED_IMAGE = "selected_image"

        internal fun pick(context: Context) {
            context.startActivity(
                Intent(context, ScanActivity::class.java).setAction(PICK_IMAGE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
    }

    private var pickedImage: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == PICK_IMAGE) {
            // Only the system result can supply an external Uri. Never read it from the launch Intent.
            if (enabledModes().isEmpty()) {
                finish()
                return
            }
            val picker = registerForActivityResult(PickVisualMedia()) { image ->
                if (image == null) finish() else showPickedImage(image)
            }
            if (savedInstanceState == null) {
                try {
                    picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                } catch (_: RuntimeException) {
                    toast("无法打开系统照片选择器")
                    finish()
                }
            } else {
                // While the picker is open ActivityResultRegistry will deliver the pending result.
                savedInstanceState.getParcelable(SELECTED_IMAGE, Uri::class.java)?.let(::showPickedImage)
            }
            return
        }
        val image = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        if (image == null || image.scheme != "content" || !ImageStagingClient.isOwnAuthority(image) ||
            image.pathSegments.size != 2 || image.pathSegments.first() != "shared" ||
            ShareUriToken.parse(image.lastPathSegment) == null
        ) {
            toast("无法读取待识别的图片")
            finish()
            return
        }
        showScan(image)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pickedImage?.let { outState.putParcelable(SELECTED_IMAGE, it) }
        super.onSaveInstanceState(outState)
    }

    private fun showPickedImage(image: Uri) {
        if (image.scheme != ContentResolver.SCHEME_CONTENT || image.authority.isNullOrBlank() ||
            ImageStagingClient.isOwnAuthority(image)
        ) {
            toast("无法读取所选图片")
            finish()
            return
        }
        pickedImage = image
        showScan(image)
    }

    internal override fun enabledModes(prefs: DragShareSettings): List<ScanMode> {
        if (intent.action == PICK_IMAGE && (prefs.isPaused() || !prefs.imageSharingEnabled)) return emptyList()
        return ScanMode.enabled(prefs, intent.getStringExtra("scan_mode"))
    }
}

/** Share the result sheet only. Each entry point validates its own image and allowed modes. */
abstract class ScanPanelActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setRecentsScreenshotEnabled(false)
    }

    internal abstract fun enabledModes(prefs: DragShareSettings = DragShareSettings.readLocal(this)): List<ScanMode>

    protected fun showScan(image: Uri) {
        val prefs = DragShareSettings.readLocal(this)
        val modes = enabledModes(prefs)
        if (modes.isEmpty()) {
            finish()
            return
        }
        val factory = viewModelFactory { initializer { ScanSession() } }
        val session = ViewModelProvider(this, factory)[ScanSession::class.java]
        val resolver = applicationContext.contentResolver
        session.start(resolver, image, modes)
        val dark = prefs.colorMode == DragShareSettings.COLOR_DARK
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        setContent {
            ToolTheme(dark) {
                ScanSheet(
                    results = session.results.filterKeys { it in modes },
                    prefs = prefs,
                    onRetry = {
                        val enabled = enabledModes()
                        if (enabled.isEmpty()) finish() else session.retry(resolver, image, enabled)
                    },
                    onEdit = session::edit,
                    onCopy = { text ->
                        runCatching { copyPrivateText(this, "图片识别结果", text) }
                            .onFailure { toast("无法复制识别结果") }
                    },
                    onShare = ::shareText,
                    onSegment = ::segment,
                    onAction = ::openAction,
                    onBack = ::finish,
                )
            }
        }
    }

    private fun shareText(text: String) {
        try {
            MoreTargets.open(this, text, null)
        } catch (_: Exception) {
            toast("无法打开分享应用列表")
        }
    }

    private fun segment(text: String) {
        val prefs = DragShareSettings.readLocal(this)
        if (!canSegmentScan(prefs) || text.isBlank()) return
        try {
            startActivity(TextSegmentationActivity.createIntent(text))
        } catch (_: RuntimeException) {
            toast("无法打开文本分词")
        }
    }

    private fun openAction(mode: ScanMode, action: SuggestedAction) {
        val prefs = DragShareSettings.readLocal(this)
        if (mode !in enabledModes(prefs) || !prefs.isTargetVisible(action.key) ||
            (mode == ScanMode.OCR && !prefs.suggestions)) return
        try {
            val intent = if (action.kind == SuggestedAction.Kind.LINK) {
                val uri = scanWebLink(action.value) ?: return
                Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
            } else action.intent() ?: return
            startActivity(intent)
        } catch (_: Exception) {
            toast("没有可处理此操作的应用")
        }
    }

    protected fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}

internal fun canSegmentScan(prefs: DragShareSettings): Boolean =
    prefs.textSharingEnabled && !prefs.isPaused() && prefs.isTargetVisible(DragShareSettings.TARGET_TEXT_SEGMENTATION)

private class ScanSession : ViewModel() {
    private val state = mutableStateMapOf<ScanMode, ScanResult>()
    val results: Map<ScanMode, ScanResult> get() = state

    fun start(resolver: ContentResolver, image: Uri, modes: List<ScanMode>) {
        if (state.isEmpty()) run(resolver, image, modes)
    }

    fun retry(resolver: ContentResolver, image: Uri, enabled: List<ScanMode>) {
        if (state.values.any { it == ScanResult.Working }) return
        run(resolver, image, enabled.filter { state[it] is ScanResult.Failure })
    }

    private fun run(resolver: ContentResolver, image: Uri, modes: List<ScanMode>) {
        modes.forEach { state[it] = ScanResult.Working }
        viewModelScope.launch(Dispatchers.IO) {
            recognizeImage(modes, { LocalScanner.loadImage(resolver, image) }) { mode, result ->
                withContext(Dispatchers.Main.immediate) { state[mode] = result }
            }
        }
    }

    fun edit(mode: ScanMode, text: String) {
        if (state[mode] is ScanResult.Ready) state[mode] = ScanResult.Ready(text)
    }
}

@Composable
internal fun ScanSheet(
    results: Map<ScanMode, ScanResult>,
    prefs: DragShareSettings,
    onRetry: () -> Unit,
    onEdit: (ScanMode, String) -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onSegment: (String) -> Unit,
    onAction: (ScanMode, SuggestedAction) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val available = ScanMode.entries.filter { results[it] is ScanResult.Ready }
    val working = results.values.any { it == ScanResult.Working }
    val failure = results.values.filterIsInstance<ScanResult.Failure>().firstOrNull()
    var selected by rememberSaveable { mutableStateOf<ScanMode?>(null) }
    val mode = selected?.takeIf { it in available } ?: available.firstOrNull()
    // Keep the result being read or edited if a retried QR scan finishes after OCR.
    if (mode != null && selected != mode) SideEffect { selected = mode }
    val current = results[mode] as? ScanResult.Ready
    val title = when {
        available.size > 1 -> "识别结果"
        mode != null -> mode.title
        else -> "图片识别"
    }
    ToolSheet(
        title = title,
        onDismiss = onBack,
        modifier = modifier,
        trailing = if (working && current != null) {
            { CircularProgressIndicator(size = 20.dp) }
        } else null,
    ) {
        if (mode == null || current == null) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (working) CircularProgressIndicator()
                Text(
                    text = if (working) "正在本机识别…" else failure?.message ?: emptyScanMessage(results.keys),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                if (!working && failure != null) ToolButton("重试", onRetry, primary = true)
            }
            return@ToolSheet
        }
        val context = LocalContext.current
        val action = key(mode, current.text, prefs) {
            val item by produceState<ShareTarget?>(null) {
                value = withContext(Dispatchers.Default) {
                    scanAction(mode, current.text, prefs.suggestions)?.let { SmartActions.target(context, it, prefs) }
                }
            }
            item
        }
        val segment = remember(context, prefs) {
            if (canSegmentScan(prefs)) ShareTarget.textSegmentation(ShareTargetRepository.loadTextSegmentationIcon(context))
            else null
        }
        val error = failure?.takeUnless { working }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val line = with(LocalDensity.current) { 24.sp.toDp() }
            val tabHeight = maxOf(48.dp, line + 12.dp)
            // Keep the actions pinned during normal reading. A short landscape window
            // or the soft keyboard may leave less than a line for the editor.
            val tabs = if (available.size > 1) tabHeight + 10.dp else 0.dp
            val extra = if (action != null || segment != null) maxOf(48.dp, line) + 10.dp else 0.dp
            // Partial failures may add a multiline message as well as a link and retry control.
            val compact = error != null || maxHeight < tabs + extra + line + 100.dp
            val width = maxWidth
            Column(
                modifier = if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (available.size > 1) {
                    TabRowWithContour(
                        tabs = available.map { it.title },
                        selectedTabIndex = available.indexOf(mode),
                        onTabSelected = { selected = available[it] },
                        maxWidth = width,
                        height = tabHeight,
                    )
                }
                key(mode) {
                    TextField(
                        value = current.text,
                        onValueChange = { onEdit(mode, it) },
                        label = "可编辑",
                        useLabelAsPlaceholder = true,
                        insideMargin = DpSize(14.dp, 12.dp),
                        textStyle = MiuixTheme.textStyles.main.copy(color = MiuixTheme.colorScheme.onSurface),
                        modifier = Modifier.fillMaxWidth().then(
                            if (compact) Modifier.heightIn(min = 96.dp, max = 160.dp) else Modifier.weight(1f),
                        ),
                    )
                }
                if (error != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = error.message,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.weight(1f),
                        )
                        ScanTextAction("重试", onRetry)
                    }
                }
                val enabled = current.text.isNotBlank()
                if (segment != null || action != null) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (segment != null) TextToolAction(segment, "分词", enabled) { onSegment(current.text) }
                        action?.suggestion?.let { suggestion ->
                            val label = if (suggestion.kind == SuggestedAction.Kind.LINK) "打开网页" else suggestion.kind.label
                            TextToolAction(action, label) { onAction(mode, suggestion) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolButton("分享", { onShare(current.text) }, Modifier.weight(1f), enabled = enabled)
                    ToolButton("复制", { onCopy(current.text) }, Modifier.weight(1f), primary = true, enabled = enabled)
                }
            }
        }
    }
}

@Composable
internal fun TextToolAction(
    target: ShareTarget, label: String, enabled: Boolean = true, onClick: () -> Unit,
) {
    Row(
        Modifier.clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TargetIcon(target, size = 24.dp)
        val colors = MiuixTheme.colorScheme
        Text(label, color = if (enabled) colors.primary else colors.disabledOnSecondary, fontSize = 14.sp)
    }
}

@Composable
private fun ScanTextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = MiuixTheme.colorScheme.primary, style = MiuixTheme.textStyles.body1)
    }
}

/** At most one local suggestion. Never reinterpret an arbitrary QR payload as another action. */
internal fun scanAction(mode: ScanMode, text: String, suggest: Boolean): SuggestedAction? {
    if (mode == ScanMode.QR) {
        return scanWebLink(text)?.let { SuggestedAction(SuggestedAction.Kind.LINK, it.toString()) }
    }
    if (!suggest) return null
    val action = SmartActions.detect(text).firstOrNull() ?: return null
    return when (action.kind) {
        SuggestedAction.Kind.DIAL, SuggestedAction.Kind.MAP, SuggestedAction.Kind.CALENDAR,
        SuggestedAction.Kind.DELIVERY, SuggestedAction.Kind.TRANSLATE, SuggestedAction.Kind.SHOP -> action
        SuggestedAction.Kind.LINK -> action.takeIf { scanWebLink(text) != null && it.value == text.trim() }
        else -> null
    }
}
