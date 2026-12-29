package com.leaf.hyperdragshare.codex

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.asStateFlow

/** Process-local status exposed to the settings UI. The service shares the app process. */
internal object AccessibilityRuntimeStatus {
    data class Input(
        val connected: Boolean = false,
        val listening: Boolean = false,
        val receivedDown: Boolean = false,
    )
    private val state = MutableStateFlow(Input())
    val input = state.asStateFlow()

    fun setConnected(value: Boolean) {
        state.value = if (value) state.value.copy(connected = true) else Input()
    }

    fun setRootInputReady(open: Boolean, receivedDown: Boolean = false) {
        val listening = open && state.value.connected
        val next = Input(state.value.connected, listening, listening && receivedDown)
        if (state.value == next) return
        state.value = next
        HoldLog.inputChanged(next)
    }

    // The manager can omit an enabled service that is not currently bound. The secure
    // setting is read-only here. Only the match for this exact component leaves this call.
    fun isServiceEnabled(context: Context): Boolean? {
        val self = ComponentName(context, DragShareAccessibilityService::class.java)
        return try {
            val configured = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
            containsService(configured, self)
        } catch (_: RuntimeException) {
            // On a restricted ROM a live binding is positive evidence. An empty list is inconclusive.
            runCatching {
                context.getSystemService(AccessibilityManager::class.java)
                    ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    ?.any { entry ->
                        val info = entry.resolveInfo?.serviceInfo
                        info != null && info.packageName == self.packageName && info.name == self.className
                    }
            }.getOrNull()?.takeIf { it }
        }
    }

    internal fun containsService(configured: String?, self: ComponentName): Boolean =
        configured.orEmpty().splitToSequence(':').any { ComponentName.unflattenFromString(it) == self }

    // Observed by a started screen, listening tile, or the optional Debug history. No polling, permission changes or Root probes.
    fun observeServiceSwitch(context: Context) = callbackFlow {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        val registered = runCatching {
            resolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer,
            )
        }.isSuccess
        trySend(Unit)
        awaitClose { if (registered) runCatching { resolver.unregisterContentObserver(observer) } }
    }.conflate().map { isServiceEnabled(context) }.distinctUntilChanged().flowOn(Dispatchers.IO)
}
