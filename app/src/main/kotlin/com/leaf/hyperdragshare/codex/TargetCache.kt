package com.leaf.hyperdragshare.codex

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable

/** Cache only package metadata and icon factories. Never retain a View, Activity or payload. */
internal object TargetCache {
    private data class Item(val component: ComponentName, val label: String, val icon: Drawable.ConstantState?)
    private data class Snapshot(val at: Long, val config: Int, val items: List<Item>)
    private val entries = mutableMapOf<String, Snapshot>()
    private var registered = false

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = invalidate()
    }

    @Synchronized
    fun invalidate() = entries.clear()

    private fun snapshotIcon(context: Context, icon: Drawable?): Drawable.ConstantState? {
        if (icon == null) return null
        icon.constantState?.let { return it }
        // A single custom icon without ConstantState must not defeat the entire cache.
        val side = (48f * context.resources.displayMetrics.density).toInt().coerceIn(36, 216)
        return runCatching { icon.toBitmap(side, side).toDrawable(context.resources).constantState }.getOrNull()
    }

    @Synchronized
    fun query(
        context: Context,
        mime: String,
        load: () -> List<ShareTarget> = { ShareTargetRepository.query(context, mime) },
    ): List<ShareTarget> {
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            // A ROM may refuse a dynamic receiver in the host. Expiry still bounds staleness.
            registered = runCatching {
                ContextCompat.registerReceiver(
                    context.applicationContext, changes, filter, ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }.isSuccess
        }
        val now = SystemClock.elapsedRealtime()
        val config = context.resources.configuration.hashCode()
        val cached = entries[mime]
        if (cached != null && cached.config == config && now - cached.at in 0L until 60_000L) {
            return cached.items.map {
                ShareTarget(it.component, it.label, it.icon?.newDrawable(context.resources)?.mutate())
            }
        }
        val items = load()
        if (items.isNotEmpty() && items.all { it.component != null }) {
            entries[mime] = Snapshot(now, config, items.map {
                Item(requireNotNull(it.component), it.label?.toString().orEmpty(), snapshotIcon(context, it.icon))
            })
        } else {
            entries.remove(mime)
        }
        return items
    }
}
