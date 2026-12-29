package com.leaf.hyperdragshare.codex

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One process-local result. No package, coordinates, text or media are retained. */
internal class HoldDiagnostics {
    enum class Outcome(val message: String) {
        PENDING("收到了按下事件，长按计时未完成"),
        DISABLED("识别未启动，请检查暂停状态、横屏开关和 Root 输入"),
        SHORT("松手时还未达到设定的长按时长，请等小窗出现再拖动"),
        MOVED("按住时移动过远，请先保持手指不动"),
        LOOKUP("未及时完成内容识别"),
        UNSTABLE("取样前页面已变化或取样超时，未使用后出现的菜单"),
        NO_TARGET("触点处没有可见的内容节点"),
        NO_REGION("触点处有控件，但没有可分享的文字或独立图片区域"),
        WINDOW_READ_FAILED("未能读取当前窗口内容，请检查服务连接"),
        TREE_LIMIT("页面内容较多，读取达到上限时仍未找到分享目标"),
        VIDEO("已避开视频播放区，长按交给原应用处理"),
        EXCLUDED("当前区域或应用规则不允许分享"),
        IMAGE("已找到图片区域，但未取得画面"),
        IMAGE_ACCESS("系统未允许无障碍取图，请检查服务是否仍已连接"),
        IMAGE_PROTECTED("当前窗口的内容受保护，无法取图"),
        IMAGE_INTERVAL("两次取图间隔过短，请稍等后重新按住"),
        HELD("已取得起手内容，预览前长按被中断"),
        SWITCHED("窗口状态变化，已取消本次长按，请查看排查记录"),
        CANCELLED("触摸被中断，请用单指重试"),
        RULE("当前应用的分享规则已更改，本次拖动已取消"),
        OVERLAY("已取到内容，小窗未能显示"),
        SHOWN("小窗已显示"),
    }

    data class Result(
        val time: Long,
        val durationMs: Long,
        val outcome: Outcome,
        val number: Long,
        val holdDurationMs: Long,
    ) {
        fun messageFor(reason: Outcome): String = if (reason == Outcome.SHORT) {
            "松手时还没满 ${HoldDuration.label(holdDurationMs)}，请等小窗出现再拖动"
        } else reason.message
    }

    private var current: Long? = null
    private var trace: HoldLog.Trace? = null

    @Synchronized
    fun traceFor(id: Long): HoldLog.Trace? = trace.takeIf { current == id }

    private var startTime = 0L
    private var holdDurationMs = HoldDuration.DEFAULT_MS
    private var outcome = Outcome.PENDING

    @Synchronized
    fun start(
        id: Long,
        enabled: Boolean,
        holdDurationMs: Long = HoldDuration.DEFAULT_MS,
        downAt: Long = SystemClock.uptimeMillis(),
    ) {
        current = id
        startTime = downAt
        this.holdDurationMs = holdDurationMs
        trace = HoldLog.begin(startTime)
        outcome = if (enabled) Outcome.PENDING else Outcome.DISABLED
    }

    @Synchronized
    fun mark(id: Long, stage: Outcome) {
        if (id != current) return
        outcome = stage
        if (stage == Outcome.SHOWN) trace?.note(HoldLog.Step.PREVIEW)
    }

    @Synchronized
    fun finish(id: Long, cancelled: Boolean, visible: Boolean) {
        if (id != current) return
        current = null
        if (!DragShareLog.isDebugEnabled()) return
        val duration = SystemClock.uptimeMillis() - startTime
        // Going back to the app and checking the result must not replace it with a tap.
        if (duration < minOf(holdDurationMs / 2, 1_000L)) return
        val reason = when {
            outcome == Outcome.MOVED || outcome == Outcome.SWITCHED || outcome == Outcome.DISABLED ||
                outcome == Outcome.VIDEO -> outcome
            cancelled -> Outcome.CANCELLED
            visible -> Outcome.SHOWN
            outcome == Outcome.SHOWN -> Outcome.CANCELLED
            duration < holdDurationMs &&
                (outcome == Outcome.HELD || outcome == Outcome.LOOKUP || outcome == Outcome.PENDING) -> Outcome.SHORT
            else -> outcome
        }
        val owner = trace ?: return
        synchronized(HoldLog) {
            if (!owner.isCurrent() || !DragShareLog.isDebugEnabled()) return
            if (reason == Outcome.SHOWN) owner.note(HoldLog.Step.UP)
            else owner.note(HoldLog.Step.END, reason)
            last.value = Result(System.currentTimeMillis(), duration, reason, owner.number, holdDurationMs)
        }
    }

    companion object {
        fun imageFailure(error: Throwable?): Outcome {
            val code = (error as? AccessibilityScreenshotter.Failure)?.code
            return when {
                error is SecurityException || code == AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                    Outcome.IMAGE_ACCESS
                code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> Outcome.IMAGE_INTERVAL
                Build.VERSION.SDK_INT >= 34 && code == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                    Outcome.IMAGE_PROTECTED
                else -> Outcome.IMAGE
            }
        }

        private val last = MutableStateFlow<Result?>(null)
        val recent = last.asStateFlow()

        fun reset() { last.value = null }
    }
}
