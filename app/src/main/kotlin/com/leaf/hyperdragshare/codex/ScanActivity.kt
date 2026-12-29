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
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.URISyntaxException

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
            MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Color(0xFF79D6B2))
                else lightColorScheme(primary = Color(0xFF137A5A))) {
                ScanSheet(
                    results = session.results.filterKeys { it in modes },
                    suggest = prefs.suggestions,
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

    private fun openAction(action: SuggestedAction) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScanSheet(
    results: Map<ScanMode, ScanResult>,
    suggest: Boolean,
    onRetry: () -> Unit,
    onEdit: (ScanMode, String) -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onAction: (SuggestedAction) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val icon = remember(context) { ActionIcon.RECOGNIZE.drawable(context).bitmap.asImageBitmap() }
    val available = ScanMode.entries.filter { results[it] is ScanResult.Ready }
    val working = results.values.any { it == ScanResult.Working }
    val failure = results.values.filterIsInstance<ScanResult.Failure>().firstOrNull()
    var selected by rememberSaveable { mutableStateOf<ScanMode?>(null) }
    val mode = selected?.takeIf { it in available } ?: available.firstOrNull()
    // Keep the result being read or edited if a retried QR scan finishes after OCR.
    if (mode != null && selected != mode) SideEffect { selected = mode }
    val current = results[mode] as? ScanResult.Ready
    ModalBottomSheet(
        onDismissRequest = onBack,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier.fillMaxWidth().fillMaxHeight(0.54f).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Image(icon, contentDescription = null, modifier = Modifier.size(32.dp))
                val title = when {
                    available.size > 1 -> "识别结果"
                    mode != null -> mode.title
                    else -> "图片识别"
                }
                Text(title, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
                if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                IconButton(onClick = onBack) { Icon(Icons.Rounded.Close, contentDescription = "关闭") }
            }
            if (available.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    available.forEach { item ->
                        FilterChip(selected = mode == item, onClick = { selected = item }, label = { Text(item.title) })
                    }
                }
            }
            if (mode != null && current != null) {
                key(mode) {
                    OutlinedTextField(
                        value = current.text,
                        onValueChange = { onEdit(mode, it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("可编辑") },
                        minLines = 2,
                        maxLines = 4,
                    )
                }
                val action = remember(mode, current.text, suggest) {
                    scanAction(mode, current.text, suggest)
                }
                val enabled = current.text.isNotBlank()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { onCopy(current.text) }, enabled = enabled) { Text("复制") }
                    OutlinedButton(onClick = { onShare(current.text) }, enabled = enabled) { Text("分享") }
                    if (action != null) TextButton(onClick = { onAction(action) }) {
                        Text(if (action.kind == SuggestedAction.Kind.LINK) "打开网页" else action.kind.label)
                    }
                }
            } else if (working) {
                Text("正在本机识别…")
            } else if (failure == null) {
                Text(emptyScanMessage(results.keys))
            }
            if (failure != null && !working) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(failure.message, Modifier.weight(1f))
                    TextButton(onClick = onRetry) { Text("重试") }
                }
            }
        }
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
        SuggestedAction.Kind.DIAL, SuggestedAction.Kind.MAP, SuggestedAction.Kind.CALENDAR -> action
        SuggestedAction.Kind.LINK -> action.takeIf { scanWebLink(text) != null && it.value == text.trim() }
        else -> null
    }
}

internal fun scanWebLink(value: String): Uri? {
    val text = value.trim()
    val parsed = try {
        URI(text)
    } catch (_: URISyntaxException) {
        return null
    }
    if (parsed.rawAuthority.isNullOrEmpty() || parsed.rawUserInfo != null ||
        (!parsed.scheme.equals("http", ignoreCase = true) && !parsed.scheme.equals("https", ignoreCase = true))
    ) return null

    val uri = text.toUri().normalizeScheme()
    return uri.takeUnless { it.host.isNullOrBlank() }
}
