package com.leaf.hyperdragshare.codex

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.core.content.edit
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Debug-only history shared by the service and settings process. No free-form input or Logcat. */
internal object HoldLog {
    const val LIMIT = 160
    enum class Step(val label: String) {
        START("开始记录"), SWITCH_ON("系统开关已开"), SWITCH_OFF("系统开关已关"),
        SWITCH_UNKNOWN("无法读取系统开关"), INITIAL_OFFLINE("开始记录时服务未连接"),
        INITIAL_NO_INPUT("开始记录时服务已连接，触摸输入尚未就绪"),
        INITIAL_LISTENING("开始记录时服务已连接，触摸输入已就绪，等待首次按下"),
        INITIAL_DOWN("开始记录时服务已连接，已收到按下"),
        BOUND("服务已连接"), UNBOUND("服务已解绑"),
        DESTROYED("服务已销毁"), INTERRUPT("服务收到中断"), SCREEN_OFF("屏幕关闭"),
        SCREEN_ON("屏幕点亮"), UNLOCK("已解锁"), INPUT_STOP("触摸输入停止"),
        INPUT_WAIT("等待读取触摸"), INPUT_READY("触摸输入已就绪"), FIRST_DOWN("已收到按下"),
        INPUT_RETRY("自动重连触摸输入"), INPUT_MANUAL("手动重连触摸输入"),
        INPUT_FAILED("自动重试已用完"), ATTACHED("已挂载小窗"), PREVIEW("拖动准备完成"), MOVE("已开始拖动"),
        NODE_TEXT("将页面提供的文字用于文字菜单"), OCR_TEXT("已自动提取文字，使用文字菜单"),
        REGION_IMAGE("已保留图片区域，使用图片菜单"),
        REGION_LOCKED("已锁定起手图片，后续重复浮卡可跳过"),
        REGION_PARTIAL("触点附近的页面结构读取不完整"),
        REGION_PAGE("触点处只有大范围页面，未发现局部边界"),
        REGION_CONTAINER("触点处只有组合区域，没有独立图片层"),
        REGION_BLANK("触点处有独立区域，缺少图片标识"),
        REGION_TAGGED("触点处有带标识的独立区域，未满足取图条件"),
        PORTAL_PROBE("收到传送门取图回调"),
        PORTAL_MATCH("取图来源、时间、触点和区域匹配，等待图片"),
        PORTAL_RECEIVED("已收到本次识别图片"),
        PORTAL_BITMAP("已匹配传送门本次交付的图片，仅用于识图扫码"),
        PORTAL_LATE("预览已显示，已在拖动前补上识别图片"),
        PORTAL_MOVED("手指已移动，停止接收新的识别图片"),
        PORTAL_EXPIRED("已超过本次图片接收时限"),
        PORTAL_DISABLED("当前状态或设置不允许接收识别图片"),
        PORTAL_INVALID("传送门返回的图片不可用"),
        PORTAL_TEXT("传送门只交付了文件名，没有可识别图片"),
        PORTAL_NONE("未在有效按压期内收到传送门取图回调"),
        PORTAL_MISMATCH("回调与按压来源、时间或区域不匹配"),
        PORTAL_REJECTED("页面或手势已变化，未使用本次图片"),
        PORTAL_PENDING("回调已匹配，截止时没有收到可用图片"),
        PORTAL_UNSUPPORTED("收到回调，未取得可匹配的图片或文字信息"),
        PORTAL_CARD_SKIPPED("传送门请求挂载浮卡，本次已通知跳过"),
        PORTAL_CARD_ALLOWED("传送门请求挂载浮卡，当前未接管，已放行"),
        FILE_ATTACHMENT("附件以文件名控件显示，仅匹配传送门图片"),
        FILE_REGION("页面提供图片文件名，已保留局部画面供识别"),
        FILE_PICK("页面提供图片文件名，没有可用画面，可手动选图识别"),
        FILE_TREE("未能完整读取页面，跳过局部取图"),
        FILE_SHAPE("文件名区域过窄、过大或超出屏幕"),
        FILE_AMBIGUOUS("未找到唯一的图片区域或有其他内容重叠"),
        FILE_PROTECTED("图片区域与受保护控件或播放器重叠"),
        FILE_CAPTURE("局部取图失败"), FILE_CHANGED("局部画面返回前页面已变化"),
        FILE_LATE("局部画面超出取样时限"), FILE_PENDING("显示预览时局部取图仍未完成"),
        MENU("已显示目标菜单"), HIGHLIGHT("已高亮目标"), UP("收到松手"),
        NO_DRAG("小窗出现后未拖动足够距离"), NO_MENU("松手时菜单未展开"),
        NO_TARGET("松手前未选中目标"), LEFT_TARGET("松手时已离开原目标"),
        DROP("松手时仍命中已选目标"), CANCEL("拖动被取消"),
        WINDOW_GONE("原窗口移除"), OTHER_APP("检测到其他来源的窗口事件"),
        OWN_NOTICE("收到本应用的窗口通知"), FOREIGN_NOTICE("收到来源应用以外的窗口通知"),
        PORTAL_NOTICE("收到传送门的窗口通知"), OWN_ACTIVITY("本应用页面打开，取消拖动"),
        PORTAL_OVERLAY("传送门通知对应系统浮层"), PORTAL_CARD("已识别聚焦的传送门主浮卡"),
        OVERLAY_FOCUS("临时浮层取得焦点，原窗口仍在前台，松手时复核"),
        SOURCE_PANE("原应用临时窗口活动，原窗口仍有焦点"),
        PORTAL_FRONT("传送门浮层占用焦点和活动状态，下方仅有原应用窗口"),
        OTHER_APPLICATION("前台为另一应用窗口"),
        OTHER_SYSTEM("焦点在未确认的系统浮层"),
        OTHER_PREVIEW("焦点在未确认的无障碍覆盖层"),
        OTHER_INPUT("焦点在输入法窗口"),
        WINDOW_UNREADABLE("无法读取当前窗口列表"), FOCUS_LOST("原窗口焦点无法确认，取消拖动"),
        FOCUS_TRANSFER("其他窗口已取得焦点或成为活动应用窗口，取消拖动"),
        PANE_UNLISTED("通知窗口不在可交互列表，原窗口仍在前台"),
        PANE_NO_ID("窗口通知未提供编号，原窗口仍在前台"),
        PANE_PASSIVE("原窗口仍在前台，保留拖动并在松手时复核"),
        FOCUS_BLOCK("松手时无法确认原窗口焦点，已阻止交付"),
        OWN_OVERLAY("已识别本应用预览浮层"), TRANSIENT("已识别临时系统窗口"),
        EARLY_NOTICE("预览前收到其他来源的窗口通知，取消本次长按"),
        STAGING("等待图片准备"), IMAGE_FAILED("图片准备失败"), TIMEOUT("图片准备超时"),
        ABANDONED("已取消等待图片"), ACTION("已请求执行操作"), FAILED("操作失败"),
        COPIED("已复制"), SAVED("已保存"), OPEN_REQUESTED("已请求打开目标"),
        END("长按结束"),
    }

    data class Entry(
        val time: Long,
        val step: Step,
        val number: Long = 0,
        val elapsed: Long = 0,
        val outcome: HoldDiagnostics.Outcome? = null,
    ) {
        fun line(): String {
            val prefix = DateFormat.format("MM-dd HH:mm:ss", time)
            val detail = if (number > 0) " #$number +${elapsed}ms" else ""
            return "$prefix$detail  ${outcome?.message ?: step.label}"
        }

        fun encode() = "$time ${step.name} $number $elapsed ${outcome?.name ?: "-"}"
    }

    private val history = MutableStateFlow<List<Entry>>(emptyList())
    val entries = history.asStateFlow()
    private var preferences: SharedPreferences? = null
    private var observer: Job? = null
    private var generation = 0L
    private var sequence = 0L

    @Synchronized
    fun configure(context: Context, enabled: Boolean) {
        if (!enabled) {
            observer?.cancel()
            observer = null
            if (preferences != null) clear()
            preferences = null
            return
        }
        if (preferences != null) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("hold_diagnostics", Context.MODE_PRIVATE)
        preferences = prefs
        history.value = prefs.getString("history", null).orEmpty().lines().takeLast(LIMIT).mapNotNull { line ->
            val fields = line.split(' ')
            if (fields.size != 5) return@mapNotNull null
            runCatching {
                Entry(
                    fields[0].toLong(), Step.valueOf(fields[1]), fields[2].toLong(), fields[3].toLong(),
                    fields[4].takeUnless { it == "-" }?.let { HoldDiagnostics.Outcome.valueOf(it) },
                )
            }.getOrNull()
        }
        sequence = history.value.maxOfOrNull { it.number } ?: 0L
        record(Step.START)
        val input = AccessibilityRuntimeStatus.input.value
        record(when {
            !input.connected -> Step.INITIAL_OFFLINE
            input.receivedDown -> Step.INITIAL_DOWN
            input.listening -> Step.INITIAL_LISTENING
            else -> Step.INITIAL_NO_INPUT
        })
        val initialGeneration = generation
        observer = CoroutineScope(Dispatchers.IO).launch {
            var initial = true
            AccessibilityRuntimeStatus.observeServiceSwitch(app).collect { enabledNow ->
                synchronized(this@HoldLog) {
                    if (observer !== coroutineContext[Job]) return@collect
                    // Do not restore the startup snapshot if Clear won the race with the first read.
                    if (initial) {
                        initial = false
                        if (initialGeneration != generation) return@collect
                    }
                    record(when (enabledNow) {
                        true -> Step.SWITCH_ON
                        false -> Step.SWITCH_OFF
                        null -> Step.SWITCH_UNKNOWN
                    })
                }
            }
        }
    }

    fun inputChanged(input: AccessibilityRuntimeStatus.Input) = record(when {
        input.receivedDown -> Step.FIRST_DOWN
        input.listening -> Step.INPUT_READY
        else -> Step.INPUT_STOP
    })

    @Synchronized
    fun clear() {
        generation++
        history.value = emptyList()
        preferences?.edit { clear() }
        HoldDiagnostics.reset()
    }

    @Synchronized
    fun record(step: Step) {
        if (preferences != null) append(Entry(System.currentTimeMillis(), step))
    }

    private fun append(entry: Entry) {
        val prefs = preferences ?: return
        val next = (history.value + entry).takeLast(LIMIT)
        history.value = next
        prefs.edit { putString("history", next.joinToString("\n") { it.encode() }) }
    }

    @Synchronized
    fun begin(start: Long): Trace? = if (preferences != null) Trace(generation, start) else null

    class Trace(private val epoch: Long, private val start: Long) {
        var number = 0L
            private set
        private val seen = mutableSetOf<Step>()

        // Main thread only. Report the optional crop only when the picker is offered.
        var fileIssue = Step.FILE_PENDING
        var fileFailure: HoldDiagnostics.Outcome? = null

        fun isCurrent(): Boolean = synchronized(HoldLog) { epoch == generation && preferences != null }

        // At most one entry per milestone, even if the pointer re-enters a target many times.
        fun note(step: Step, outcome: HoldDiagnostics.Outcome? = null) = synchronized(HoldLog) {
            if (isCurrent() && seen.add(step)) {
                if (number == 0L) number = ++sequence
                append(Entry(System.currentTimeMillis(), step, number, SystemClock.uptimeMillis() - start, outcome))
            }
        }
    }

    fun report(context: Context): String {
        val snapshot = entries.value
        val exit = LastAppExit.read(context)
        val switch = when (AccessibilityRuntimeStatus.isServiceEnabled(context)) {
            true -> "开"
            false -> "关"
            null -> "未知"
        }
        val input = AccessibilityRuntimeStatus.input.value
        return buildString {
            appendLine("HyperDragShare ${BuildConfig.VERSION_NAME} · Android API ${Build.VERSION.SDK_INT}")
            appendLine("导出时  系统开关 $switch")
            if (synchronized(this@HoldLog) { preferences != null }) {
                appendLine("导出时  ${XposedServiceStatus.describePortal()}")
                appendLine("传送门上次握手  ${ModuleActivation.lastHandshake(context)}（历史记录）")
            }
            appendLine("服务连接 ${input.connected} · 输入就绪 ${input.listening} · 收到按下 ${input.receivedDown}")
            if (exit != null) appendLine("上次进程退出  ${DateFormat.format("MM-dd HH:mm:ss", exit.time)}  ${exit.reason}")
            appendLine("仅记录本应用运行期间观察到的状态。请求打开目标不代表对方已收到内容。")
            snapshot.forEach { appendLine(it.line()) }
        }
    }

    @Throws(IOException::class)
    fun export(context: Context, destination: Uri) {
        val epoch = synchronized(this) {
            checkNotNull(preferences)
            generation
        }
        val report = report(context)
        val output = context.contentResolver.openOutputStream(destination, "wt") ?: throw IOException()
        output.bufferedWriter().use {
            synchronized(this) { check(preferences != null && generation == epoch) }
            it.write(report)
        }
    }
}
