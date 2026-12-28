package com.leaf.hyperdragshare.codex

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal enum class AppRule(val title: String) {
    INHERIT("跟随全局"), OFF("禁用"), EDGE("仅边缘触发"), TEXT("仅文字"), IMAGE("仅图片"), DRAG("拖动后显示");

    fun allows(image: Boolean): Boolean = when (this) {
        OFF -> false
        TEXT -> !image
        IMAGE -> image
        else -> true
    }

    fun trigger(global: Int): Int = when (this) {
        EDGE -> DragShareSettings.PREVIEW_EDGE
        DRAG -> DragShareSettings.PREVIEW_AFTER_MOVE
        else -> global
    }

    fun choices(): List<AppRule> = entries.filter { it != EDGE && it != DRAG || it == this }

    fun displayTitle(): String = if (this == EDGE || this == DRAG) "旧版 · $title" else title

    companion object {
        fun decode(value: String): Map<String, AppRule> = buildMap {
            for (line in value.lineSequence()) {
                val pkg = line.substringBefore('=')
                val rule = AppRule.entries.firstOrNull { it.name == line.substringAfter('=', "") }
                if (pkg.isNotBlank() && rule != null && rule != INHERIT) put(pkg, rule)
            }
        }

        fun encode(values: Map<String, AppRule>): String = values.filterValues { it != INHERIT }
            .toSortedMap().entries.joinToString("\n") { it.key + "=" + it.value.name }

        fun resolve(settings: DragShareSettings, source: String?): AppRule = when {
            settings.rules.isEmpty() -> INHERIT
            source.isNullOrBlank() -> EDGE
            else -> settings.rules[source] ?: INHERIT
        }
    }
}

/** Portal payloads do not identify the originating package. Resolve only for custom rules. */
internal object PortalSourceApp {
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "drag-share-source").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())
    private val component = Regex("""\bu\d+\s+([A-Za-z][\w.]*)/""")

    fun parse(line: String?): String? = line?.let { component.find(it)?.groupValues?.get(1) }
        ?.takeUnless { it == PORTAL_PACKAGE || it == "com.android.systemui" }

    fun resolve(context: Context, reply: (String?) -> Unit) {
        val app = context.applicationContext
        var answered = false
        fun complete(pkg: String?) {
            if (answered) return
            answered = true
            reply(pkg)
        }
        val timeout = Runnable { complete(null) }
        main.postDelayed(timeout, 320L)
        worker.execute {
            val pkg = runCatching { foreground(app) }.getOrNull()
            main.post {
                main.removeCallbacks(timeout)
                complete(pkg)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun foreground(context: Context): String? {
        // An unprivileged getRunningTasks() can return the caller's own task, not the top app.
        if (context.checkSelfPermission("android.permission.REAL_GET_TASKS") ==
            PackageManager.PERMISSION_GRANTED
        ) {
            val task = runCatching {
                context.getSystemService(ActivityManager::class.java).getRunningTasks(1).firstOrNull()
            }.getOrNull()
            val pkg = task?.topActivity?.packageName
            if (!pkg.isNullOrBlank() && pkg != PORTAL_PACKAGE && pkg != "com.android.systemui") return pkg
        }
        // Fixed command, no user input and no persistent record of the returned activity.
        val process = ProcessBuilder(
            "su", "-c", "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'",
        ).start()
        return try {
            if (!process.waitFor(270, TimeUnit.MILLISECONDS)) null
            else process.inputStream.bufferedReader().use { parse(it.readLine()) }
        } finally {
            process.destroy()
        }
    }
}
