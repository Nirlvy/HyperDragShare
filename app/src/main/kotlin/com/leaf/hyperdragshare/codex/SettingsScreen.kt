package com.leaf.hyperdragshare.codex

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.ViewConfiguration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.view.WindowCompat
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.ui.NavDisplay
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarState
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Home
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.SelectAll
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.menu.OverlayIconDropdownMenu
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import kotlinx.coroutines.CoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.appiconloader.AppIconLoader
import java.util.LinkedHashSet
import java.util.Locale
import kotlin.math.roundToInt

private const val ORDER_LIST_INDEX_OFFSET = 1

private sealed interface SettingsRoute : NavKey {
    data object Main : SettingsRoute
    data object Visibility : SettingsRoute
    data object Order : SettingsRoute
    data object Blacklist : SettingsRoute
    data object AppRules : SettingsRoute
    data object Licenses : SettingsRoute
}

private enum class MainTab(val label: String, val icon: ImageVector) {
    Home("主页", MiuixIcons.Home),
    Settings("设置", MiuixIcons.Settings),
    About("关于", MiuixIcons.Info),
}

@Composable
internal fun DragShareSettingsApp(context: Context) {
    var settings by remember { mutableStateOf(DragShareSettings.readLocal(context)) }
    val backStack = remember { mutableStateListOf<NavKey>(SettingsRoute.Main) }
    // Hoisted above the navigation container so pushing and popping a sub page keeps the
    // selected tab, the scroll offsets and the collapsed title state of every tab.
    val pagerState = rememberPagerState(pageCount = { MainTab.entries.size })
    val homeListState = rememberLazyListState()
    val homeTopAppBarState = rememberTopAppBarState()
    val settingsListState = rememberLazyListState()
    val settingsTopAppBarState = rememberTopAppBarState()
    val aboutListState = rememberLazyListState()
    val dark = settings.colorMode == DragShareSettings.COLOR_DARK
    val themeController = remember(dark) {
        ThemeController(if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
    }

    val persist: (DragShareSettings) -> Unit = { next ->
        next.saveLocal(context)
        if (next.textSharingEnabled && next.preloadTextSegmenter &&
            (!settings.textSharingEnabled || !settings.preloadTextSegmenter)
        ) {
            TextSegmenter.preload(context)
        }
        settings = next
    }
    // A tile click can happen while this Activity remains visible behind the shade.
    DisposableEffect(context) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                val fresh = DragShareSettings.readLocal(context)
                if (fresh.pauseUntilMillis != settings.pauseUntilMillis) settings = fresh
            }
        }
        context.contentResolver.registerContentObserver(DragShareSettings.settingsUri(), false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    val currentSettings = rememberUpdatedState(settings)
    val currentPersist = rememberUpdatedState(persist)
    val currentDark = rememberUpdatedState(dark)
    val settingsEntryProvider = remember(backStack) {
        entryProvider<NavKey> {
            entry(SettingsRoute.Main) {
                MainShell(
                    context = context,
                    settings = currentSettings.value,
                    dark = currentDark.value,
                    pagerState = pagerState,
                    homeListState = homeListState,
                    homeTopAppBarState = homeTopAppBarState,
                    settingsListState = settingsListState,
                    settingsTopAppBarState = settingsTopAppBarState,
                    aboutListState = aboutListState,
                    isTopEntry = backStack.size == 1,
                    onOpenVisibility = { backStack.add(SettingsRoute.Visibility) },
                    onOpenOrder = { backStack.add(SettingsRoute.Order) },
                    onOpenBlacklist = { backStack.add(SettingsRoute.Blacklist) },
                    onOpenRules = { backStack.add(SettingsRoute.AppRules) },
                    onOpenLicenses = { backStack.add(SettingsRoute.Licenses) },
                    persist = currentPersist.value,
                )
            }
            entry(SettingsRoute.Visibility) {
                VisibilityPage(
                    context = context,
                    settings = currentSettings.value,
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
                    persist = currentPersist.value,
                )
            }
            entry(SettingsRoute.Order) {
                OrderPage(
                    context = context,
                    settings = currentSettings.value,
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
                    persist = currentPersist.value,
                )
            }
            entry(SettingsRoute.Blacklist) {
                AccessibilityBlacklistPage(
                    context = context,
                    settings = currentSettings.value,
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
                    persist = currentPersist.value,
                )
            }
            entry(SettingsRoute.AppRules) {
                AccessibilityBlacklistPage(
                    context = context,
                    settings = currentSettings.value,
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
                    persist = currentPersist.value,
                    rulesOnly = true,
                )
            }
            entry(SettingsRoute.Licenses) {
                DragShareOpenSourceLicensePage(
                    dark = currentDark.value,
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
                )
            }
        }
    }
    val entries = rememberDecoratedNavEntries(
        backStack = backStack,
        entryProvider = settingsEntryProvider,
    )

    MiuixTheme(controller = themeController) {
        SyncSystemBars(dark)
        NavDisplay(
            entries = entries,
            modifier = Modifier.fillMaxSize(),
            onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
        )
    }
}

@Stable
private class MainTabState(
    val pagerState: PagerState,
    private val coroutineScope: CoroutineScope,
) {
    // Tracked separately from the pager so the navigation bar highlights the target tab as soon
    // as it is tapped instead of waiting for the scroll animation to settle.
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set

    fun syncPage() {
        selectedPage = pagerState.currentPage
    }

    fun animateToPage(page: Int) {
        selectedPage = page
        coroutineScope.launch { pagerState.animateScrollToPage(page) }
    }
}

/** Window insets for a page inside the pager: the shell owns the top and bottom bars. */
@Composable
internal fun pageWindowInsets(): WindowInsets =
    WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)

@Composable
private fun MainShell(
    context: Context,
    settings: DragShareSettings,
    dark: Boolean,
    pagerState: PagerState,
    homeListState: LazyListState,
    homeTopAppBarState: TopAppBarState,
    settingsListState: LazyListState,
    settingsTopAppBarState: TopAppBarState,
    aboutListState: LazyListState,
    isTopEntry: Boolean,
    onOpenVisibility: () -> Unit,
    onOpenOrder: () -> Unit,
    onOpenBlacklist: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenLicenses: () -> Unit,
    persist: (DragShareSettings) -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val tabState = remember(pagerState, coroutineScope) { MainTabState(pagerState, coroutineScope) }
    val currentPage = pagerState.currentPage
    LaunchedEffect(currentPage) { tabState.syncPage() }

    // The bottom bar samples the pager content only. Each page owns a separate backdrop for its
    // own top bar; capturing a tree that consumes the same LayerBackdrop is what previously
    // caused RenderThread recursion on HyperOS.
    val barBackdrop = rememberDragShareBarBackdrop()
    val barColor = if (barBackdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface

    BackHandler(enabled = isTopEntry && tabState.selectedPage != 0) {
        tabState.animateToPage(0)
    }

    Scaffold(
        bottomBar = {
            DragShareBlurredTopBar(backdrop = barBackdrop, blurActive = barBackdrop != null) {
                NavigationBar(
                    color = barColor,
                    showDivider = barBackdrop == null,
                ) {
                    MainTab.entries.forEachIndexed { index, tab ->
                        NavigationBarItem(
                            selected = tabState.selectedPage == index,
                            onClick = { tabState.animateToPage(index) },
                            icon = tab.icon,
                            label = tab.label,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        val bottomInnerPadding = innerPadding.calculateBottomPadding()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (barBackdrop != null) Modifier.layerBackdrop(barBackdrop) else Modifier),
        ) {
            HorizontalPager(state = pagerState) { page ->
                when (page) {
                    MainTab.Home.ordinal -> HomePage(
                        persist = persist,
                        context = context,
                        settings = settings,
                        dark = dark,
                        listState = homeListState,
                        topAppBarState = homeTopAppBarState,
                        bottomInnerPadding = bottomInnerPadding,
                    )

                    MainTab.Settings.ordinal -> SettingsPage(
                        context = context,
                        settings = settings,
                        listState = settingsListState,
                        topAppBarState = settingsTopAppBarState,
                        bottomInnerPadding = bottomInnerPadding,
                        onOpenVisibility = onOpenVisibility,
                        onOpenOrder = onOpenOrder,
                        onOpenBlacklist = onOpenBlacklist,
                        onOpenRules = onOpenRules,
                        persist = persist,
                    )

                    else -> DragShareAboutPage(
                        context = context,
                        dark = dark,
                        listState = aboutListState,
                        bottomInnerPadding = bottomInnerPadding,
                        onOpenLicenses = onOpenLicenses,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomePage(
    persist: (DragShareSettings) -> Unit,
    context: Context,
    settings: DragShareSettings,
    dark: Boolean,
    listState: LazyListState,
    topAppBarState: TopAppBarState,
    bottomInnerPadding: Dp,
) {
    val scrollBehavior = MiuixScrollBehavior(state = topAppBarState)
    val barBackdrop = rememberDragShareBarBackdrop()
    val barColor = if (barBackdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface
    val accessibilityMode = settings.isAccessibilityCaptureMode()
    // Detection lives in ActivationMonitor, so returning to this tab shows the retained result
    // instead of probing root and the portal again.
    val snapshot by rememberActivationSnapshot(context, settings.contentCaptureMode)

    Scaffold(
        topBar = {
            DragShareBlurredTopBar(backdrop = barBackdrop, blurActive = barBackdrop != null) {
                TopAppBar(
                    title = "HyperDragShare",
                    largeTitle = "HyperDragShare",
                    color = barColor,
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        popupHost = { },
        contentWindowInsets = pageWindowInsets(),
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (barBackdrop != null) Modifier.layerBackdrop(barBackdrop) else Modifier),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = paddingValues,
            ) {
                item(key = "activation-status") {
                    ActivationStatusCard(
                        snapshot = snapshot,
                        dark = dark,
                        onClick = if (accessibilityMode) {
                            { openAccessibilitySettings(context) }
                        } else {
                            // In portal mode the card is the manual re-check: a stopped portal
                            // is started again and the reports are awaited once more.
                            { ActivationMonitor.refresh(context, false) }
                        },
                    )
                }
                item(key = "pause-drag") {
                    HomeActionsCard(context, settings, persist, snapshot.serviceEnabled)
                }
                item(key = "activation-checks-title") {
                    SmallTitle(text = "检测项")
                }
                item(key = "activation-checks") {
                    ActivationChecksCard(snapshot = snapshot)
                }
                item(key = "home-bottom-inset") {
                    Spacer(modifier = Modifier.height(bottomInnerPadding + 20.dp))
                }
            }
        }
    }
}

@Composable
private fun DragModePreference(
    context: Context,
    settings: DragShareSettings,
    persist: (DragShareSettings) -> Unit,
    onNeedsService: () -> Unit,
) {
    val current = DragMode.current(settings)
    val modes = current.choices()
    var replacement by remember(current) { mutableStateOf<DragMode?>(null) }
    fun applyMode(mode: DragMode) {
        val next = settings.withDragMode(mode)
        if (next !== settings) persist(next)
        if (next.isAccessibilityCaptureMode() && !AccessibilityRuntimeStatus.isServiceEnabled(context)) {
            onNeedsService()
        }
    }
    OverlayDropdownPreference(
        title = "分享手势",
        startAction = { OptionIcon(ActionIcon.DRAG) },
        summary = current.hint(settings),
        items = modes.map { it.title },
        selectedIndex = modes.indexOf(current),
        onSelectedIndexChange = { index ->
            val chosen = modes[index]
            if (current.legacy && chosen != current) replacement = chosen else applyMode(chosen)
        },
    )
    replacement?.let { chosen ->
        OverlayDialog(
            show = true,
            title = "切换到“${chosen.title}”？",
            summary = "切换后不能再选“${current.title}”。其他设置会保留。",
            onDismissRequest = { replacement = null },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = "保留原手势",
                    onClick = { replacement = null },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "切换",
                    onClick = { replacement = null; applyMode(chosen) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
private fun AccessibilityEnableDialog(context: Context, onDismiss: () -> Unit) {
    OverlayDialog(
        show = true,
        title = "开启无障碍服务",
        summary = "请在系统设置中开启「${context.getString(R.string.accessibility_service_label)}」。无障碍读取按住的文字或截取图片区域，Root 用于跟踪手指移动和松手。",
        onDismissRequest = { onDismiss() },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = "暂不",
                onClick = { onDismiss() },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = "打开设置",
                onClick = {
                    onDismiss()
                    openAccessibilitySettings(context)
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

@Composable
private fun HomeActionsCard(
    context: Context,
    settings: DragShareSettings,
    persist: (DragShareSettings) -> Unit,
    serviceEnabled: Boolean?,
) {
    var showAccessibilityDialog by remember { mutableStateOf(false) }
    if (showAccessibilityDialog) AccessibilityEnableDialog(context) { showAccessibilityDialog = false }
    val restarting by ActivationMonitor.portalRestarting.collectAsState()
    val until = settings.pauseUntilMillis
    var paused by remember(until) { mutableStateOf(settings.isPaused()) }
    val owner = LocalView.current.context as? LifecycleOwner
    LaunchedEffect(owner, until) {
        // One wake-up at expiry. Recheck immediately when returning after sleep.
        suspend fun updateExpiry() {
            paused = settings.isPaused()
            if (paused) {
                delay((until - System.currentTimeMillis()).coerceAtLeast(0L))
                paused = false
            }
        }
        if (owner == null) updateExpiry()
        else owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { updateExpiry() }
    }
    Card(modifier = Modifier.padding(horizontal = 12.dp).padding(top = 12.dp)) {
        DragModePreference(context, settings, persist) { showAccessibilityDialog = true }
        if (settings.isAccessibilityCaptureMode() && serviceEnabled == false) {
            ArrowPreference(
                title = "开启无障碍服务",
                startAction = { OptionIcon(ActionIcon.ACCESS) },
                summary = "无障碍读取图文，Root 跟踪按下、移动和松手。",
                onClick = { showAccessibilityDialog = true },
            )
        }
        if (settings.holdDrag && settings.debugEnabled) {
            val latest by HoldDiagnostics.recent.collectAsState()
            BasicComponent(
                title = "最近一次长按",
                summary = latest?.let {
                    val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(it.time))
                    val duration = "${it.durationMs / 1000}.${it.durationMs % 1000 / 100}"
                    "$time · ${duration} 秒\n${it.outcome.message}"
                } ?: "暂无记录。确认下方 Root 输入已收到触摸，再到其他应用按满 3 秒，松手后返回查看。",
            )
        }
        ArrowPreference(
            title = if (paused) "立即恢复拖动分享" else "暂停拖动分享 15 分钟",
            startAction = { OptionIcon(if (paused) ActionIcon.RESUME else ActionIcon.PAUSE) },
            summary = if (paused) {
                val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(until))
                "已暂停，将在 $time 自动恢复"
            } else {
                "临时关闭拖动小窗，保留当前设置"
            },
            onClick = {
                val now = System.currentTimeMillis()
                val next = if (settings.isPaused(now)) 0L else now + DragShareSettings.PAUSE_DURATION_MILLIS
                persist(copySettings(settings, pauseUntilMillis = next))
            },
        )
        if (settings.isPortalCaptureMode() || restarting) ArrowPreference(
            title = if (restarting) "正在重启传送门…" else "重启传送门",
            startAction = { OptionIcon(ActionIcon.RESTART) },
            summary = if (restarting) "正在确认传送门进程" else "更新模块或小窗卡住时使用，需要 Root 权限",
            enabled = !restarting,
            onClick = { ActivationMonitor.restartPortal(context) },
        )
    }
}

@Composable
private fun OptionIcon(icon: ActionIcon) {
    val context = LocalView.current.context
    val bitmap = remember(context, icon) { icon.drawable(context).bitmap.asImageBitmap() }
    Image(bitmap, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(32.dp))
}

@Composable
private fun SettingsPage(
    context: Context,
    settings: DragShareSettings,
    listState: LazyListState,
    topAppBarState: TopAppBarState,
    bottomInnerPadding: Dp,
    onOpenVisibility: () -> Unit,
    onOpenOrder: () -> Unit,
    onOpenBlacklist: () -> Unit,
    onOpenRules: () -> Unit,
    persist: (DragShareSettings) -> Unit,
) {
    var showAccessibilityDialog by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val exportLogLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { destination ->
        if (destination != null && settings.debugEnabled) {
            coroutineScope.launch {
                val failure = withContext(Dispatchers.IO) {
                    try {
                        DragShareLog.exportTo(context, destination)
                        null
                    } catch (error: Throwable) {
                        error.message ?: error.javaClass.simpleName
                    }
                }
                Toast.makeText(
                    context,
                    if (failure == null) "日志已导出" else "导出日志失败：$failure",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var edgeTriggerDp by remember(settings.edgeTriggerDp) {
        mutableFloatStateOf(settings.edgeTriggerDp.toFloat())
    }
    var scrollSpeed by remember(settings.scrollSpeedDpPerSecond) {
        mutableFloatStateOf(settings.scrollSpeedDpPerSecond.toFloat())
    }
    var simpleOpacity by remember(settings.simpleMenuOpacityPercent) {
        mutableFloatStateOf(settings.simpleMenuOpacityPercent.toFloat())
    }
    var simpleCornerRadius by remember(settings.simpleMenuCornerRadiusDp) {
        mutableFloatStateOf(settings.simpleMenuCornerRadiusDp.toFloat())
    }
    var simpleEdgeDistance by remember(settings.simpleMenuEdgeDistanceDp) {
        mutableFloatStateOf(settings.simpleMenuEdgeDistanceDp.toFloat())
    }
    var iconOpacity by remember(settings.iconOpacityPercent) {
        mutableFloatStateOf(settings.iconOpacityPercent.toFloat())
    }
    var modernBlurRadius by remember(settings.modernBlurRadiusDp) {
        mutableFloatStateOf(settings.modernBlurRadiusDp.toFloat())
    }
    var modernGlassOpacity by remember(settings.modernGlassOpacityPercent) {
        mutableFloatStateOf(settings.modernGlassOpacityPercent.toFloat())
    }
    var accessibilityLongPressTimeout by remember(settings.accessibilityLongPressTimeoutMillis) {
        mutableFloatStateOf(
            settings.resolveAccessibilityLongPressTimeoutMillis(
                ViewConfiguration.getLongPressTimeout(),
            ).toFloat(),
        )
    }
    var accessibilitySensitivity by remember(settings.accessibilityRecognitionSensitivityPercent) {
        mutableFloatStateOf(settings.accessibilityRecognitionSensitivityPercent.toFloat())
    }
    val scrollBehavior = MiuixScrollBehavior(state = topAppBarState)
    val barBackdrop = rememberDragShareBarBackdrop()
    val barColor = if (barBackdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface

    Scaffold(
        topBar = {
            DragShareBlurredTopBar(backdrop = barBackdrop, blurActive = barBackdrop != null) {
                TopAppBar(
                    title = "设置",
                    largeTitle = "设置",
                    color = barColor,
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        popupHost = { },
        contentWindowInsets = pageWindowInsets(),
    ) { paddingValues ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // The list itself is the snapshot source for the top bar blur.
                .then(if (barBackdrop != null) Modifier.layerBackdrop(barBackdrop) else Modifier)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = paddingValues,
        ) {
            item(key = "menu-title") { SmallTitle(text = "分享菜单") }
            item(key = "menu-preferences") {
                Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                    ArrowPreference(
                        title = "顺序与固定",
                        startAction = { OptionIcon(ActionIcon.SORT) },
                        summary = "文字和图片分别排序，点应用可固定或改名",
                        onClick = onOpenOrder,
                    )
                    ArrowPreference(
                        title = "显示哪些入口",
                        startAction = { OptionIcon(ActionIcon.VISIBLE) },
                        summary = "选择要显示的操作和应用",
                        onClick = onOpenVisibility,
                    )
                    ArrowPreference(
                        title = "暂存区",
                        startAction = { OptionIcon(ActionIcon.SHELF) },
                        summary = if (settings.compactMenu) "在“更多”里选择暂存，未置顶的图文保留 7 天"
                            else "查看、置顶或分享图文，未置顶的内容保留 7 天",
                        onClick = { context.startActivity(Intent(context, ShelfActivity::class.java)) },
                    )
                    if (settings.textSharingEnabled) ArrowPreference(
                        title = "自定义文字动作",
                        startAction = { OptionIcon(ActionIcon.CUSTOM) },
                        summary = "按关键词匹配网站，用拖出的文字搜索",
                        onClick = { context.startActivity(Intent(context, CustomActionsActivity::class.java)) },
                    )
                }
            }
            item(key = "content-title") { SmallTitle(text = "识别与分享") }
            item(key = "content-preferences") {
                Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                    if (!settings.usesDragOverride) OverlayDropdownPreference(
                        title = "内容获取方式",
                        summary = if (settings.isPortalCaptureMode()) {
                            "由传送门识别图文，跟手拖动需要 Root"
                        } else {
                            "无障碍读取图文，Root 跟踪手指移动"
                        },
                        items = listOf("传送门", "无障碍"),
                        selectedIndex = settings.contentCaptureMode.coerceIn(0, 1),
                        onSelectedIndexChange = { selected ->
                            val mode = if (selected == DragShareSettings.CONTENT_CAPTURE_ACCESSIBILITY) {
                                DragShareSettings.CONTENT_CAPTURE_ACCESSIBILITY
                            } else {
                                DragShareSettings.CONTENT_CAPTURE_PORTAL
                            }
                            persist(copySettings(settings, contentCaptureMode = mode))
                            if (mode == DragShareSettings.CONTENT_CAPTURE_ACCESSIBILITY
                                && !AccessibilityRuntimeStatus.isServiceEnabled(context)
                            ) {
                                showAccessibilityDialog = true
                            }
                        },
                    )
                    ArrowPreference(
                        title = "按应用设置",
                        startAction = { OptionIcon(ActionIcon.APPS) },
                        summary = "已设置 ${settings.rules.size} 个应用，可禁用或限制分享内容",
                        onClick = onOpenRules,
                    )
                    ArrowPreference(
                        title = "跳过的应用",
                        startAction = { OptionIcon(ActionIcon.EXCLUDE) },
                        summary = if (settings.isPortalCaptureMode()) {
                            "打开传送门的系统黑名单"
                        } else {
                            "无障碍不会读取这些应用的内容"
                        },
                        onClick = {
                            if (settings.isPortalCaptureMode()) {
                                coroutineScope.launch {
                                    val started = withContext(Dispatchers.IO) {
                                        ModuleActivation.openPortalBlacklistSettings()
                                    }
                                    if (!started) {
                                        Toast.makeText(
                                            context,
                                            "无法打开传送门应用黑名单",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            } else {
                                onOpenBlacklist()
                            }
                        },
                    )
                    SwitchPreference(
                        title = "文字分享",
                        summary = "允许拖动文字到分享菜单",
                        checked = settings.textSharingEnabled,
                        onCheckedChange = { checked ->
                            persist(copySettings(settings, textSharingEnabled = checked))
                        },
                    )
                    SwitchPreference(
                        title = "图片分享",
                        summary = if (settings.usesDragOverride) "可分享图片，也能取可识别的视频画面" else "允许拖动图片到分享菜单",
                        checked = settings.imageSharingEnabled,
                        onCheckedChange = { checked ->
                            persist(copySettings(settings, imageSharingEnabled = checked))
                        },
                    )
                }
            }
            item(key = "appearance-title") { SmallTitle(text = "外观") }
            item(key = "appearance-preferences") {
                Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                    OverlayDropdownPreference(
                        title = "菜单样式",
                        summary = "仅影响拖拽时的悬浮菜单",
                        items = listOf("简洁", "流光", "环形", "现代"),
                        selectedIndex = settings.uiStyle.coerceIn(0, 3),
                        onSelectedIndexChange = { selected ->
                            persist(copySettings(settings, uiStyle = selected.coerceIn(0, 3)))
                        },
                    )
                    if (settings.uiStyle == DragShareSettings.STYLE_SIMPLE || settings.isModernStyle()) {
                        OverlayDropdownPreference(
                            title = "菜单位置",
                            summary = "选择分享菜单出现的屏幕边缘",
                            items = listOf("上", "下", "左", "右", "近手方向"),
                            selectedIndex = settings.simpleMenuPosition.coerceIn(0, 4),
                            onSelectedIndexChange = { selected ->
                                persist(
                                    copySettings(
                                        settings,
                                        simpleMenuPosition = selected.coerceIn(0, 4),
                                    ),
                                )
                            },
                        )
                    }
                    OverlayDropdownPreference(
                        title = "颜色",
                        items = listOf("浅色", "深色"),
                        selectedIndex = if (settings.colorMode == DragShareSettings.COLOR_DARK) 1 else 0,
                        onSelectedIndexChange = { selected ->
                            persist(
                                copySettings(
                                    settings,
                                    colorMode = if (selected == 1) {
                                        DragShareSettings.COLOR_DARK
                                    } else {
                                        DragShareSettings.COLOR_LIGHT
                                    },
                                ),
                            )
                        },
                    )
                }
            }
            item(key = "advanced") {
                Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                    ArrowPreference(
                        title = if (advanced) "收起高级设置" else "高级设置",
                        startAction = { OptionIcon(ActionIcon.RULES) },
                        summary = "菜单偏好、手势反馈、识别和滚动参数",
                        onClick = { advanced = !advanced },
                    )
                }
            }
            if (advanced) {
                item(key = "menu-options-title") { SmallTitle(text = "菜单偏好") }
                item(key = "menu-options") {
                    Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                        SwitchPreference(
                            title = "精简分享菜单",
                            summary = "按屏宽显示常用操作和最多 4 个应用，已固定的入口保留",
                            checked = settings.compactMenu,
                            onCheckedChange = { persist(copySettings(settings, compactMenu = it)) },
                        )
                        if (settings.compactMenu) {
                            SwitchPreference(
                                title = "优先最近使用",
                                summary = "最多补入 2 个最近使用的入口，关闭后清空记录",
                                checked = settings.showRecent,
                                onCheckedChange = { persist(copySettings(settings, showRecent = it)) },
                            )
                        }
                        if (settings.textSharingEnabled) {
                            SwitchPreference(
                                title = "推荐文字操作",
                                summary = "在本机识别链接和地址等，选择对应操作才执行",
                                checked = settings.suggestions,
                                onCheckedChange = { persist(copySettings(settings, suggestions = it)) },
                            )
                        }
                        SwitchPreference(
                            title = "触发时轻震",
                            summary = "小窗出现时反馈一次，遵循系统触感设置",
                            checked = settings.hapticFeedback,
                            onCheckedChange = { persist(copySettings(settings, hapticFeedback = it)) },
                        )
                        if (!settings.usesDragOverride) SwitchPreference(
                            title = "阻止背景滑动",
                            summary = "小窗出现后尝试锁定原页面，等待拖动时仍可正常操作",
                            checked = settings.blockBackgroundScroll,
                            onCheckedChange = { checked ->
                                persist(copySettings(settings, blockBackgroundScroll = checked))
                            },
                        )
                        SwitchPreference(
                            title = "手指移开时关闭分享菜单",
                            summary = "移回触发区域可以再次展开菜单",
                            checked = settings.closeMenuWhenPointerLeaves,
                            onCheckedChange = { checked ->
                                persist(
                                    copySettings(
                                        settings,
                                        closeMenuWhenPointerLeaves = checked,
                                    ),
                                )
                            },
                        )
                    }
                }
                item(key = "recognition-title") { SmallTitle(text = "内容识别") }
                item(key = "recognition-options") {
                    Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                        if (settings.isAccessibilityCaptureMode()) {
                            SwitchPreference(
                                title = "横屏启用识别",
                                summary = "横屏时也允许无障碍读取长按内容",
                                checked = settings.accessibilityLandscapeRecognitionEnabled,
                                onCheckedChange = { checked ->
                                    persist(
                                        copySettings(
                                            settings,
                                            accessibilityLandscapeRecognitionEnabled = checked,
                                        ),
                                    )
                                },
                            )
                            SwitchPreference(
                                title = "跳过输入框和滑块",
                                summary = "编辑文字、调节进度或评分时不弹窗",
                                checked = settings.accessibilitySkipEditableControls,
                                onCheckedChange = { checked ->
                                    persist(copySettings(settings, accessibilitySkipEditableControls = checked))
                                },
                            )
                        }
                        if (settings.isAccessibilityCaptureMode() && !settings.usesDragOverride) {
                            SliderPreference(
                                title = "长按时间",
                                summary = "按住超过设定时间后开始识别",
                                value = accessibilityLongPressTimeout,
                                valueText = "${accessibilityLongPressTimeout.roundToInt()} ms",
                                valueRange = DragShareSettings.MIN_ACCESSIBILITY_LONG_PRESS_TIMEOUT_MILLIS.toFloat()
                                    ..DragShareSettings.MAX_ACCESSIBILITY_LONG_PRESS_TIMEOUT_MILLIS.toFloat(),
                                steps = 18,
                                showKeyPoints = true,
                                keyPoints = listOf(250f, 400f, 500f, 600f, 800f, 1000f, 1200f),
                                onValueChange = { accessibilityLongPressTimeout = it },
                                onValueChangeFinished = {
                                    persist(
                                        copySettings(
                                            settings,
                                            accessibilityLongPressTimeoutMillis =
                                                accessibilityLongPressTimeout.roundToInt(),
                                        ),
                                    )
                                },
                            )
                            SliderPreference(
                                title = "长按容错",
                                summary = "只影响识别前允许的手指晃动范围",
                                value = accessibilitySensitivity,
                                valueText = "${accessibilitySensitivity.roundToInt()}%",
                                valueRange = DragShareSettings
                                    .MIN_ACCESSIBILITY_RECOGNITION_SENSITIVITY_PERCENT.toFloat()
                                    ..DragShareSettings
                                        .MAX_ACCESSIBILITY_RECOGNITION_SENSITIVITY_PERCENT.toFloat(),
                                steps = 5,
                                showKeyPoints = true,
                                keyPoints = listOf(50f, 75f, 100f, 125f, 150f, 175f, 200f),
                                onValueChange = { accessibilitySensitivity = it },
                                onValueChangeFinished = {
                                    persist(
                                        copySettings(
                                            settings,
                                            accessibilityRecognitionSensitivityPercent =
                                                accessibilitySensitivity.roundToInt(),
                                        ),
                                    )
                                },
                            )
                        }
                        if (settings.textSharingEnabled) {
                            SwitchPreference(
                                title = "预加载分词库",
                                summary = "启动时在后台加载词典，缩短首次打开文本分词的等待",
                                checked = settings.preloadTextSegmenter,
                                onCheckedChange = { checked ->
                                    persist(copySettings(settings, preloadTextSegmenter = checked))
                                },
                            )
                        }
                        AnimatedVisibility(visible = settings.imageSharingEnabled) {
                            OverlayDropdownPreference(
                                title = "图片存放位置",
                                summary = if (settings.sharedCopyLocation
                                    == DragShareSettings.SHARED_COPY_LOCATION_MODULE
                                ) {
                                    "临时图片只存放在模块内，相册里看不到。少数接收方可能无法读取。"
                                } else {
                                    "接收方读不到图片时可试用公共副本。副本会出现在相册里，最长保留 10 分钟。"
                                },
                                items = listOf("公共目录", "模块目录（默认）"),
                                selectedIndex = settings.sharedCopyLocation.coerceIn(
                                    DragShareSettings.SHARED_COPY_LOCATION_PUBLIC,
                                    DragShareSettings.SHARED_COPY_LOCATION_MODULE,
                                ),
                                onSelectedIndexChange = { selected ->
                                    persist(copySettings(settings, sharedCopyLocation = selected))
                                },
                            )
                        }
                    }
                }
                item(key = "appearance-details-title") { SmallTitle(text = "外观细节") }
                item(key = "appearance-details") {
                    Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                        if (settings.uiStyle == DragShareSettings.STYLE_SIMPLE) {
                            SliderPreference(
                                title = "背景不透明度",
                                value = simpleOpacity,
                                valueText = "${simpleOpacity.roundToInt()}%",
                                valueRange = DragShareSettings.MIN_SIMPLE_MENU_OPACITY_PERCENT.toFloat()
                                    ..DragShareSettings.MAX_SIMPLE_MENU_OPACITY_PERCENT.toFloat(),
                                steps = 15,
                                showKeyPoints = true,
                                keyPoints = listOf(20f, 40f, 60f, 80f, 100f),
                                onValueChange = { simpleOpacity = it },
                                onValueChangeFinished = {
                                    persist(
                                        copySettings(
                                            settings,
                                            simpleMenuOpacityPercent = simpleOpacity.roundToInt(),
                                        ),
                                    )
                                },
                            )
                            SliderPreference(
                                title = "背景圆角",
                                value = simpleCornerRadius,
                                valueText = "${simpleCornerRadius.roundToInt()} dp",
                                valueRange = DragShareSettings.MIN_SIMPLE_MENU_CORNER_RADIUS_DP.toFloat()
                                    ..DragShareSettings.MAX_SIMPLE_MENU_CORNER_RADIUS_DP.toFloat(),
                                steps = 16,
                                showKeyPoints = true,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                                onValueChange = { simpleCornerRadius = it },
                                onValueChangeFinished = {
                                    persist(
                                        copySettings(
                                            settings,
                                            simpleMenuCornerRadiusDp = simpleCornerRadius.roundToInt(),
                                        ),
                                    )
                                },
                            )
                            SliderPreference(
                                title = "菜单到边缘距离",
                                value = simpleEdgeDistance,
                                valueText = "${simpleEdgeDistance.roundToInt()} dp",
                                valueRange = DragShareSettings.MIN_SIMPLE_MENU_EDGE_DISTANCE_DP.toFloat()
                                    ..DragShareSettings.MAX_SIMPLE_MENU_EDGE_DISTANCE_DP.toFloat(),
                                steps = 16,
                                showKeyPoints = true,
                                keyPoints = listOf(0f, 8f, 16f, 32f, 64f),
                                onValueChange = { simpleEdgeDistance = it },
                                onValueChangeFinished = {
                                    persist(
                                        copySettings(
                                            settings,
                                            simpleMenuEdgeDistanceDp = simpleEdgeDistance.roundToInt(),
                                        ),
                                    )
                                },
                            )
                        } else if (settings.isModernStyle()) {
                            SliderPreference(
                                title = "模糊半径",
                                summary = "HyperOS 局部背景模糊强度",
                                value = modernBlurRadius,
                                valueText = "${modernBlurRadius.roundToInt()} dp",
                                valueRange = DragShareSettings.MIN_MODERN_BLUR_RADIUS_DP.toFloat()
                                    ..DragShareSettings.MAX_MODERN_BLUR_RADIUS_DP.toFloat(),
                                steps = 30,
                                showKeyPoints = true,
                                keyPoints = listOf(0f, 20f, 40f, 60f, 100f, 150f),
                                onValueChange = { modernBlurRadius = it },
                                onValueChangeFinished = {
                                    persist(
                                        copySettings(
                                            settings,
                                            modernBlurRadiusDp = modernBlurRadius.roundToInt(),
                                        ),
                                    )
                                },
                            )
                            SliderPreference(
                                title = "模糊不透明度",
                                value = modernGlassOpacity,
                                valueText = "${modernGlassOpacity.roundToInt()}%",
                                valueRange = DragShareSettings.MIN_MODERN_GLASS_OPACITY_PERCENT.toFloat()
                                    ..DragShareSettings.MAX_MODERN_GLASS_OPACITY_PERCENT.toFloat(),
                                steps = 18,
                                showKeyPoints = true,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 90f),
                                onValueChange = { modernGlassOpacity = it },
                                onValueChangeFinished = {
                                    persist(
                                        copySettings(
                                            settings,
                                            modernGlassOpacityPercent = modernGlassOpacity.roundToInt(),
                                        ),
                                    )
                                },
                            )
                        }
                        SliderPreference(
                            title = "图标不透明度",
                            summary = "同时影响应用图标和名称",
                            value = iconOpacity,
                            valueText = "${iconOpacity.roundToInt()}%",
                            valueRange = DragShareSettings.MIN_ICON_OPACITY_PERCENT.toFloat()
                                ..DragShareSettings.MAX_ICON_OPACITY_PERCENT.toFloat(),
                            steps = 20,
                            showKeyPoints = true,
                            keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                            onValueChange = { iconOpacity = it },
                            onValueChangeFinished = {
                                persist(
                                    copySettings(
                                        settings,
                                        iconOpacityPercent = iconOpacity.roundToInt(),
                                    ),
                                )
                            },
                        )
                    }
                }
                item(key = "threshold-title") {
                    SmallTitle(text = "滚动参数")
                }
                item(key = "threshold-preferences") {
                    Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                        SliderPreference(
                            title = "边缘滚动距离",
                            summary = "手指靠近屏幕左右边缘时开始滚动",
                            value = edgeTriggerDp,
                            valueText = "${edgeTriggerDp.roundToInt()} dp",
                            valueRange = DragShareSettings.MIN_EDGE_TRIGGER_DP.toFloat()
                                ..DragShareSettings.MAX_EDGE_TRIGGER_DP.toFloat(),
                            steps = 21,
                            showKeyPoints = true,
                            keyPoints = listOf(24f, 56f, 100f, 150f, 200f),
                            onValueChange = { edgeTriggerDp = it },
                            onValueChangeFinished = {
                                persist(copySettings(settings, edgeTriggerDp = edgeTriggerDp.roundToInt()))
                            },
                        )
                        SliderPreference(
                            title = "滚动速度",
                            summary = "设置分享菜单横向滚动速度",
                            value = scrollSpeed,
                            valueText = "${scrollSpeed.roundToInt()} dp/s",
                            valueRange = DragShareSettings.MIN_SCROLL_SPEED_DP_PER_SECOND.toFloat()
                                ..DragShareSettings.MAX_SCROLL_SPEED_DP_PER_SECOND.toFloat(),
                            steps = 26,
                            showKeyPoints = true,
                            keyPoints = listOf(120f, 320f, 560f, 800f, 1200f),
                            onValueChange = { scrollSpeed = it },
                            onValueChangeFinished = {
                                persist(
                                    copySettings(
                                        settings,
                                        scrollSpeedDp = scrollSpeed.roundToInt(),
                                    ),
                                )
                            },
                        )
                    }
                }
            }

            item(key = "logging-title") {
                SmallTitle(text = "调试")
            }
            item(key = "logging-preferences") {
                Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                    SwitchPreference(
                        title = "Debug",
                        summary = if (settings.debugEnabled) {
                            "记录运行与输入诊断。三秒模式下，可在首页查看最近一次长按结果。"
                        } else {
                            "开启后可查看长按失败原因和运行日志"
                        },
                        checked = settings.debugEnabled,
                        onCheckedChange = { enabled ->
                            val level = if (enabled) DragShareSettings.LOG_LEVEL_DEBUG
                                else DragShareSettings.LOG_LEVEL_DISABLED
                            persist(copySettings(settings, logLevel = level))
                            if (enabled) {
                                DragShareDiagnostics.captureRuntimeOnce(context, "debug enabled", null)
                                DragShareDiagnostics.captureInputInventory(context, "debug enabled", null, null)
                            }
                        },
                    )
                    if (settings.debugEnabled) {
                        OverlayDropdownPreference(
                            title = "日志保存位置",
                            summary = if (settings.logDestination
                                == DragShareSettings.LOG_DESTINATION_FILE
                            ) {
                                "存储到 ${DragShareLog.LOG_DIRECTORY}"
                            } else {
                                "写入系统日志（Logcat）"
                            },
                            items = listOf("系统日志（默认）", "文件"),
                            selectedIndex = settings.logDestination.coerceIn(
                                DragShareSettings.LOG_DESTINATION_SYSTEM,
                                DragShareSettings.LOG_DESTINATION_FILE,
                            ),
                            onSelectedIndexChange = { selected ->
                                val next = copySettings(settings, logDestination = selected)
                                persist(next)
                                DragShareDiagnostics.captureRuntimeOnce(
                                    context,
                                    "logging destination changed",
                                    null,
                                )
                                DragShareDiagnostics.captureInputInventory(
                                    context,
                                    "logging destination changed",
                                    null,
                                    null,
                                )
                            },
                        )
                    }
                    if (settings.debugEnabled && settings.logDestination == DragShareSettings.LOG_DESTINATION_FILE) {
                        ArrowPreference(
                            title = "导出日志",
                            summary = "将当前日志保存到所选位置",
                            onClick = {
                                exportLogLauncher.launch(DragShareLog.exportFileName())
                            },
                        )
                    }
                }
            }

            item(key = "settings-bottom-inset") {
                Spacer(modifier = Modifier.height(bottomInnerPadding + 20.dp))
            }
        }
        if (showAccessibilityDialog) AccessibilityEnableDialog(context) { showAccessibilityDialog = false }
    }
}

private fun openAccessibilitySettings(context: Context) {
    context.startActivity(
        Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

@Composable
private fun ActivationStatusCard(
    snapshot: ActivationSnapshot,
    dark: Boolean,
    onClick: (() -> Unit)?,
) {
    val level = snapshot.level
    val active = level == ActivationLevel.Active
    val containerColor = when {
        level == ActivationLevel.Checking -> MiuixTheme.colorScheme.surfaceContainer
        active && dark -> Color(0xFF1A3825)
        active -> Color(0xFFDFFAE4)
        level == ActivationLevel.Partial && dark -> Color(0xFF3A3018)
        level == ActivationLevel.Partial -> Color(0xFFFAF3DF)
        dark -> Color(0xFF381A1A)
        else -> Color(0xFFFAEEEE)
    }
    val title = when (level) {
        ActivationLevel.Checking -> "正在检测"
        ActivationLevel.Inactive -> "未激活"
        ActivationLevel.Partial -> "部分激活"
        ActivationLevel.Active -> "已激活"
    }
    val iconTint = when (level) {
        ActivationLevel.Active -> Color(0xFF36D167)
        ActivationLevel.Partial -> Color(0xFFD1A336)
        ActivationLevel.Inactive -> Color(0xFFD13636)
        ActivationLevel.Checking -> {
            MiuixTheme.colorScheme.onSurfaceVariantActions.copy(alpha = 0.35f)
        }
    }
    val textContentColor = MiuixTheme.colorScheme.onSurface
    val descTextColor = textContentColor.copy(alpha = 0.8f)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        colors = CardDefaults.defaultColors(color = containerColor),
        onClick = onClick,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .offset(x = 50.dp, y = 38.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Icon(
                    imageVector = if (active) {
                        Icons.Rounded.CheckCircleOutline
                    } else {
                        Icons.Rounded.ErrorOutline
                    },
                    contentDescription = null,
                    modifier = Modifier.size(170.dp),
                    tint = iconTint,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textContentColor,
                )
                Spacer(modifier = Modifier.height(36.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = snapshot.activationMethod,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = descTextColor,
                )
            }
        }
    }
}

/** Detection rows below the status card, laid out like KernelSU's home info card. */
@Composable
private fun ActivationChecksCard(snapshot: ActivationSnapshot) {
    if (snapshot.checks.isEmpty()) return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            snapshot.checks.forEachIndexed { index, check ->
                Text(
                    text = check.title,
                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    modifier = Modifier.padding(
                        top = 2.dp,
                        bottom = if (index == snapshot.checks.lastIndex) 0.dp else 24.dp,
                    ),
                    text = check.content,
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = if (check.failed) {
                        Color(0xFFD13636)
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                )
            }
        }
    }
}

@Composable
private fun VisibilityPage(
    context: Context,
    settings: DragShareSettings,
    onBack: () -> Unit,
    persist: (DragShareSettings) -> Unit,
) {
    var pageData by remember(context) { mutableStateOf<VisibilityPageData?>(null) }
    var expandedGroupKeys by remember { mutableStateOf(emptySet<String>()) }
    val scrollBehavior = MiuixScrollBehavior()
    val groups = pageData?.groups.orEmpty()
    val allKeys = pageData?.targets?.mapNotNull { it.key() }.orEmpty()
    val bulkEntry = DropdownEntry(
        items = listOf(
            DropdownItem(
                text = "全选",
                onClick = { persist(copySettings(settings, hiddenTargetKeys = emptySet())) },
            ),
            DropdownItem(
                text = "全不选",
                onClick = {
                    persist(copySettings(settings, hiddenTargetKeys = LinkedHashSet(allKeys)))
                },
            ),
            DropdownItem(
                text = "全展开",
                onClick = { expandedGroupKeys = groups.map { it.key }.toSet() },
            ),
            DropdownItem(
                text = "全折叠",
                onClick = { expandedGroupKeys = emptySet() },
            ),
        ),
    )

    LaunchedEffect(context) {
        pageData = null
        pageData = withContext(Dispatchers.IO) {
            val targets = querySettingsTargets(context)
            VisibilityPageData(
                targets = targets,
                groups = buildGroups(context, targets),
                iconBitmaps = loadSettingsIcons(context, targets),
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = "显示哪些入口",
                largeTitle = "显示哪些入口",
                scrollBehavior = scrollBehavior,
                navigationIcon = { BackNavigationIcon(onClick = onBack) },
                actions = {
                    if (pageData != null) {
                        OverlayIconDropdownMenu(entry = bulkEntry) {
                            Icon(
                                imageVector = MiuixIcons.SelectAll,
                                contentDescription = "批量设置可见性",
                                tint = MiuixTheme.colorScheme.onBackground,
                            )
                        }
                    }
                },
            )
        },
    ) { paddingValues ->
        if (pageData == null) {
            LoadingContent(paddingValues)
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = paddingValues,
            ) {
                if (groups.isEmpty()) {
                    item(key = "visibility-empty") {
                        Text(
                            text = "没有找到可用的分享应用",
                            modifier = Modifier.padding(28.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                } else {
                    groups.forEach { group ->
                        item(key = "visibility-group:${group.key}") {
                            val expanded = expandedGroupKeys.contains(group.key)
                            VisibilityGroup(
                                group = group,
                                settings = settings,
                                expanded = expanded,
                                appIconBitmap = pageData?.iconBitmaps?.get(group.key),
                                onToggleExpanded = {
                                    expandedGroupKeys = if (expanded) {
                                        expandedGroupKeys - group.key
                                    } else {
                                        expandedGroupKeys + group.key
                                    }
                                },
                                onGroupCheckedChange = { checked ->
                                    val hidden = LinkedHashSet(settings.hiddenTargetKeys)
                                    group.targets.forEach { target ->
                                        DropTools.setVisible(hidden, target.key(), checked)
                                    }
                                    persist(copySettings(settings, hiddenTargetKeys = hidden))
                                },
                                onTargetCheckedChange = { target, checked ->
                                    val hidden = LinkedHashSet(settings.hiddenTargetKeys)
                                    DropTools.setVisible(hidden, target.key(), checked)
                                    persist(copySettings(settings, hiddenTargetKeys = hidden))
                                },
                            )
                        }
                    }
                }
                item(key = "visibility-spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun VisibilityGroup(
    group: TargetGroup,
    settings: DragShareSettings,
    expanded: Boolean,
    appIconBitmap: Bitmap?,
    onToggleExpanded: () -> Unit,
    onGroupCheckedChange: (Boolean) -> Unit,
    onTargetCheckedChange: (ShareTarget, Boolean) -> Unit,
) {
    val visibleCount = group.targets.count { settings.isTargetVisible(it.key()) }
    val groupState = when (visibleCount) {
        0 -> ToggleableState.Off
        group.targets.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }

    Column {
        Card(
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .padding(bottom = 12.dp),
            onClick = onToggleExpanded,
            showIndication = true,
            insideMargin = PaddingValues(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TargetIcon(
                    target = group.targets.first(),
                    modifier = Modifier.padding(end = 10.dp),
                    size = 48.dp,
                    normalizedBitmap = appIconBitmap,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.title,
                        modifier = Modifier.basicMarquee(),
                        fontWeight = FontWeight(550),
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = "已显示${visibleCount}个",
                        modifier = Modifier.basicMarquee(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight(550),
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Checkbox(
                    state = groupState,
                    onClick = {
                        onGroupCheckedChange(groupState != ToggleableState.On)
                    },
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                group.targets.forEach { target ->
                    val checked = settings.isTargetVisible(target.key())
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .width(6.dp)
                                .height(24.dp)
                                .squircleBackground(
                                    color = if (checked) {
                                        MiuixTheme.colorScheme.primary
                                    } else {
                                        MiuixTheme.colorScheme.primaryContainer
                                    },
                                    cornerRadius = 16.dp,
                                ),
                        )
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp, end = 12.dp, bottom = 6.dp),
                        ) {
                            BasicComponent(
                                startAction = {
                                    TargetIcon(
                                        target = target,
                                        modifier = Modifier.padding(end = 2.dp),
                                        size = 40.dp,
                                        normalizedBitmap = appIconBitmap,
                                    )
                                },
                                endActions = {
                                    Checkbox(
                                        state = ToggleableState(checked),
                                        onClick = { onTargetCheckedChange(target, !checked) },
                                    )
                                },
                                insideMargin = PaddingValues(horizontal = 9.dp),
                                onClick = { onTargetCheckedChange(target, !checked) },
                            ) {
                                Text(
                                    text = target.label?.toString() ?: target.key().orEmpty(),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = targetSummary(target, settings),
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
    }
}

private data class AccessibilityBlacklistApp(
    val packageName: String,
    val label: String,
    val iconBitmap: Bitmap?,
    val builtInReason: String?,
    val game: Boolean = false,
)

@Composable
private fun AccessibilityBlacklistPage(
    rulesOnly: Boolean = false,
    context: Context,
    settings: DragShareSettings,
    onBack: () -> Unit,
    persist: (DragShareSettings) -> Unit,
) {
    var apps by remember(context) { mutableStateOf<List<AccessibilityBlacklistApp>?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    val scrollBehavior = MiuixScrollBehavior()

    LaunchedEffect(context) {
        apps = null
        apps = withContext(Dispatchers.IO) {
            queryAccessibilityBlacklistApps(context)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = if (rulesOnly) "按应用设置" else "应用黑名单",
                largeTitle = if (rulesOnly) "按应用设置" else "应用黑名单",
                scrollBehavior = scrollBehavior,
                navigationIcon = { BackNavigationIcon(onClick = onBack) },
            )
        },
    ) { paddingValues ->
        val allApps = apps
        if (allApps == null) {
            LoadingContent(paddingValues)
        } else {
            val query = searchQuery.trim()
            val filteredApps = allApps.filter { app ->
                query.isEmpty()
                        || app.label.contains(query, ignoreCase = true)
                        || app.packageName.contains(query, ignoreCase = true)
            }
            val blacklistedApps = filteredApps.filter { app ->
                app.builtInReason != null
                        || settings.isAccessibilityPackageBlacklisted(app.packageName)
            }
            val availableApps = filteredApps.filter { app ->
                app.builtInReason == null
                        && !settings.isAccessibilityPackageBlacklisted(app.packageName)
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = paddingValues,
            ) {
                item(key = "blacklist-search") {
                    SearchBar(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        inputField = {
                            InputField(
                                query = searchQuery,
                                onQueryChange = { searchQuery = it },
                                onSearch = { searchExpanded = false },
                                expanded = searchExpanded,
                                onExpandedChange = { searchExpanded = it },
                                label = "搜索 ${allApps.size} 个应用",
                            )
                        },
                        expanded = searchExpanded,
                        onExpandedChange = { searchExpanded = it },
                    ) {}
                }
                if (rulesOnly) {
                    item(key = "rules-help") {
                        SmallTitle(text = if (settings.isPortalCaptureMode()) {
                            "系统黑名单优先。未能识别来源时，仅允许边缘触发。"
                        } else {
                            "黑名单优先，桌面和输入法始终跳过。"
                        })
                        val games = allApps.filter { it.game && it.packageName !in settings.rules }
                        if (games.isNotEmpty()) {
                            Card(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                                ArrowPreference(
                                    title = "禁用未设置的游戏（${games.size}）",
                                    summary = "按系统分类识别，保留已有规则",
                                    onClick = {
                                        val rules = settings.rules + games.associate { it.packageName to AppRule.OFF }
                                        persist(copySettings(settings, appRules = AppRule.encode(rules)))
                                    },
                                )
                            }
                        }
                    }
                    val sorted = filteredApps.sortedByDescending { it.packageName in settings.rules }
                    items(sorted, key = { it.packageName }) { app ->
                        val key = app.packageName
                        val reason = if (settings.isAccessibilityCaptureMode()) {
                            app.builtInReason ?: if (settings.isAccessibilityPackageBlacklisted(key)) "已加入黑名单" else null
                        } else null
                        Card(modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)) {
                            if (reason != null) {
                                BasicComponent(title = app.label, summary = reason)
                            } else {
                                val current = settings.rules[key] ?: AppRule.INHERIT
                                val choices = current.choices()
                                OverlayDropdownPreference(
                                    title = app.label,
                                    summary = key,
                                    items = choices.map { it.displayTitle() },
                                    selectedIndex = choices.indexOf(current),
                                    onSelectedIndexChange = { index ->
                                        val rules = settings.rules + (key to choices[index])
                                        persist(copySettings(settings, appRules = AppRule.encode(rules)))
                                    },
                                )
                            }
                        }
                    }
                    if (filteredApps.isEmpty()) item { SmallTitle(text = "没有匹配的应用") }
                } else if (filteredApps.isEmpty()) {
                    item(key = "blacklist-empty") {
                        Text(
                            text = "没有匹配的应用",
                            modifier = Modifier.padding(28.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                } else {
                    if (blacklistedApps.isNotEmpty()) {
                        item(key = "blacklist-enabled-title") {
                            SmallTitle(text = "${blacklistedApps.size} 个应用已加入黑名单")
                        }
                        items(
                            items = blacklistedApps,
                            key = { app -> "blacklist:${app.packageName}" },
                        ) { app ->
                            AccessibilityBlacklistAppRow(
                                app = app,
                                blacklisted = true,
                                onCheckedChange = { checked ->
                                    if (app.builtInReason == null) {
                                        val packages = LinkedHashSet(
                                            settings.accessibilityBlacklistedPackages,
                                        )
                                        if (checked) {
                                            packages.add(app.packageName)
                                        } else {
                                            packages.remove(app.packageName)
                                        }
                                        persist(
                                            copySettings(
                                                settings,
                                                accessibilityBlacklistedPackages = packages,
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                    if (availableApps.isNotEmpty()) {
                        item(key = "blacklist-available-title") {
                            SmallTitle(text = "${availableApps.size} 个应用未加入黑名单")
                        }
                        items(
                            items = availableApps,
                            key = { app -> "blacklist:${app.packageName}" },
                        ) { app ->
                            AccessibilityBlacklistAppRow(
                                app = app,
                                blacklisted = false,
                                onCheckedChange = { checked ->
                                    val packages = LinkedHashSet(
                                        settings.accessibilityBlacklistedPackages,
                                    )
                                    if (checked) {
                                        packages.add(app.packageName)
                                    } else {
                                        packages.remove(app.packageName)
                                    }
                                    persist(
                                        copySettings(
                                            settings,
                                            accessibilityBlacklistedPackages = packages,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
                item(key = "blacklist-spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun AccessibilityBlacklistAppRow(
    app: AccessibilityBlacklistApp,
    blacklisted: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val editable = app.builtInReason == null
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp),
    ) {
        BasicComponent(
            startAction = {
                AccessibilityBlacklistAppIcon(
                    app = app,
                    modifier = Modifier.padding(end = 10.dp),
                )
            },
            endActions = {
                Switch(
                    checked = blacklisted,
                    onCheckedChange = if (editable) onCheckedChange else null,
                    enabled = editable,
                )
            },
            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            onClick = if (editable) {
                { onCheckedChange(!blacklisted) }
            } else {
                null
            },
        ) {
            Text(
                text = app.label,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = app.builtInReason ?: app.packageName,
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AccessibilityBlacklistAppIcon(
    app: AccessibilityBlacklistApp,
    modifier: Modifier = Modifier,
) {
    if (app.iconBitmap != null) {
        Image(
            bitmap = app.iconBitmap.asImageBitmap(),
            contentDescription = null,
            modifier = modifier.size(40.dp),
        )
    } else {
        Box(
            modifier = modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = app.label.firstOrNull()?.toString() ?: "?")
        }
    }
}

@Composable
private fun OrderPage(
    context: Context,
    settings: DragShareSettings,
    onBack: () -> Unit,
    persist: (DragShareSettings) -> Unit,
) {
    var image by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ShareTarget?>(null) }
    val items = remember { mutableStateListOf<ShareTarget>() }
    var loading by remember { mutableStateOf(true) }
    var iconBitmaps by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    val listState = rememberLazyListState()
    val currentSettings = rememberUpdatedState(settings)
    val currentPersist = rememberUpdatedState(persist)
    val dragDropState = rememberDragDropState(
        lazyListState = listState,
        onMove = { fromIndex, toIndex ->
            val from = fromIndex - ORDER_LIST_INDEX_OFFSET
            val to = (toIndex - ORDER_LIST_INDEX_OFFSET).coerceAtLeast(0)
            if (from in items.indices && to in items.indices && from != to) {
                items.add(to, items.removeAt(from))
            }
        },
        onDragFinished = {
            val prefs = currentSettings.value
            val ordered = items.mapNotNull { it.key() }
            val order = ordered.joinToString("\n")
            val pinned = prefs.pinnedFor(image)
            val pins = (ordered.filter { it in pinned } + pinned.filter { it !in ordered }).joinToString("\n")
            currentPersist.value(
                if (image) copySettings(prefs, imageOrder = order, pinnedImage = pins)
                else copySettings(prefs, textOrder = order, pinnedText = pins),
            )
        },
    )
    val scrollBehavior = MiuixScrollBehavior()

    LaunchedEffect(context, settings.hiddenTargetKeys, image) {
        loading = true
        val loadedSettings = settings
        val (queried, loadedIcons) = withContext(Dispatchers.IO) {
            val targets = ShareTargetRepository.query(context, if (image) "image/png" else "text/plain")
                .filter { loadedSettings.isTargetVisible(it.key()) }
            targets to loadSettingsIcons(context, targets)
        }
        items.clear()
        items.addAll(ShareTargetRepository.orderForSettings(queried, loadedSettings, image))
        iconBitmaps = loadedIcons
        loading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = "顺序与固定",
                largeTitle = "顺序与固定",
                scrollBehavior = scrollBehavior,
                navigationIcon = { BackNavigationIcon(onClick = onBack) },
            )
        },
    ) { paddingValues ->
        if (loading) {
            LoadingContent(paddingValues)
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .dragContainer(dragDropState),
                contentPadding = paddingValues,
            ) {
                item(key = "order-title") {
                    Card(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        OverlayDropdownPreference(
                            title = "分享内容",
                            summary = "长按拖动调整顺序，点击可固定或改名",
                            items = listOf("文字", "图片"),
                            selectedIndex = if (image) 1 else 0,
                            onSelectedIndexChange = { index -> image = index == 1 },
                        )
                    }
                }
                if (items.isEmpty()) {
                    item(key = "order-empty") {
                        Text(
                            text = "没有找到可排序的分享应用",
                            modifier = Modifier.padding(28.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                } else {
                    itemsIndexed(
                        items = items,
                        key = { _, target -> target.key() ?: target.hashCode().toString() },
                    ) { index, target ->
                        DraggableItem(
                            dragDropState = dragDropState,
                            index = index + ORDER_LIST_INDEX_OFFSET,
                        ) { isDragging ->
                            Card(
                                modifier = Modifier
                                    .padding(horizontal = 12.dp, vertical = 3.dp),
                                cornerRadius = if (isDragging) 16.dp else 12.dp,
                                holdDownState = isDragging,
                            ) {
                                val shown = remember(target, settings.aliases) {
                                    QuickMenu.decorate(context, target, settings)
                                }
                                val pinned = target.key() in settings.pinnedFor(image)
                                BasicComponent(
                                    title = shown.label?.toString() ?: target.key(),
                                    summary = (if (pinned) "已固定 · " else "") + target.packageName(),
                                    onClick = { editing = target },
                                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                                    startAction = {
                                        TargetIcon(
                                            target = shown,
                                            normalizedBitmap = if (shown.icon === target.icon) {
                                                iconBitmaps[target.packageName()]
                                            } else null,
                                        )
                                    },
                                    endActions = {
                                        DropdownArrowEndAction(
                                            actionColor = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
                item(key = "order-spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
        editing?.let { target ->
            TargetEditor(target, image, settings, items.mapNotNull { it.key() }.toSet(), { editing = null }, persist)
        }
    }
}

@Composable
private fun TargetEditor(
    target: ShareTarget,
    image: Boolean,
    settings: DragShareSettings,
    visibleKeys: Set<String>,
    onClose: () -> Unit,
    persist: (DragShareSettings) -> Unit,
) {
    val key = target.key() ?: return
    val context = LocalView.current.context
    val alias = settings.customTargets[key]
    var name by remember(key) { mutableStateOf(alias?.name.orEmpty()) }
    var glyph by remember(key) { mutableStateOf(alias?.glyph.orEmpty()) }
    val pinned = settings.pinnedFor(image).filter { it in visibleKeys }
    var pin by remember(key) { mutableStateOf(key in pinned) }
    OverlayDialog(
        show = true,
        title = target.label?.toString().orEmpty(),
        summary = "名称与图标用于两种菜单，留空恢复原样。",
        onDismissRequest = onClose,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SwitchPreference(
                title = if (image) "固定在图片菜单" else "固定在文字菜单",
                summary = "最多固定 6 个入口",
                checked = pin,
                onCheckedChange = {
                    if (it && key !in pinned && pinned.size >= QuickMenu.SLOTS) {
                        Toast.makeText(context, "请先取消其他入口的固定", Toast.LENGTH_SHORT).show()
                    } else pin = it
                },
            )
            AliasField("自定义名称（最多 14 个字）", name) { name = it }
            AliasField("图标（一个字、字母或符号）", glyph) { glyph = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = onClose, modifier = Modifier.weight(1f))
                TextButton(
                    text = "保存",
                    onClick = {
                        val keys = (if (pin) (pinned + key).distinct() else pinned - key).joinToString("\n")
                        persist(copySettings(
                            settings,
                            pinnedText = if (image) settings.pinnedText else keys,
                            pinnedImage = if (image) keys else settings.pinnedImage,
                            aliases = MenuAlias.encode(settings.customTargets + (key to MenuAlias(name, glyph))),
                        ))
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
private fun AliasField(title: String, value: String, onChange: (String) -> Unit) {
    Text(title, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    val tint = MiuixTheme.colorScheme.onSurface
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = { if (it.length <= 48) onChange(it) },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(color = tint, fontSize = 16.sp),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(tint),
        modifier = Modifier.fillMaxWidth().background(tint.copy(alpha = 0.07f),
            androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(12.dp),
    )
}

@Composable
private fun LoadingContent(paddingValues: PaddingValues) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
internal fun BackNavigationIcon(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = MiuixIcons.Back,
            contentDescription = "返回",
            tint = MiuixTheme.colorScheme.onBackground,
        )
    }
}

private data class TargetGroup(
    val key: String,
    val title: String,
    val targets: List<ShareTarget>,
)

private data class VisibilityPageData(
    val targets: List<ShareTarget>,
    val groups: List<TargetGroup>,
    val iconBitmaps: Map<String, Bitmap>,
)

@Suppress("DEPRECATION")
private fun queryAccessibilityBlacklistApps(context: Context): List<AccessibilityBlacklistApp> {
    val packageManager = context.packageManager
    val builtInReasons = AccessibilityBlacklist.builtInReasons(context)
    val packageNames = LinkedHashSet<String>()
    try {
        packageManager.getInstalledApplications(0).forEach { applicationInfo ->
            applicationInfo.packageName
                ?.takeIf { it.isNotBlank() }
                ?.let(packageNames::add)
        }
    } catch (_: Throwable) {
        // The built-in exclusions below are still shown when package queries are restricted.
    }
    packageNames.addAll(builtInReasons.keys)
    if (packageNames.isEmpty()) return emptyList()

    val targetSizePx = (48f * context.resources.displayMetrics.density)
        .roundToInt()
        .coerceAtLeast(1)
    val loader = AppIconLoader(targetSizePx, false, context.applicationContext)
    val apps = mutableListOf<AccessibilityBlacklistApp>()
    packageNames.forEach { packageName ->
        val builtInReason = builtInReasons[packageName]
        val info = try {
            packageManager.getApplicationInfo(packageName, 0)
        } catch (_: Throwable) {
            null
        }
        if (info == null) {
            if (builtInReason != null) {
                apps += AccessibilityBlacklistApp(
                    packageName = packageName,
                    label = packageName,
                    iconBitmap = null,
                    builtInReason = builtInReason,
                )
            }
            return@forEach
        }
        val icon = try {
            loader.loadIcon(info).also { it.prepareToDraw() }
        } catch (_: Throwable) {
            null
        }
        apps += AccessibilityBlacklistApp(
            packageName = packageName,
            label = info.loadLabel(packageManager).toString().ifBlank { packageName },
            iconBitmap = icon,
            builtInReason = builtInReason,
            game = info.category == android.content.pm.ApplicationInfo.CATEGORY_GAME,
        )
    }
    return apps.sortedWith(
        compareBy<AccessibilityBlacklistApp> {
            it.label.lowercase(Locale.getDefault())
        }.thenBy { it.packageName },
    )
}

private fun querySettingsTargets(context: Context): List<ShareTarget> {
    val targets = try {
        ShareTargetRepository.queryAll(context)
    } catch (_: Throwable) {
        emptyList()
    }
    return targets + listOf(
        ShareTarget.copyTextToClipboard(ShareTargetRepository.loadCopyIcon(context)),
        ShareTarget.copyImageToClipboard(ShareTargetRepository.loadCopyIcon(context)),
        ShareTarget.saveToLocal(ShareTargetRepository.loadSaveIcon(context)),
        ShareTarget.textSegmentation(ShareTargetRepository.loadTextSegmentationIcon(context)),
    ) + DropTools.all(context)
}

private fun buildGroups(context: Context, targets: List<ShareTarget>): List<TargetGroup> {
    return targets
        .groupBy { it.packageName() }
        .map { (packageName, values) ->
            TargetGroup(
                key = packageName,
                title = if (values.firstOrNull()?.isBuiltIn() == true) {
                    "内置功能"
                } else {
                    applicationLabel(context, packageName, packageName)
                },
                targets = values.sortedWith(
                    compareBy<ShareTarget>({ !it.isBuiltIn() }, { it.label?.toString() ?: it.key() }),
                ),
            )
        }
        .sortedWith(compareBy<TargetGroup>({ it.key != "builtin" }, { it.title }))
}

private fun applicationLabel(context: Context, packageName: String, fallback: String): String {
    return try {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        info.loadLabel(context.packageManager).toString()
    } catch (_: Throwable) {
        fallback
    }
}

private fun loadSettingsIcons(
    context: Context,
    targets: List<ShareTarget>,
): Map<String, Bitmap> {
    val packageNames = targets
        .asSequence()
        .filterNot { it.isBuiltIn() }
        .map { it.packageName() }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
    if (packageNames.isEmpty()) return emptyMap()

    val targetSizePx = (48f * context.resources.displayMetrics.density)
        .roundToInt()
        .coerceAtLeast(1)
    val loader = AppIconLoader(targetSizePx, false, context.applicationContext)
    val packageManager = context.packageManager
    val result = LinkedHashMap<String, Bitmap>()
    packageNames.forEach { packageName ->
        try {
            val applicationInfo = packageManager.getApplicationInfo(packageName, 0)
            result[packageName] = loader.loadIcon(applicationInfo).also { it.prepareToDraw() }
        } catch (_: Throwable) {
            // Keep the ResolveInfo drawable as a per-item fallback.
        }
    }
    return result
}

private fun targetSummary(target: ShareTarget, settings: DragShareSettings): String {
    return when {
        target.isCopyTextToClipboard() -> "将文字复制到剪贴板"
        target.isCopyImageToClipboard() -> "将图片复制到剪贴板"
        target.isSaveToLocal() -> "仅在图片分享菜单中显示"
        target.isTextSegmentation() -> "仅在文字分享菜单中显示"
        target.key() == DropTools.SHELF -> "在模块内暂存文字或图片"
        target.key() == DropTools.RECOGNIZE -> when {
            !settings.isTargetVisible(DropTools.RECOGNIZE) -> "开启后在本机提取文字和识别二维码"
            !settings.isTargetVisible(DropTools.QR) -> "沿用旧设置，只提取文字。关闭再开启可恢复扫码。"
            !settings.isTargetVisible(DropTools.OCR) -> "沿用旧设置，只扫码。关闭再开启可恢复提取文字。"
            else -> "在本机提取文字、识别二维码，网页需手动打开"
        }
        else -> {
        target.component?.let { component ->
            component.className
                .removePrefix("${component.packageName}.")
        } ?: target.key().orEmpty()
        }
    }
}

@Composable
internal fun TargetIcon(
    target: ShareTarget,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    normalizedBitmap: Bitmap? = null,
) {
    val builtInAction = target.isCopyToClipboard()
        || target.isSaveToLocal()
        || target.isTextSegmentation()
    val targetSizePx = with(LocalDensity.current) {
        size.roundToPx().coerceAtLeast(1)
    }
    val bitmap = remember(target, normalizedBitmap, targetSizePx, builtInAction) {
        if (builtInAction) {
            drawableBitmap(ShareTargetRepository.iconForDisplay(target), targetSizePx)
        } else {
            normalizedBitmap ?: drawableBitmap(target.icon)
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = modifier.size(size),
        )
    } else {
        Box(
            modifier = modifier.size(size),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = target.label?.firstOrNull()?.toString() ?: "?")
        }
    }
}

private fun drawableBitmap(drawable: Drawable?, squareSizePx: Int? = null): Bitmap? {
    if (drawable == null) return null
    val snapshot = try {
        drawable.constantState?.newDrawable()?.mutate() ?: drawable.mutate()
    } catch (_: Throwable) {
        drawable
    }
    val width = squareSizePx ?: snapshot.intrinsicWidth.coerceAtLeast(1)
    val height = squareSizePx ?: snapshot.intrinsicHeight.coerceAtLeast(1)
    return try {
        createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            snapshot.setBounds(0, 0, width, height)
            snapshot.draw(canvas)
        }
    } catch (_: Throwable) {
        null
    }
}

internal fun DragShareSettings.withDragMode(mode: DragMode): DragShareSettings {
    if (mode == DragMode.current(this)) return this
    require(!mode.legacy)
    return copySettings(
        this, previewTrigger = DragShareSettings.PREVIEW_EDGE,
        quickDrag = mode == DragMode.HORIZONTAL, holdDrag = mode == DragMode.HOLD,
    )
}

private fun copySettings(
    current: DragShareSettings,
    colorMode: Int = current.colorMode,
    uiStyle: Int = current.uiStyle,
    edgeTriggerDp: Int = current.edgeTriggerDp,
    scrollSpeedDp: Int = current.scrollSpeedDpPerSecond,
    blockBackgroundScroll: Boolean = current.blockBackgroundScroll,
    contentCaptureMode: Int = current.normalCaptureMode,
    textSharingEnabled: Boolean = current.textSharingEnabled,
    imageSharingEnabled: Boolean = current.imageSharingEnabled,
    preloadTextSegmenter: Boolean = current.preloadTextSegmenter,
    simpleMenuPosition: Int = current.simpleMenuPosition,
    simpleMenuOpacityPercent: Int = current.simpleMenuOpacityPercent,
    simpleMenuCornerRadiusDp: Int = current.simpleMenuCornerRadiusDp,
    simpleMenuEdgeDistanceDp: Int = current.simpleMenuEdgeDistanceDp,
    iconOpacityPercent: Int = current.iconOpacityPercent,
    modernBlurRadiusDp: Int = current.modernBlurRadiusDp,
    modernGlassOpacityPercent: Int = current.modernGlassOpacityPercent,
    closeMenuWhenPointerLeaves: Boolean = current.closeMenuWhenPointerLeaves,
    hiddenTargetKeys: Set<String> = current.hiddenTargetKeys,
    targetOrder: List<String> = current.targetOrder,
    accessibilityLandscapeRecognitionEnabled: Boolean =
        current.accessibilityLandscapeRecognitionEnabled,
    accessibilityBlacklistedPackages: Set<String> = current.accessibilityBlacklistedPackages,
    accessibilityLongPressTimeoutMillis: Int = current.accessibilityLongPressTimeoutMillis,
    accessibilityRecognitionSensitivityPercent: Int =
        current.accessibilityRecognitionSensitivityPercent,
    logLevel: Int = current.logLevel,
    logDestination: Int = current.logDestination,
    sharedCopyLocation: Int = current.sharedCopyLocation,
    previewTrigger: Int = current.previewTrigger,
    accessibilitySkipEditableControls: Boolean = current.accessibilitySkipEditableControls,
    pauseUntilMillis: Long = current.pauseUntilMillis,
    recentImage: String = current.recentImage,
    recentText: String = current.recentText,
    aliases: String = current.aliases,
    pinnedImage: String = current.pinnedImage,
    pinnedText: String = current.pinnedText,
    imageOrder: String = current.imageOrder,
    textOrder: String = current.textOrder,
    showRecent: Boolean = current.showRecent,
    suggestions: Boolean = current.suggestions,
    compactMenu: Boolean = current.compactMenu,
    hapticFeedback: Boolean = current.hapticFeedback,
    appRules: String = current.appRules,
    quickDrag: Boolean = current.quickDrag,
    holdDrag: Boolean = current.holdDrag,
): DragShareSettings = DragShareSettings(
    colorMode,
    uiStyle,
    edgeTriggerDp,
    scrollSpeedDp,
    blockBackgroundScroll,
    textSharingEnabled,
    imageSharingEnabled,
    simpleMenuPosition,
    simpleMenuOpacityPercent,
    simpleMenuCornerRadiusDp,
    simpleMenuEdgeDistanceDp,
    iconOpacityPercent,
    closeMenuWhenPointerLeaves,
    hiddenTargetKeys,
    targetOrder,
    contentCaptureMode,
    accessibilityLandscapeRecognitionEnabled,
    accessibilityBlacklistedPackages,
    accessibilityLongPressTimeoutMillis,
    accessibilityRecognitionSensitivityPercent,
    preloadTextSegmenter,
    modernBlurRadiusDp,
    modernGlassOpacityPercent,
    logLevel,
    logDestination,
    sharedCopyLocation,
    previewTrigger,
    current.previewDistanceDp,
    accessibilitySkipEditableControls,
    pauseUntilMillis,
    recentImage,
    recentText,
    aliases,
    pinnedImage,
    pinnedText,
    imageOrder,
    textOrder,
    showRecent,
    suggestions,
    compactMenu,
    hapticFeedback,
    appRules,
    quickDrag = quickDrag,
    customActions = current.customActions,
    holdDrag = holdDrag,
)

@Suppress("DEPRECATION")
@Composable
private fun SyncSystemBars(dark: Boolean) {
    val view = LocalView.current
    SideEffect {
        val activity = view.context as? Activity ?: return@SideEffect
        val window = activity.window
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val insetsController = WindowCompat.getInsetsController(window, view)
        insetsController.isAppearanceLightStatusBars = !dark
        insetsController.isAppearanceLightNavigationBars = !dark
    }
}
