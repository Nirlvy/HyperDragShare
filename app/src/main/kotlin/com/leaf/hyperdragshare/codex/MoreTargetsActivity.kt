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

internal object MoreTargets {
    const val METHOD = "create_target_picker"
    private const val PICKER = "picker"
    private const val TEXT = "text"
    private const val IMAGE = "image"

    fun create(context: Context, args: Bundle): Bundle {
        val text = args.getString(TEXT)
        val image = args.getParcelable(IMAGE, Uri::class.java)
        require((text != null) xor (image != null))
        if (image != null) {
            require(image.scheme == "content" && ImageStagingClient.isOwnAuthority(image))
            require(image.pathSegments.size == 2 && image.pathSegments.first() == "shared")
            require(ShareUriToken.parse(image.lastPathSegment) != null)
        }
        val intent = Intent(context, MoreTargetsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_STREAM, image)
        val picker = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        return Bundle().apply { putParcelable(PICKER, picker) }
    }

    @Suppress("DEPRECATION")
    fun open(context: Context, text: String?, image: Uri?) {
        val data = Bundle().apply { putString(TEXT, text); putParcelable(IMAGE, image) }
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
