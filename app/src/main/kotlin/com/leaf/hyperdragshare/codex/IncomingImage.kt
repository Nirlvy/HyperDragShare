package com.leaf.hyperdragshare.codex

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import androidx.core.content.IntentCompat

/** Accept one externally granted attachment. Never forward the incoming intent to the private tools. */
class IncomingImageActivity : ScanPanelActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val image = IncomingImage.read(this, intent)
        if (image == null) {
            toast("请分享一张可读取的图片")
            finish()
            return
        }
        showScan(image)
    }

    internal override fun enabledModes(prefs: DragShareSettings): List<ScanMode> {
        val modes = ScanMode.enabled(prefs)
        if (prefs.isPaused() || !prefs.imageSharingEnabled || modes.isEmpty()) {
            toast(if (prefs.isPaused()) "拖动分享已暂停" else "请在设置中开启图片分享和识图扫码")
            return emptyList()
        }
        return modes
    }
}

internal object IncomingImage {
    private val imageType = Regex("""image/(?:\*|[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,126})""")
    private val authority = Regex("""[a-zA-Z0-9_-]+(?:\.[a-zA-Z0-9_-]+)*""")
    private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private const val BROADER_GRANT = Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION

    fun read(context: Context, incoming: Intent): Uri? {
        try {
            // Some file managers let Android resolve a VIEW type from the URI.
            // The provider's actual image MIME is checked again before opening the stream.
            val type = incoming.type
            if (type == null && incoming.action != Intent.ACTION_VIEW) return null
            if ((type != null && !imageType.matches(type)) || incoming.selector != null ||
                incoming.flags and READ == 0 || incoming.flags and BROADER_GRANT != 0
            ) return null

            val stream = if (incoming.hasExtra(Intent.EXTRA_STREAM)) {
                IntentCompat.getParcelableExtra(incoming, Intent.EXTRA_STREAM, Uri::class.java) ?: return null
            } else null
            val clip = incoming.clipData?.let {
                if (it.itemCount != 1) return null
                val item = it.getItemAt(0)
                if (item.intent != null) return null
                item.uri ?: return null
            }
            val data = incoming.data
            val image = when (incoming.action) {
                Intent.ACTION_SEND -> stream ?: clip
                Intent.ACTION_VIEW -> data
                else -> null
            } ?: return null
            if (stream != null && stream != image || clip != null && clip != image ||
                data != null && data != image
            ) return null
            // Matching the encoded authority also excludes user IDs and escaped separators.
            val provider = image.encodedAuthority ?: return null
            if (image.scheme != ContentResolver.SCHEME_CONTENT || provider.length > 255 ||
                !authority.matches(provider) || provider.equals(ImageStagingClient.AUTHORITY, ignoreCase = true)
            ) return null

            // Verify the grant itself. LocalScanner checks the provider MIME and bytes on the IO thread.
            return image.takeIf {
                context.checkUriPermission(it, Process.myPid(), Process.myUid(), READ) ==
                    PackageManager.PERMISSION_GRANTED
            }
        } catch (_: RuntimeException) {
            // Malformed parcelables and revoked grants must not reach the scanner.
            return null
        }
    }
}
