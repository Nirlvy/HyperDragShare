package com.leaf.hyperdragshare.codex

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object DropTools {
    const val SHELF = "builtin:shelf"
    const val OCR = "builtin:ocr"
    const val QR = "builtin:qr"
    val keys = setOf(SHELF, OCR, QR)

    fun all(context: Context): List<ShareTarget> = keys.map { target(context, it) }

    fun visible(context: Context, prefs: DragShareSettings, image: Boolean): List<ShareTarget> =
        keys.filter { (image || it == SHELF) && prefs.isTargetVisible(it) }.map { target(context, it) }

    private fun target(context: Context, key: String): ShareTarget {
        val (title, icon) = when (key) {
            SHELF -> "存入暂存区" to "存"
            OCR -> "提取文字" to "字"
            QR -> "识别二维码" to "码"
            else -> error("Unknown tool")
        }
        return ShareTarget.action(key, title, QuickMenu.badge(context, icon))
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
            DropTools.OCR, DropTools.QR -> {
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
        require(picker.creatorPackage == "com.leaf.hyperdragshare.codex")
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

/** Non-exported, opened only on an explicit drop on More. No public copy before selection. */
class MoreTargetsActivity : ComponentActivity() {
    private var committed = false

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val staged = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        val payload = if (staged == null) CapturedContent.text(intent.getStringExtra(Intent.EXTRA_TEXT), null, null)
            else CapturedContent.stagedImage()
        if (payload == null) {
            finish()
            return
        }
        val prefs = DragShareSettings.readLocal(this)
        setContent {
            var apps by remember { mutableStateOf<List<ShareTarget>?>(null) }
            var query by remember { mutableStateOf("") }
            LaunchedEffect(Unit) {
                apps = withContext(Dispatchers.IO) {
                    val targets = runCatching {
                        TargetCache.query(applicationContext, payload.mimeType())
                    }.getOrDefault(emptyList())
                    ShareTargetRepository.orderForSettings(targets, prefs, payload.isImage())
                        .map { QuickMenu.decorate(applicationContext, it, prefs) }
                }
            }
            val dark = prefs.colorMode == DragShareSettings.COLOR_DARK
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                ModalBottomSheet(onDismissRequest = { finish() }) {
                    Column(Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            label = { Text("搜索分享应用") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                        val visible = apps?.filter {
                            it.label.toString().contains(query.trim(), true) || it.packageName().contains(query.trim(), true)
                        }
                        LazyColumn(Modifier.heightIn(max = 480.dp)) {
                            if (visible.isNullOrEmpty()) {
                                item { Text(if (visible == null) "加载中…" else "没有匹配的应用", Modifier.padding(24.dp)) }
                            } else {
                                items(visible, key = { it.key().orEmpty() }) { target ->
                                    ListItem(
                                        headlineContent = { Text(target.label.toString()) },
                                        supportingContent = { Text(target.packageName()) },
                                        leadingContent = { TargetIcon(target) },
                                        modifier = Modifier.clickable {
                                            if (!committed) {
                                                committed = true
                                                val shared = ImageStagingClient.publishShared(this@MoreTargetsActivity, staged)
                                                val ok = ShareLauncher.launch(
                                                    this@MoreTargetsActivity, payload, target, shared ?: staged, staged, null,
                                                )
                                                if (ok) finish() else {
                                                    committed = false
                                                    Toast.makeText(this@MoreTargetsActivity, "无法打开该应用", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
