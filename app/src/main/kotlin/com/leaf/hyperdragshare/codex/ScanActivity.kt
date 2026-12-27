package com.leaf.hyperdragshare.codex

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

class ScanActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val image = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        if (image == null || image.scheme != "content" || !ImageStagingClient.isOwnAuthority(image) ||
            image.pathSegments.size != 2 || image.pathSegments.first() != "shared" ||
            ShareUriToken.parse(image.lastPathSegment) == null
        ) {
            toast("无法读取待识别的图片")
            finish()
            return
        }

        val factory = viewModelFactory { initializer { ScanSession() } }
        val session = ViewModelProvider(this, factory)[ScanSession::class.java]
        val resolver = applicationContext.contentResolver
        val initialMode = if (intent.getStringExtra("scan_mode") == "qr") ScanMode.QR else ScanMode.OCR
        session.start(resolver, image, initialMode)

        val dark = DragShareSettings.readLocal(this).colorMode == DragShareSettings.COLOR_DARK
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                val mode = session.mode
                ScanScreen(
                    mode = mode,
                    result = session.result,
                    onMode = { session.select(resolver, image, it) },
                    onRetry = { session.retry(resolver, image) },
                    onEdit = { session.edit(mode, it) },
                    onCopy = ::copyText,
                    onShare = ::shareText,
                    onOpenLink = ::openLink,
                    onBack = ::finish,
                )
            }
        }
    }

    private fun copyText(text: String) {
        val clip = ClipData.newPlainText("图片识别结果", text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        try {
            val clipboard = checkNotNull(getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(clip)
        } catch (_: Exception) {
            toast("无法复制识别结果")
        }
    }

    private fun shareText(text: String) {
        try {
            MoreTargets.open(this, text, null)
        } catch (_: Exception) {
            toast("无法打开分享应用列表")
        }
    }

    private fun openLink(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: Exception) {
            toast("无法打开网页")
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}

private enum class ScanMode(val label: String, val emptyMessage: String) {
    OCR("识别文字", "图片中未识别到文字"),
    QR("识别二维码", "图片中未识别到二维码内容"),
}

private sealed interface ScanResult {
    data object Working : ScanResult
    data object Empty : ScanResult
    data class Failure(val message: String) : ScanResult
    data class Ready(val text: String) : ScanResult
}

private class ScanSession : ViewModel() {
    private val results = mutableStateMapOf<ScanMode, ScanResult>()
    private val processing = Mutex()

    var mode by mutableStateOf(ScanMode.OCR)
        private set

    val result: ScanResult
        get() = results[mode] ?: ScanResult.Working

    fun start(resolver: ContentResolver, image: Uri, initialMode: ScanMode) {
        if (results.isEmpty()) select(resolver, image, initialMode)
    }

    fun select(resolver: ContentResolver, image: Uri, mode: ScanMode) {
        this.mode = mode
        if (mode in results) return
        results[mode] = ScanResult.Working
        viewModelScope.launch {
            results[mode] = processing.withLock {
                withContext(Dispatchers.IO) { scan(resolver, image, mode) }
            }
        }
    }

    fun retry(resolver: ContentResolver, image: Uri) {
        if (result !is ScanResult.Failure) return
        results.remove(mode)
        select(resolver, image, mode)
    }

    fun edit(mode: ScanMode, text: String) {
        results[mode] = ScanResult.Ready(text)
    }

    private fun scan(resolver: ContentResolver, image: Uri, mode: ScanMode): ScanResult {
        return try {
            val bitmap = LocalScanner.loadImage(resolver, image)
            try {
                val text = when (mode) {
                    ScanMode.OCR -> LocalScanner.recognize(bitmap)
                    ScanMode.QR -> LocalScanner.decodeQr(bitmap)
                }
                if (text.isNullOrBlank()) ScanResult.Empty else ScanResult.Ready(text)
            } finally {
                bitmap.recycle()
            }
        } catch (_: IOException) {
            ScanResult.Failure("无法读取图片，可能已过期")
        } catch (_: Exception) {
            ScanResult.Failure("识别失败，请重试")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanScreen(
    mode: ScanMode,
    result: ScanResult,
    onMode: (ScanMode) -> Unit,
    onRetry: () -> Unit,
    onEdit: (String) -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onOpenLink: (Uri) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text("图片识别") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { insets ->
        Column(Modifier.fillMaxWidth().padding(insets)) {
            PrimaryTabRow(selectedTabIndex = mode.ordinal) {
                ScanMode.entries.forEach { item ->
                    Tab(selected = mode == item, onClick = { onMode(item) }, text = { Text(item.label) })
                }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (result) {
                    ScanResult.Working -> Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                        Text("正在离线识别…")
                    }
                    ScanResult.Empty -> Text(mode.emptyMessage)
                    is ScanResult.Failure -> {
                        Text(result.message)
                        TextButton(onClick = onRetry) { Text("重试") }
                    }
                    is ScanResult.Ready -> {
                        OutlinedTextField(
                            value = result.text,
                            onValueChange = onEdit,
                            label = { Text("识别结果") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 5,
                            maxLines = 12,
                        )
                        val hasText = result.text.isNotBlank()
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { onCopy(result.text) }, enabled = hasText) { Text("复制") }
                            OutlinedButton(onClick = { onShare(result.text) }, enabled = hasText) {
                                Text("分享")
                            }
                        }
                        val link = if (mode == ScanMode.QR) scanWebLink(result.text) else null
                        if (link != null) {
                            TextButton(onClick = { onOpenLink(link) }) { Text("打开网页") }
                        }
                    }
                }
            }
        }
    }
}

internal fun scanWebLink(value: String): Uri? {
    val text = value.trim()
    val parsed = try {
        URI(text)
    } catch (_: URISyntaxException) {
        return null
    }
    if (parsed.rawAuthority.isNullOrEmpty() ||
        (!parsed.scheme.equals("http", ignoreCase = true) && !parsed.scheme.equals("https", ignoreCase = true))
    ) return null

    val uri = text.toUri().normalizeScheme()
    return uri.takeUnless { it.host.isNullOrBlank() }
}
