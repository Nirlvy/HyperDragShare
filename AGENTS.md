# HyperDragShare Agent Guide

接手前查看[任务台账与版本流水](docs/tasks.md)。修改触发手势前核对位移、停留、系统栏边界与释放后的失效行为，重跑 `EdgeGestureTest`、`PreviewTriggerTest` 和 `DragPreviewSessionTest`。

本文是后续自动化代理在本工程内工作的约束。当前源码和
`docs/IMPLEMENTATION.md` 是实现事实来源；`E:\workspace\TaplusContentPreview`
只可作为早期传送门内容抓取思路的参考，不代表可运行基线。

如果文档内部分内容与实际工程不符，需实时修订文档。

## 工程基线

- 工程类型：Android LSPosed 模块，源码全 Kotlin（JVM 17），minSdk 33，targetSdk 34，compileSdk 37。
- 当前版本为 `1.9.22`，`versionCode 107`。应用 ID 为 `com.nirlvy.hyperdragshare`。保留 `com.leaf.hyperdragshare.codex` 源码命名空间和 JNI 类名，运行时用 `BuildConfig.APPLICATION_ID` 构造模块包名和 Provider authority。
- 已验证宿主：传送门 `4.2.1`，包名 `com.miui.contentextension`。
- Xposed API：libxposed 102（`io.github.libxposed:api`），入口为
  `com.leaf.hyperdragshare.codex.DragShareModule`，模块元数据在
  `app/src/main/resources/META-INF/xposed/`（`java_init.list`、`module.prop`、`scope.list`）。
  只支持 API 102 的 `Chain` 拦截器模型，不保留 API 82 入口，也不做 101 兼容：只实现 101 的
  框架不会加载本模块，此时无障碍内容获取模式仍可独立工作。
- 激活仅依赖本应用的 Root 权限、系统无障碍开关、服务连接和完整输入。LSPosed 用于可选的浮卡去重和本次长按的识别图片接收。
- 同一手势跟随由模块进程的 Root evdev 驱动。新版传送门 Hook 不监听触摸，也不为传送门请求 Root。
- 当前设备记录：`Xiaomi_Touch_Input_0`、`/dev/input/event7`、原始范围
  `121999 x 265599`、屏幕 `1220 x 2656`。代码必须继续动态探测，不能硬编码这些值。

## 不可破坏的约束

1. LSPosed 作用域只能包含 `com.miui.contentextension`。不要加入
   `com.miui.contentcatcher`（Application Extension Service），也不要在部署脚本中强停它；
   已知部分系统上强停它会连带结束其他应用。
2. root 输入源一旦 `isReady()`，它就是一次拖拽的唯一权威输入源。不得把 MIUI
   `MotionEvent`、传送门控制码和 root 事件混在一起决定结束时机。
3. 真实的 `ABS_MT_TRACKING_ID=-1` 或 `BTN_TOUCH=0` 才对应最终 `ACTION_UP`。
   传送门的取消和控制码不参与手势。当前 Hook 不拦截 `cancelTask`、`257/258` 或 `startPick*Task`，
   不要再引入第二路输入。抬手不得打开新菜单，只有移动时已高亮且释放时仍命中的同一目标可以接收内容。
4. 预览窗和菜单必须保持 `FLAG_NOT_TOUCHABLE`。它们通过
   `WindowManager.updateViewLayout()` 被动跟随坐标，不接管当前手势。原页面仍可能滚动是
   当前旁路观察方案的预期行为。
5. 不要把图片 URI 描述成“只靠临时 URI grant 才能读取”。当前 Provider 会给目标包显式
   grant，但 `openFile()` 故意不再额外调用 `checkUriPermission()`，以兼容会丢失 grant
   信息的系统分享代理和应用内二次转发。读取能力同时依赖不可枚举的 UUID URI；
   `stage/grant/revoke` RPC 仍只允许模块自身或传送门 UID。默认分享的就是模块私有 authority 的能力
   URI；`SharedImagePublisher` 写入共享 MediaStore（`Pictures/HyperDragShare`，保留 10 分钟，到点由
   调度任务删除）的副本是给少数设备的回退选项，只有用户把 `shared_copy_location` 改成公共目录后
   才会发布。那些设备上接收方（反馈里是微信/QQ/淘宝/京东/拼多多）收到私有 URI 时根本不会访问本
   模块 Provider（日志里没有任何 `query`/`openFile`），但同样的应用在开发验证机上分享正常，原因
   未查明，不要把它写成“主流应用一律不读第三方 authority”。
   这份共享副本只能在“落点已经确定、图片确实要交给别的应用”时创建（`publish_image` RPC，由
   直接分享或“更多”选定接收应用后触发），绝不能挪回 `stage_image`：它是用户
   `Pictures` 目录下的真实文件，存在期间必然出现在相册里，而 `IS_PENDING`/`IS_TRASHED`/隐藏目录
   都会连非所有者读取一起挡掉，换 `Download`/`Documents` 也仍然被 `MediaStore.Images` 查到。
   保留期由 `SharedImageCleanupJob` 兜底，不要改成“只在下一次暂存时清理”。设置项
   `shared_copy_location` 默认是模块私有目录，只有用户明确选择公共目录才发布副本——不要为了少数
   失败反馈把默认改回公共目录，那会让所有人的相册多出临时文件；未知值也必须归一到模块目录。
   这个判断只能放在模块进程的 `publish_image` 里，注入进程手上的设置 Bundle 可能是旧的。
   设置项说明按“解决什么问题 / 带来什么问题”两句写，并且不点名具体应用。也不要写成“检测到分享
   成功就删除”：字节由 MediaProvider 提供，模块收不到读取事件，`ShareOutcomeProbe` 只能确认目标
   进了前台。显式 `grantUriPermission()`/`revokeUriPermission()` 只对模块自己的 authority
   调用（`ImageStagingClient.isOwnAuthority()`）；对 MediaStore URI 调用会被 AMS 拒绝。
6. 图片分享 Intent 的 `data`、`EXTRA_STREAM`、`ClipData`、MIME type 和
   `FLAG_GRANT_READ_URI_PERMISSION` 是兼容性组合，不能只保留其中一项。
7. 不要随意修改传送门私有类名、方法名或控制码。它们绑定传送门 4.2.1，变更前需要反编译
   新版本并完成实机日志验证。
8. 设置通过模块 UID 的 SharedPreferences 保存，由 `ShareImageProvider.call(get_settings)`
   受限返回给传送门；不要改成 world-readable 文件。边缘触发值以 dp 保存并在运行时限制
   为不超过屏幕半宽，速度以 dp/s 保存。
9. “拖拽时阻止背景滑动”只在 root 输入源已经送入活动会话后尝试调用隐藏输入 API；不要在
   MIUI 回退通道上直接消费 `ACTION_CANCEL`，否则会让悬浮窗提前结束。所有取消/服务销毁路径
   都必须释放 `InputMonitor`（若 ROM 走 monitor 回退）。
10. 近手方向的物理映射是“左高右低显示在右边，右高左低显示在左边”。菜单第一次展开后
    必须锁定该侧并注销传感器，直到本次手势结束；不要在菜单暂时收起后重新选边。
11. “手指移开时关闭分享菜单”是四种拖拽样式的公共行为。简洁/现代/流光离开菜单与触发带时移除
    线性菜单，环形离开展开面板区域时折叠；同一手势重新进入触发区后都应允许再次展开。
12. 首页激活状态保留“正在检测/未激活/部分激活/已激活”。没有 Root 是未激活。开关未开、服务未连接、
    输入未收到完整 DOWN 时只能部分激活。检测顺序为 Root 权限、无障碍开关、无障碍连接、Root 输入、
    内容获取方式、模块版本。系统开关按完整组件只读匹配，开关变化和输入就绪更新不能反复探测 Root。
    下列传送门诊断约束仅用于旧版兼容代码。旧版检查顺序中〔LSPosed 服务、模块作用域〕取决于框架是否回应，
    “LSPosed 注入”只能是检测中/已注入当前版本/旧版本仍在运行/传送门未运行/
    未注入。方括号内两项来自框架 binder（`XposedServiceStatus.frameworkLabel()` 与
    `getScope()`），框架没有回应时整行不显示，绝不能当成失败项。注入结论优先取
    `getRunningTargets()` 中传送门进程的 `HookedTarget.getState()`：`UP_TO_DATE` 才是已注入当前版本，
    `STALE`/`RELOADING`/`FAILED` 都是旧代码。不要改回比较 `loadedVersionCode` —— API 文档明确说它只是
    诊断值、框架可能用更强的代码标识判定新旧。框架不回应或该调用抛异常时才退回握手路径；框架报
    “未运行”而 `pidof` 又能看到传送门进程时，结论是未注入而不是传送门未运行。LSPosed 在模块被替换后
    会把该进程从 `getRunningTargets()` 移除而不是报 `STALE`，所以每份上报都要带 `EXTRA_PORTAL_PID`，
    版本不匹配的上报也要记进 `last_report_version`/`last_report_pid`：那个 pid 还活着就是
    “旧版本仍在运行”，不要为它启动传送门或等上报超时。传送门 Hook 必须通过
    `ModuleActivation.reportInjected()` 上报其编译时 `BuildConfig.VERSION_CODE`；不要把普通的
    `get_settings` 调用当作注入证明，否则 APK 更新后仍运行旧代码的传送门进程会被误报为已激活。
    上报时机是传送门任一进程的 `Instrumentation.callApplicationOnCreate`，不要退回成只在
    `TextContentExtensionService` 生命周期里上报，否则传送门不在后台时会被误报为未注入。
    “LSPosed 注入”在框架回应时只听框架，不要再 OR 上存量上报：上报比产生它的进程活得久，
    会把已退出的传送门说成已注入。作用域明确不含传送门时该行优先判为未注入（见
    `portalInjectionState()`），并且不再尝试冷启动传送门：移出作用域后旧进程仍带着模块，
    框架照样会报出版本号，但那台宿主不会再加载模块。激活握手只上报版本和进程号，
    传送门里的设置观察者必须活得比文本服务久。不要在传送门进程探测 Root 或启动输入源。
13. 图文识别统一由 `DragShareAccessibilityService` 在模块进程中
    工作，仍依赖 Root evdev，并且绝不能扩大 LSPosed 作用域或静默启用无障碍服务。公共运行时
    不得导入 `io.github.libxposed.api`；只允许 `DragShareModule` 和 `PortalHooks` 使用该 API，
    `PortalContentCaptureSource` 与 `MiuiMotionSource` 只经 `PortalReflect` 触碰传送门私有接口。
    唯一例外是 `io.github.libxposed:service`：它是运行时依赖，且只允许 `XposedServiceStatus`
    为激活检测导入。
14. 无障碍节点树只允许在一次稳定长按达到预取时间后读取。不得在 `onAccessibilityEvent()` 中持续遍历、
    截图或记录文字；密码节点、锁屏和无障碍覆盖层必须被忽略，图片只截取已选择的节点区域。
15. 未经用户在当前轮明确授权，自动化代理不得自行启动、切换或操控任何设备/桌面应用（包括
    `adb shell am start`、`monkey`、`input` 和 GUI 自动化），也不得自行执行设备或本地截图
    （包括 `screencap`、`adb exec-out screencap`、`PixelCopy`）。可读取用户主动提供的截图；
    此约束不改变模块运行时为现代悬浮 View 使用原生局部背景模糊的实现。
16. 激活检测状态属于进程级的 `ActivationMonitor`，不得放回可组合项的 `remember`：切换底栏页签
    或返回主页不得重新探测，只有 Activity 真正的 `ON_START`（需过滤注册时同步重放的那一次）、
    点击状态卡片或手动重启完成才允许重新检测。只有用户点击首页“重启传送门”时
    才能停止当前用户的传送门，普通检测不得强停，回归测试见 `PortalRestartTest`。等待传送门上报只能观察
    `ModuleActivation.activationPreferences()` 的变更回调，不要改回轮询；冷启动传送门失败时用
    `pidof` 区分“传送门未运行”和“未注入”。冷启动传送门优先用 root 读它自己的
    `SwitchControlProvider`（`am startservice` 在传送门无进程时会被 HyperOS 的后台启动规则拒绝，
    退出码 255），`am startservice` 只作为第二次尝试；两条路都失败时不要再等上报超时。框架 binder 已经回答的检测项要立即填进卡片，
    不能让整张卡片等满握手超时。

17. 只有达到本次按下时确定的长按时长才能显示预览。预取等待期不得锁背景、注册近手传感器、
    查询分享目标或暂存 PNG。UP/CANCEL 不可触发
    新预览。冷启动接管已按下的手指时保留原起点，真实的新 DOWN 必须丢弃旧内容。暂停期间保留
    激活检测与输入源，按截止时间恢复，不能读取新的无障碍内容。

18. 应用规则只收紧内容开关，不绕过系统黑名单。等待来源识别期间不得弹窗或阻止背景触摸。
    控制中心磁贴与主页共用暂停截止时间。开关关闭或服务未连接时，点按磁贴只前往系统设置，不改暂停时间。
    手动重连只允许在读取器重试耗尽且服务仍连接时发起一次。系统无障碍开关全程只读，不要用 Root 在后台恢复授权。回归见 `AccessibilityHealthTest`、`DragShareTileServiceTest`。

19. 先过滤隐藏入口，再依次应用图文排序、固定与最近使用。缓存只保留应用元数据和图标工厂。
    文字推荐仅做本地判断，必须等用户选中并松手后才交给其他应用。最近记录只保存组件名。
    “更多”选择器不对外导出。创建一次性 PendingIntent 和记录最近应用都要校验调用方 UID。
    图片在用户选定具体应用后才能按设置发布公共副本。窄屏在首屏保留“更多”和可容纳的常用应用。
    识图扫码与暂存共用半屏结果界面，按旧隐藏设置分别控制本机识别项。命中网页须明确点按才能打开。
    回归见 `MenuViewportTest`、`PickerTargetsTest`、`ActionIconTest` 和 `ImageRecognitionTest`。

20. 新装和升级只保留长按。默认 2 秒，允许在 0.5 到 3 秒内按 0.1 秒刻度调整。旧手势、来源及时间设置不能改变触发方式。按应用的 EDGE、DRAG 规则
    恢复为跟随全局，保留禁用与图文限制。识别图片文件名时保留正文、链接和独立文字的优先级。
    只取边界明确的图像。图片内重复的同名标签与普通文件名行分开测试，自动取字不能吞掉横图的扫码入口。
    图片文件名的可选画面只保留到相应手势结束，只有主动投放到识别入口才允许写入私有暂存。无可用画面时走系统单图选择器。
    系统分享和打开方式只接收单张临时授权图片。`ScanActivity` 仍为私有，`IncomingImageActivity` 不接受内部动作、私有暂存或多图。检查 `IncomingImageTest` 和 `SharedImageStreamTest`。
    回归见 `FilenameScanTest`、`FileScanPickerTest` 和 `PendingImageDropTest`。复测时检查实际菜单及匿名来源记录。命中明确播放器时不截取、不回退到 OCR，也不声明接管原应用手势。相关测试见 `DragModeTest`、`LongPressGestureDetectorTest`
    和 `QuickDragTest`。暂存、扫码、自定义动作分别见 `ShelfStoreTest`、`LocalScannerTest`、
    `ScanWebLinkTest` 和 `CustomActionsTest`。

21. 预取只读当前窗口的起手目标，锁定后不得用菜单内容替换。
    达到设定时长前不得挂窗、暂存文件、识字或阻断背景。抬手、换指、切换应用和中断时释放未交付图像。
    仅在原内容已锁定且进入设定时长最后四分之一时允许提前起拖，最多提前 500 毫秒。该移动只定位小窗，出窗后需要继续拖动才能选择目标。
    已锁定后同包菜单不能替换原图文，跨应用或已知原窗口消失均取消。仅凭同包名不能豁免自身设置页。
    按窗口类型、编号及焦点区分预览和临时浮层。异包通知后保留的拖动，在焦点变化及松手投递前复核原窗口。
    传送门系统浮层优先按本次窗口事件编号匹配，不能仅凭系统窗口类型放行。原应用失去焦点和活动状态时，须确认传送门事件对应同屏上层唯一聚焦且活动的系统窗口，下方仅有原应用窗口。
    窗口判定取消后，已排队的松手操作也必须失效。仅中断反馈时保留已确认拖动。服务解绑与销毁必须清理输入。
    丢帧、换指或多指须发送 CANCEL。不要将不完整的按压转成落点。
    回归入口为 `EvdevTouchParserTest`、`HoldDragTest`、`HoldDragServiceTest`、`HoldMediaRegionTest` 和 `HoldDragSettingsTest`。

22. 无障碍手势取得有效内容后，已注入的传送门才可跳过本次重复浮卡。浮卡接口只查询当前是否已接管的布尔值。
    暂停、退出、换指或超时须恢复。不得关闭其他应用菜单或强行撤走已显示的卡片。
    回归见 `PortalHostFloatWindowSuppressionTest` 和 `HoldDragServiceTest`。

23. 传送门仅为已锁定的图片和独立图片文件名补充识别用图。须匹配本次回调、来源包、按压时间、触点与边界，
    通过受限 Provider 确认请求和一次性标识。不可复用全局位图、发起联网请求、遍历文件或扩大作用域。
    独立文件名按钮只可接收本次传送门回调，禁止截取按钮或将匹配区域扩展到整条消息。
    识别专用图片不进入普通分享和保存。高亮识别目标并真实松手前不得暂存这张图。检查
    `PortalImageBridgeTest`、`PortalTransferTest`、`PendingImageDropTest`。

24. 补图只用于识别，限本次已锁定的来源与位置、未实际起拖的预览。普通图片和独立文件名最多延续到设定时长后 250 毫秒，自动取字候选沿用原期限。不得为等图推迟预览或松手，也不得在高亮后重排目标。前台暂存区的系统拖放独立于全局按压，拒绝多项、混合内容、无读权图片及自身回拖。新增分享入口要复核接收端和类型开关。回归入口为 `HoldDragServiceTest`、`PendingImageDropTest`、`ShelfTransferTest`、`SharedImageStreamTest` 和 `ScanSheetTest`。

25. 列表封面只使用已有节点的独立范围。外框与绘制层要同包、同层、同尺寸。用同卡片的时长、播放信息和外侧标题确认无标识的区域时，禁止从角标、标题或触点推算裁剪范围。取到有效内容前不接管浮卡。检查 `HoldMediaRegionTest`、`HoldDragServiceTest` 和 `PortalHostFloatWindowSuppressionTest`。

## 代码地图

- `DragMode.kt` 负责当前菜单方向提示。`PortalCardGuard.kt` 维护模块进程内当前的手势标记。
- `ActionIcon.kt` 为内置操作提供图标。`ImageRecognition.kt` 负责识别项与结果，`ScanActivity.kt` 显示半屏面板。

- `QuickMenu.kt`、`TargetCache.kt`、`MoreTargetsActivity.kt` 和 `SmartActions.kt` 负责精简菜单、图标缓存、搜索选择器和文字操作建议。

- `DragShareModule.kt`：libxposed API 102 入口，限制注入包名并保证每个进程只安装一次 Hook。
- `PortalPackage.kt`：唯一的 `PORTAL_PACKAGE` 常量，模块进程与 Hook 侧共用。
- `PortalHooks.kt` 在 `Instrumentation.callApplicationOnCreate` 后异步上报版本和进程号，以服务创建作为补充入口。错过初始化时从当前服务或浮卡取得已核对包名的应用上下文。在 `BaseFloatView.addToWindow` 检查重复浮卡，观察当前图片回调。
- `PortalReflect.kt`：替代 `XposedHelpers` 的最小反射层，沿父类查找字段/方法并按实参形状缓存。
- `XposedServiceStatus.kt`：唯一持有 libxposed service binder 的类，提供框架标识、模块作用域和
  `getRunningTargets()` 注入结论。
- `RootTouchSource.kt`、`EvdevTouchParser.kt`：发现触摸设备、解析 evdev 多点触控帧，稳定生成 DOWN/MOVE/UP/CANCEL。
- `MiuiMotionSource.kt` 留作旧版兼容参考，当前版本不注册该监听。
- `CapturedContent.kt`、`OverlayWindowPolicy.kt`：来源无关的文字/图片模型和传送门/无障碍窗口类型。
- `DragShareController.kt`：拖拽会话、悬浮预览、方向菜单、边缘滚动、近手传感器和落点选择；不依赖 Xposed。
- `PortalGlowView.kt`：流光样式的全屏不可触摸光效、下拉进度和托盘展开绘制。
- `CircleMenuOverlayView.kt`、`CircleMenuGeometry.kt`：按 JADX MCP 圆菜单类重建的左右贴边半圆样式。
- `ModernOverlayViews.kt`、`ModernOverlayWindow.kt`、`ModernPreviewSizer.kt`：现代 Compose 内容、View outline、公开 Window 局部背景模糊和自适应正方形预览。
- `DragShareSettings.kt`：设置默认值、范围校验、本地持久化和 Provider 配置 RPC。
- `BackgroundTouchBlocker.kt`、`FrameworkBinderTransactionResolver.kt`：可选地通过系统手势监视器取消原前台窗口的触摸流；直接 API 被拒绝或被隐藏 API 策略屏蔽时，从当前 ROM 的 framework DEX 动态解析输入 Binder 事务号并以 root 回退，失败时旁路观察。
- `SettingsScreen.kt`：Miuix 主界面外壳（主页/设置/关于三个底栏页签、左右滑动的
  `HorizontalPager`、顶栏与底栏的 miuix `textureBlur` 模糊）、主页激活卡片与检测项，以及设置页
  （内容开关、目标可见性、批量操作、拖拽排序、外观和触摸参数）。
- `AboutPage.kt`：关于页签内容、OS3 风格头图、玻璃卡片与共享的模糊工具
  （`rememberDragShareBarBackdrop`、`DragShareBlurredTopBar`、`dragShareGlass`）。
- `ModuleActivation.kt`：Root 探测、当前版本传送门注入握手、`pidof` 传送门存活判断和首页激活状态来源。
- `ActivationMonitor.kt` 维护进程级激活检测。`AccessibilityRuntimeStatus.kt` 读取系统开关并报告连接和输入状态。`LastAppExit.kt` 只在 Debug 开启时读取本进程退出时间与原因。
- `DragAndDrop.kt`：参考 XiaomiHelper 的 LazyColumn 实时换位、边缘自动滚动和回弹状态。
- `PortalContentCaptureSource.kt` 读取本次获准回调的图片，`PortalImageBridge.kt` 在模块进程核对本次长按并接收图片。
- `DragShareAccessibilityService.kt`、`AccessibilityContentCaptureSource.kt`：无障碍生命周期、长按协调和来源隔离。
- `LongPressGestureDetector.kt`、`AccessibilityNodeClassifier.kt`、`AccessibilityCandidateSelector.kt`：可单测的长按、节点分类和命中优先级。
- `AccessibilityScreenshotter.kt` 和 `ScreenshotRectMapper.kt` 只截取目标区域。长按路径不调用 `RootScreenshotter` 二次取图。
- `ShareTargetRepository.kt`：查询可处理对应 MIME 的导出 Activity，并克隆/着色内置目标的旧矢量图标。
- `BitmapEncoder.kt`、`ImageStagingClient.kt`、`ShareImageProvider.kt`：图片压缩、
  跨 UID 暂存、能力 URI 和授权。
- `SharedImagePublisher.kt`：在落点确定后把暂存文件镜像到共享 MediaStore 集合，并只清理模块
  自己插入的行；`sweep()` 返回未到期的行数。
- `SharedImageCleanupJob.kt`：发布成功后排的 `JobScheduler` 任务，让 10 分钟保留期成为上限而不
  只是下限。不要改回 `Handler`：模块进程没有前台组件，随时会被回收。
- `ShareOutcomeProbe.kt`：仅调试等级下用一次 root `dumpsys` 复核目标是否真的进入前台；
  `startActivity()` 返回不代表启动成功，日志里只能写 `startActivity returned`。
- `LocalImageSaver.kt`：把图片首项保存到系统 Pictures，按秒生成文件名。
- `ShareLauncher.kt`：构造显式 `ACTION_SEND` 并启动目标 Activity。
- `GestureMath.kt`、`ShareUriToken.kt`：可单测的纯逻辑。

## 修改流程

修改前先读 `docs/IMPLEMENTATION.md` 及相关源码，不要根据历史聊天或参考工程推断现状。
保持现有小类和直接调用风格，只有共享逻辑确实需要单测时才抽取新工具类。不要把设备专用
事件节点、分辨率或旋转写死。

每次行为变更至少运行：

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease
```

当前有 494 个自动化测试。`ScanSheetTest` 先验证半屏布局与结果切换，再用同一 Compose 帧时钟运行 `verifyHoldLogPreferences` 和 `verifyWordSheet`。默认使用 API 35 合并资源。应用端无须加载测试代码。本地调试 APK 输出到
`app\build\outputs\apk\debug\app-debug.apk`。交付新的可安装行为时同步递增
`versionCode` 和 `versionName`；纯文档修改不要求增版。

本机发布签名使用 Git 忽略的 `signing/` 目录及同样被忽略的 `local.properties`：

```properties
signingStoreFile=signing/my-release-key.jks
signingInfoFile=signing/qianming.txt
```

签名信息文件按 `ALIAS`、`KEY_PASSWORD`、`KEYSTORE_PASSWORD` 的字段名与值交替保存。
不要把 keystore、签名信息、口令或绝对本机路径提交到仓库。配置存在时，`assembleRelease` 会构建
经 R8 压缩且已签名的 APK，输出为 `app\build\outputs\apk\release\app-release.apk`。
云端由 `.github/workflows/release.yml` 在主线推送后正式发布。测试和 Gradle 构建不使用签名凭据。签名步骤单独从本仓库四项 Secrets 取值并运行 `apksigner`，检查证书、包名、模块入口和作用域后仅发布一个签名 APK。维护 `docs/releases/v<版本号>.md` 作为更新说明。不得用调试包替代正式包，也不要覆盖旧版本的标签。

Debug 默认关闭。关闭时停用额外诊断、日志写入和分享结果探测，清空最近一次长按及私有排查记录。`HoldLog` 只记录固定阶段、匿名编号和计时，系统开关观察随 Debug 停止。不要把详细日志混入排查导出。经本轮授权的实机排查可在设置中打开 Debug，先看首页检测项和最近一次长按。选择系统日志时可用以下命令。

```powershell
adb logcat -v time | Select-String "DragShare|AndroidRuntime"
```

正常 Root 链路应出现 `DragShare/RootInput: ready` 和 `input source=root`。拖到目标松手时输出
`gesture summary`。图片链路默认应看到 `staged format=png`、
`shared copy skipped location=module`、`intent image source=module`、`startActivity returned`，调试等级下
还有 `share outcome ... foreground=yes`；用户选择公共目录后中间两行变成 `shared copy created=true`、
`intent image source=mediastore`，此时目标 UID 的 `openFile` 只在退回私有 authority 时出现。

日志里不允许出现触摸坐标。逐事件日志只保留非 MOVE 事件，`RootTouchSource` 只在输入流前两帧记录事件类型和代码，去掉轴当前值。诊断信息包括 `preview shown` 的文字长度与图片
尺寸、`gesture summary` 的来源/事件数/时长/图片状态/落点目标、图片链路的四行，风格参考
`E:\workspace\InstallerX-Revived`。

`probe/` 当前不是 `settings.gradle` 的模块，只可能残留历史验证构建缓存；除非用户明确要求，
不要重新接入或围绕它改造正式实现。

## 增量维护与验收（2027-01）

- 接手先读现有项目说明、状态和任务台账；沿用已有文件而非另建重复台账。缺失且需要跨轮交接时，建立一份简洁的任务台账，记录待办、已办、决定与验收证据；历史以 Git 为准。
- 每轮先确定目标与可验证的验收条件，核对当前分支，保留其他人的改动；只做必要的关联改动与回归检查。区分计划、静态检查、自动化测试和实机验证；未验证项不得写成完成。
- 纯文档修订不提升软件版本或发版；提交前核对差异，避免重复构建、空提交、强推和提交隐私数据。
- 保留现有任务台账与手势回归约束；文档维护不改变权限、应用身份或运行行为。

## 构建与交付原则

- 正式交付使用独立开发分支和项目现有验证流程；Build Once, Promote：仅在候选来自可信流程、测试通过、合入后源码树及完整构建输入一致且完整性可核验时复用；否则重新构建。不信任任意 PR 产物，正式签名和发布须经受保护的授权流程。
- 用户可见正式版本按项目惯例递增版本号，不覆盖历史标签或 Release。Android 正式交付同时递增 versionCode；Actions 和 Release 应提供可直接下载的单个签名 APK（非 ZIP），校验信息单独提供；不更改现有签名身份。 无正式发行需求时不强制新建发布工作流。
