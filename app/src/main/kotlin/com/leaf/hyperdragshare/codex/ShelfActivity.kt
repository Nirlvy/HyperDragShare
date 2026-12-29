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
import android.view.DragEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Image
import top.yukonga.miuix.kmp.icon.extended.More
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Pin
import top.yukonga.miuix.kmp.menu.OverlayIconDropdownMenu
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
            ToolTheme(dark) {
                ShelfScreen(
                    entries = entries,
                    busy = busy > 0,
                    loadFailed = loadFailed,
                    imageFile = { store.imageFile(it) },
                    onBack = { finish() },
                    onReload = ::refresh,
                    onDrop = ::drop,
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

    private fun drop(event: DragEvent): Boolean {
        if (event.action != DragEvent.ACTION_DROP || busy > 0 || isFinishing || isDestroyed) return false
        val dropped = try {
            ShelfTransfer.parse(event.clipData, event.localState, DragShareSettings.readLocal(this))
        } catch (_: RuntimeException) { null }
        if (dropped == null) {
            notify("一次只能拖入一段纯文字或一张图片")
            return false
        }
        // A drop grant belongs to this Activity. Never retain the outer DragEvent or its source intent.
        val permission = if (dropped is ShelfTransfer.Drop.Image) {
            val grant = try { requestDragAndDropPermissions(event) } catch (_: RuntimeException) { null }
            if (grant == null) {
                notify("没有获得图片读取权限")
                return false
            }
            grant
        } else null
        val app = applicationContext
        runOperation("无法存入暂存区") {
            try {
                entries = withContext(ShelfWork.io) {
                    check(ShelfTransfer.allowed(DragShareSettings.readLocal(app), dropped is ShelfTransfer.Drop.Image))
                    ShelfTransfer.save(app, store, dropped).also { ShelfWork.scheduleCleanup(app, it) }
                }
                loadFailed = false
                notify("已存入暂存区")
            } finally {
                permission?.release()
            }
        }
        return true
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

internal fun stageShelfImage(context: Context, file: File, suffix: String): Uri {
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

@Composable
private fun ShelfScreen(
    entries: List<ShelfItem>?,
    busy: Boolean,
    loadFailed: Boolean,
    imageFile: (ShelfItem) -> File,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onDrop: (DragEvent) -> Boolean,
    onClear: () -> Unit,
    onPin: (ShelfItem) -> Unit,
    onDelete: (ShelfItem) -> Unit,
    onCopy: (ShelfItem) -> Unit,
    onShare: (ShelfItem) -> Unit,
    onScan: ((ShelfItem) -> Unit)?,
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val scrollBehavior = MiuixScrollBehavior()
    val canClear = !busy && entries?.any { !it.pinned } == true
    Scaffold(
        topBar = {
            TopAppBar(
                title = "暂存区",
                largeTitle = "暂存区",
                scrollBehavior = scrollBehavior,
                navigationIcon = { BackNavigationIcon(onClick = onBack) },
                actions = {
                    IconButton(enabled = canClear, onClick = { confirmClear = true }) {
                        Icon(
                            imageVector = MiuixIcons.Delete,
                            contentDescription = "清空未置顶",
                            tint = if (canClear) MiuixTheme.colorScheme.onBackground
                                else MiuixTheme.colorScheme.disabledOnSurface,
                        )
                    }
                },
            )
        },
    ) { insets ->
        val body = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)
        ShelfDragArea(insets, entries != null && !busy && !confirmClear && deleteId == null, onDrop) {
            if (entries.isNullOrEmpty()) {
                Column(
                    modifier = body.verticalScroll(rememberScrollState()).padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    when {
                        entries == null && loadFailed -> {
                            Text("暂存区读取失败", style = MiuixTheme.textStyles.title3)
                            TextButton(
                                text = "重试",
                                enabled = !busy,
                                onClick = onReload,
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                        entries == null -> CircularProgressIndicator()
                        else -> {
                            val context = LocalContext.current
                            val icon = remember(context) { ActionIcon.SHELF.drawable(context).bitmap.asImageBitmap() }
                            Image(icon, contentDescription = null, modifier = Modifier.size(56.dp))
                            Text("暂存区还没有内容", style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center)
                            Text(
                                "从分享菜单选择「存入暂存区」，或在分屏时拖入一段文字或一张图片。",
                                textAlign = TextAlign.Center,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                style = MiuixTheme.textStyles.body2,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = body.padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Text(
                            "长按内容可拖到其他窗口。未置顶的内容保留 7 天。",
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            style = MiuixTheme.textStyles.footnote1,
                            modifier = Modifier.padding(horizontal = 16.dp),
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

        if (confirmClear) {
            ShelfConfirmation(
                title = "清空未置顶内容？",
                action = "清空",
                onCancel = { confirmClear = false },
                onConfirm = {
                    confirmClear = false
                    onClear()
                },
            )
        }

        val itemToDelete = entries?.firstOrNull { it.id == deleteId }
        if (itemToDelete != null) {
            ShelfConfirmation(
                title = "删除这条暂存内容？",
                action = "删除",
                onCancel = { deleteId = null },
                onConfirm = {
                    deleteId = null
                    onDelete(itemToDelete)
                },
            )
        }
    }
}

@Composable
private fun ShelfConfirmation(title: String, action: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    OverlayDialog(show = true, title = title, onDismissRequest = onCancel) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", onClick = onCancel, modifier = Modifier.weight(1f))
            TextButton(
                text = action,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
            )
        }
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
    val isImage = item.content is ShelfContent.Image
    val labelColor = if (item.pinned) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                imageVector = when {
                    item.pinned -> MiuixIcons.Pin
                    isImage -> MiuixIcons.Image
                    else -> MiuixIcons.Notes
                },
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = labelColor,
            )
            Text(
                (if (isImage) "图片" else "文字") + if (item.pinned) " · 已置顶" else "",
                style = MiuixTheme.textStyles.footnote1,
                color = labelColor,
                modifier = Modifier.weight(1f),
            )
            OverlayIconDropdownMenu(
                enabled = enabled,
                entry = DropdownEntry(
                    items = listOf(
                        DropdownItem(text = if (item.pinned) "取消置顶" else "置顶", onClick = onPin),
                        DropdownItem(text = "删除", onClick = onDelete),
                    ),
                ),
            ) {
                Icon(
                    imageVector = MiuixIcons.More,
                    contentDescription = "管理这条内容",
                    tint = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSurface,
                )
            }
        }
        val content = item.content
        Box(Modifier.fillMaxWidth().shelfDragSource(item, file, enabled)) {
            if (content is ShelfContent.Text) {
                Text(
                    content.value,
                    style = MiuixTheme.textStyles.body1,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (file != null) {
                ShelfImage(file)
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val secondary = if (isImage) onScan else onCopy
            if (secondary != null) {
                TextButton(
                    text = if (isImage) "识图扫码" else "复制",
                    enabled = enabled,
                    onClick = secondary,
                    modifier = Modifier.weight(1f),
                    insideMargin = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                )
            }
            TextButton(
                text = "分享",
                enabled = enabled,
                onClick = onShare,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
            )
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
            modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Fit,
        )
    } else {
        Box(
            Modifier.fillMaxWidth().height(64.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (preview == null) "正在读取图片…" else "图片暂不可预览",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}
