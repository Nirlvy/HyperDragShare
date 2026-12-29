package com.leaf.hyperdragshare.codex

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/** A Debug-only hint about our own process. Never read a trace, description, or other apps' history. */
internal data class LastAppExit(val time: Long, val reason: String) {
    companion object {
        fun read(context: Context): LastAppExit? {
            if (!DragShareSettings.readLocal(context).debugEnabled) return null
            return runCatching {
                val app = context.packageName
                val exit = context.getSystemService(ActivityManager::class.java)
                    ?.getHistoricalProcessExitReasons(app, 0, 5)
                    ?.firstOrNull { it.processName == app } ?: return null
                LastAppExit(exit.timestamp, reasonLabel(exit.reason))
            }.getOrNull()
        }

        internal fun reasonLabel(reason: Int): String = when {
            reason == ApplicationExitInfo.REASON_CRASH || reason == ApplicationExitInfo.REASON_CRASH_NATIVE ->
                "应用崩溃"
            reason == ApplicationExitInfo.REASON_ANR -> "应用无响应"
            reason == ApplicationExitInfo.REASON_LOW_MEMORY -> "系统内存不足"
            reason == ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "资源占用过高"
            reason == ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "权限发生变化"
            Build.VERSION.SDK_INT >= 34 && reason == ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "应用更新"
            reason == ApplicationExitInfo.REASON_USER_REQUESTED ->
                if (Build.VERSION.SDK_INT >= 34) "系统记录为用户请求停止，可能包含清理任务"
                else "系统记录为用户请求停止，也可能是应用更新"
            reason == ApplicationExitInfo.REASON_SIGNALED -> "进程收到终止信号"
            else -> "其他原因"
        }
    }
}
