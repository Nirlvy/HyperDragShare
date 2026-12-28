package com.leaf.hyperdragshare.codex

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.flow.MutableStateFlow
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
        state.value = Input(state.value.connected, listening, listening && receivedDown)
    }

    fun isServiceEnabled(context: Context?): Boolean {
        if (context == null) {
            return false
        }
        try {
            val manager = context.getSystemService(
                Context.ACCESSIBILITY_SERVICE,
            ) as AccessibilityManager?
            if (manager == null) {
                return false
            }
            val services = manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK,
            )
            for (service in services) {
                if (service?.resolveInfo?.serviceInfo == null) {
                    continue
                }
                val packageName = service.resolveInfo.serviceInfo.packageName
                val className = service.resolveInfo.serviceInfo.name
                if (context.packageName == packageName &&
                    (
                        DragShareAccessibilityService::class.java.name == className ||
                            className.endsWith(".DragShareAccessibilityService")
                        )
                ) {
                    return true
                }
            }
        } catch (_: Throwable) {
            // Settings remains usable on ROMs that restrict this lookup.
        }
        return false
    }
}
