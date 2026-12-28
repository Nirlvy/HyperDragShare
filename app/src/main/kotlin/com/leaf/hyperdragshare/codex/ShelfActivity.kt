package com.leaf.hyperdragshare.codex

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ShelfActivity : ComponentActivity() {
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store by lazy { ShelfWork.store(applicationContext) }
    private var entries by mutableStateOf<List<ShelfItem>?>(null)
    private var busy by mutableIntStateOf(0)
    private var loadFailed by mutableStateOf(false)
    private var currentRequestId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = DragShareSettings.readLocal(this)
        val dark = prefs.colorMode == DragShareSettings.COLOR_DARK
        val canScan = ScanMode.enabled(prefs).isNotEmpty()
        val navigationScrim = android.graphics.Color.TRANSPARENT
        val barStyle = if (dark) SystemBarStyle.dark(navigationScrim)
            else SystemBarStyle.light(navigationScrim, navigationScrim)
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        setContent {
            val nextExpiry = entries?.mapNotNull { it.expiresAt() }?.minOrNull()
            LaunchedEffect(nextExpiry) {
                if (nextExpiry != null) {
                    delay((nextExpiry - System.currentTimeMillis()).coerceAtLeast(1L))
                    refresh()
                }
            }
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(
                    primary = Color(0xFF79D6B2),
                    secondaryContainer = Color(0xFF233C34),
                ) else lightColorScheme(
                    primary = Color(0xFF137A5A),
                    secondaryContainer = Color(0xFFDCEFE6),
                ),
            ) {
                ShelfScreen(
                    entries = entries,
                    busy = busy > 0,
                    loadFailed = loadFailed,
                    imageFile = { store.imageFile(it) },
                    onBack = { finish() },
                    onReload = ::refresh,
                    onClear = { edit { clearUnpinned() } },
                    onPin = { item -> edit { setPinned(item.id, !item.pinned) } },
                    onDelete = { item -> edit { delete(item.id) } },
                    onCopy = ::copy,
                    onShare = { openItem(it, scan = false) },
                    onScan = if (canScan) ({ openItem(it, scan = true) }) else null,
                )
            }
        }
        receive(intent, savedInstanceState?.getString(REQUEST_STATE_KEY))
    }

    override fun onStart() {
        super.onStart()
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(REQUEST_STATE_KEY, currentRequestId)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun receive(intent: Intent, restoredId: String? = null) {
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        val image = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        if (text == null && image == null) {
            currentRequestId = null
            return
        }
        val suffix = image?.let(::shelfImageSuffix)
        if ((text != null && image != null) || text?.isBlank() == true || (image != null && suffix == null)) {
            notify("无法暂存此内容")
            return
        }
        val id = intent.getStringExtra(EXTRA_REQUEST_ID)?.takeIf { ShelfStore.validRequestId(it) }
            ?: restoredId?.takeIf { ShelfStore.validRequestId(it) }
            ?: UUID.randomUUID().toString()
        currentRequestId = id
        val app = applicationContext
        // A user-confirmed import can finish while the Activity is being recreated or closed.
        val pending = ShelfWork.scope.async {
            val shelf = ShelfWork.store(app)
            val items = if (image != null && suffix != null) {
                shelf.saveImage(id, suffix) {
                    app.contentResolver.openInputStream(image) ?: throw IOException("Staged image missing")
                }
            } else {
                shelf.saveText(id, requireNotNull(text))
            }
            ShelfWork.scheduleCleanup(app, items)
            items
        }
        runOperation("无法暂存此内容") {
            entries = pending.await()
            loadFailed = false
        }
    }

    private fun refresh() {
        runOperation("无法读取暂存区", load = true) {
            entries = withContext(ShelfWork.io) {
                store.list().also { ShelfWork.scheduleCleanup(applicationContext, it) }
            }
            loadFailed = false
        }
    }

    private fun edit(action: ShelfStore.() -> List<ShelfItem>) {
        val app = applicationContext
        val pending = ShelfWork.scope.async {
            ShelfWork.store(app).action().also { ShelfWork.scheduleCleanup(app, it) }
        }
        runOperation("无法更新暂存区") {
            entries = pending.await()
        }
    }

    private fun copy(item: ShelfItem) {
        val text = (item.content as ShelfContent.Text).value
        runOperation("无法复制文字") {
            val clipboard = getSystemService(ClipboardManager::class.java)
            val clip = ClipData.newPlainText("暂存文字", text)
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
            requireNotNull(clipboard).setPrimaryClip(clip)
        }
    }

    private fun openItem(item: ShelfItem, scan: Boolean) {
        runOperation(if (scan) "无法打开图片识别" else "无法再次分享") {
            val content = item.content
            val image = if (content is ShelfContent.Image) {
                withContext(ShelfWork.io) {
                    stageShelfImage(applicationContext, store.imageFile(item), content.suffix)
                }
            } else null
            if (scan) {
                startActivity(
                    Intent(this, ScanActivity::class.java)
                        .putExtra(Intent.EXTRA_STREAM, requireNotNull(image)),
                )
            } else {
                MoreTargets.open(this, (content as? ShelfContent.Text)?.value, image)
            }
        }
    }

    private fun runOperation(message: String, load: Boolean = false, task: suspend () -> Unit) {
        busy++
        uiScope.launch {
            try {
                task()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (limit: ShelfStore.LimitReached) {
                notify(when (limit.limit) {
                    ShelfStore.Limit.ENTRIES -> "暂存区已满，请先删除一些内容"
                    ShelfStore.Limit.TEXT -> "文字超过 64 KB，无法暂存"
                    ShelfStore.Limit.IMAGE -> "图片超过 32 MB，无法暂存"
                    ShelfStore.Limit.STORAGE -> "图片暂存空间已满，请先删除一些图片"
                })
            } catch (_: Exception) {
                if (load) loadFailed = true
                if (!load || entries != null) notify(message)
            } finally {
                busy--
            }
        }
    }

    private fun notify(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        internal const val EXTRA_REQUEST_ID = "shelf_request_id"
        private const val REQUEST_STATE_KEY = "shelf_request_state"
    }
}

internal fun shelfImageSuffix(uri: Uri): String? {
    if (uri.scheme != "content" || !ImageStagingClient.isOwnAuthority(uri) ||
        uri.encodedQuery != null || uri.encodedFragment != null
    ) return null
    val name = uri.lastPathSegment ?: return null
    if (uri.encodedPath != "/shared/$name" || !ShelfStore.validRequestId(ShareUriToken.parse(name))) {
        return null
    }
    return ShareUriToken.suffix(name)
}

private fun stageShelfImage(context: Context, file: File, suffix: String): Uri {
    if (suffix == ShareUriToken.PNG_SUFFIX) return stagePngFile(context, file)
    // An older provider can expose a JPEG. The current streaming endpoint expects PNG.
    val bitmap = decodeShelfBitmap(file, 4096) ?: throw IOException("Shelf image unavailable")
    try {
        val converted = File.createTempFile("shelf-share-", ".png", context.cacheDir)
        try {
            converted.outputStream().use { BitmapEncoder.writePng(bitmap, it) }
            return stagePngFile(context, converted)
        } finally {
            converted.delete()
        }
    } finally {
        bitmap.recycle()
    }
}

private fun stagePngFile(context: Context, file: File): Uri {
    val staged = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { input ->
        val extras = Bundle().apply { putParcelable(ImageStagingClient.EXTRA_STREAM, input) }
        context.contentResolver.call(ImageStagingClient.BASE_URI, ImageStagingClient.METHOD_STAGE, null, extras)
            ?.getString(ImageStagingClient.RESULT_URI)
    }?.let(Uri::parse)
    if (staged == null || shelfImageSuffix(staged) != ShareUriToken.PNG_SUFFIX) {
        throw IOException("Unable to stage shelf image")
    }
    return staged
}

private fun decodeShelfBitmap(file: File, maxSide: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    val longest = maxOf(options.outWidth, options.outHeight)
    if (longest <= 0) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (longest / options.inSampleSize > maxSide) options.inSampleSize *= 2
    return BitmapFactory.decodeFile(file.path, options)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShelfScreen(
    entries: List<ShelfItem>?,
    busy: Boolean,
    loadFailed: Boolean,
    imageFile: (ShelfItem) -> File,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onClear: () -> Unit,
    onPin: (ShelfItem) -> Unit,
    onDelete: (ShelfItem) -> Unit,
    onCopy: (ShelfItem) -> Unit,
    onShare: (ShelfItem) -> Unit,
    onScan: ((ShelfItem) -> Unit)?,
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("暂存区") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        enabled = !busy && entries?.any { !it.pinned } == true,
                        onClick = { confirmClear = true },
                    ) { Text("清空未置顶") }
                },
            )
        },
    ) { insets ->
        when {
            entries == null && loadFailed -> {
                Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("暂存区读取失败")
                        TextButton(enabled = !busy, onClick = onReload) { Text("重试") }
                    }
                }
            }
            entries == null -> {
                Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            entries.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(insets).padding(horizontal = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Filled.CollectionsBookmark,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp),
                        )
                        Text("暂存区还没有内容", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "把文字或图片拖到分享菜单的「存入暂存区」，就可以稍后在这里使用。",
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(insets),
                    contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Text(
                            "未置顶的内容保留 7 天",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    items(entries, key = { it.id }) { item ->
                        ShelfCard(
                            item = item,
                            file = if (item.content is ShelfContent.Image) imageFile(item) else null,
                            enabled = !busy,
                            onPin = { onPin(item) },
                            onDelete = { deleteId = item.id },
                            onCopy = { onCopy(item) },
                            onShare = { onShare(item) },
                            onScan = onScan?.let { open -> { open(item) } },
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空未置顶内容？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClear()
                    },
                ) { Text("清空") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }

    val itemToDelete = entries?.firstOrNull { it.id == deleteId }
    if (itemToDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("删除这条暂存内容？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteId = null
                        onDelete(itemToDelete)
                    },
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ShelfCard(
    item: ShelfItem,
    file: File?,
    enabled: Boolean,
    onPin: () -> Unit,
    onDelete: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onScan: (() -> Unit)?,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val isImage = item.content is ShelfContent.Image
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (item.pinned) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (isImage) "图片" else "文字") + if (item.pinned) " · 已置顶" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    IconButton(onClick = { menuOpen = true }, enabled = enabled) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "管理这条内容")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(if (item.pinned) "取消置顶" else "置顶") },
                            onClick = {
                                menuOpen = false
                                onPin()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("删除") },
                            onClick = {
                                menuOpen = false
                                onDelete()
                            },
                        )
                    }
                }
            }
            val content = item.content
            if (content is ShelfContent.Text) {
                Text(
                    content.value,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (file != null) {
                ShelfImage(file)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (isImage && onScan != null) {
                    TextButton(enabled = enabled, onClick = onScan) { Text("识图扫码") }
                } else if (!isImage) {
                    TextButton(enabled = enabled, onClick = onCopy) { Text("复制") }
                }
                TextButton(enabled = enabled, onClick = onShare) { Text("分享") }
            }
        }
    }
}

@Composable
private fun ShelfImage(file: File) {
    val preview by produceState<Result<Bitmap?>?>(initialValue = null, key1 = file) {
        value = withContext(Dispatchers.IO) { runCatching { decodeShelfBitmap(file, 720) } }
    }
    val bitmap = preview?.getOrNull()
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "暂存图片",
            modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
            contentScale = ContentScale.Fit,
        )
    } else {
        Box(
            Modifier.fillMaxWidth().height(64.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (preview == null) "正在读取图片…" else "图片暂不可预览",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
