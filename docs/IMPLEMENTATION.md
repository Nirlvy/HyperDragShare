# HyperDragShare 完整实现说明

本文记录 HyperDragShare `1.9.22`（`versionCode 107`）的输入、内容识别、菜单与分享流程。按住至设定时长后显示预览，用同一根手指拖到已高亮的目标，松手才执行。简洁和现代样式支持上、下、左、右或近手侧，流光从底部展开，环形可从左右侧展开。旧传送门取词和多手势实现可查阅 [1.9.11 时的说明](https://github.com/Nirlvy/HyperDragShare/blob/v1.9.11/docs/IMPLEMENTATION.md)。

## 1. 运行边界

- 传送门版本：`4.2.1`
- 注入包：`com.miui.contentextension`
- 不注入：`com.miui.contentcatcher`（Application Extension Service `4.1.9`）
- Android：minSdk 33，targetSdk 34，compileSdk 37
- Xposed API：libxposed 102（`minApiVersion=102`、`targetApiVersion=102`，只支持 `Chain`
  拦截器模型）
- 源码语言：全 Kotlin（JVM 17），没有 Java 源文件
- 可靠输入：root + Linux evdev
- 正式包使用 `com.nirlvy.hyperdragshare`。组件、JNI 与模块类仍用源码命名空间 `com.leaf.hyperdragshare.codex`。R8 会同步改写 `java_init.list`，需核对实际入口与映射表。

模块元数据放在 `app/src/main/resources/META-INF/xposed/`：`java_init.list` 指向入口类
`com.leaf.hyperdragshare.codex.DragShareModule`，`scope.list` 只写 `com.miui.contentextension`，
`module.prop` 用 `staticScope=true` 把作用域钉死为这一个包。不再使用 `assets/xposed_init`，也不再
有清单里的 `xposed*` meta-data。`DragShareModule.onPackageLoaded()` 在运行时再次检查包名，因此
即使框架给出更宽的作用域，Hook 逻辑也只会在传送门中安装。只实现 API 101 及更早版本的框架不会
加载本模块（这是刻意不做回退的取舍），此时无障碍内容获取方式仍可独立工作。不要强行停止
Application Extension Service；部分 HyperOS 版本会因此连带强停其他应用。

## 2. 总体数据流

1. 系统绑定 `DragShareAccessibilityService`。设备解锁且屏幕亮起时，在模块进程启动 `RootTouchSource`。无障碍负责选择内容，Root evdev 负责旁路读取这一根手指从 DOWN 到 UP 的事件。
2. `AccessibilityContentCaptureSource` 将坐标送给 `LongPressGestureDetector`。在一次稳定按压期间，后台线程按起始坐标取样。取得有效内容后，上报当前手势已接管的标记。达到本次按下时读取的长按时长才允许挂窗。
3. `DragShareController` 管理预览、菜单和落点。移动离开菜单可以收起菜单，预览保持跟手。仅有真实 UP 且仍命中先前高亮的目标时才执行操作。
4. 文字可直接使用，图像经 `ImageStagingClient` 暂存为受限 URI。外部分享通过 `ShareLauncher` 构造显式 Intent。内部工具、暂存区和“更多”按用户的落点单独处理。

Android 14 起，服务的 [onMotionEvent](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#onMotionEvent(android.view.MotionEvent)) 会占用监听来源的输入事件。[TouchInteractionController](https://developer.android.com/reference/android/accessibilityservice/TouchInteractionController) 将触摸交给应用后停止跟踪本次交互。为保留原应用的正常触摸和持续跟手，当前实现仍要求 HyperDragShare 获得 Root。LSPosed 可用于传送门浮卡去重和识别图片接收。

## 3. 传送门图片与浮卡去重

- `PortalHooks` 仅在传送门安装 API 102 拦截器。在 `Instrumentation.callApplicationOnCreate` 后取得 Application，以 `TextContentExtensionService.onCreate` 补充晚加载路径。若错过两处初始化回调，在本次取图回调或挂载浮卡时从服务或 `BaseFloatView.mContext` 取得应用上下文，核对宿主包名后复用。异步上报模块版本和进程号。主进程观察设置通知，不保留服务实例。新增逻辑不注册触摸监听、不探测传送门 Root、不处理传送门的取消信号。
- `BaseFloatView.addToWindow` 前经受限 Provider 调用 `is_drag_content_claimed`，只有返回 true 才跳过本次浮卡。查询失败、没有接管时均继续原调用。已显示的卡片、应用自己的菜单和系统选区不在处理范围内。
- `PortalCardGuard` 在模块进程保存来源对象标记、手势号和接管时间。开启 Debug 时可按手势编号记录查询决定。取得内容后登记，出窗时可续期。按下新一轮、取消、释放、服务退出或超时使旧标记失效。每次登记有效期上限 6 秒，暂停期间始终放行。查询不包含图文和触点。
- 只有框架已确认作用域包含传送门时才提供手动重启入口。普通激活检查不启动或停止传送门。更新后若宿主仍加载旧代码，可以手动重启一次。

### 本次按压的识别图片

[传送门 4.2.1（40021）](https://xmfirmwareupdater.com/apps/com.miui.contentextension/40021/) 的 `onStartPick` 优先处理 `text_pick`，再处理 `image_pick`。图片分支可读取 `image_pick_mode.viewBitmap`，或通过 `IconManager.loadImageSync` 载入 `imgUrl`。对照[应用扩展服务 4.1.7](https://mobileosupdates.com/apps/com.miui.contentcatcher/320260414)，位图可能来自图片控件的 Drawable 或控件绘制结果，普通文本分支只交付 `viewContent`。该样本与设备记录的 4.1.9 相邻，实际返回内容依赖版本和来源页面。

1. 模块锁定有效图片或独立图片文件名后才登记本次请求。传送门 `initPresentationType` 返回 true 后，适配器只读取本次参数。同步加载需发生在同线程同一次 `onPickImage` 内，且地址与本次参数一致。优先用已加载的图片，其次用同一次返回的 `viewBitmap`。不读取静态 `sBitmap`，不自行下载，不从文件名推断文件路径。
2. `ShareImageProvider` 对每次调用检查 UID。传送门先空参查询有无待匹配的请求。通过后才核对来源包、回调时间、起始触点和矩形四边，允许 10 dp 偏差。手势开始时确定截止时间，交付前复核页面序号、暂停状态和应用规则。通过匹配后凭一次性标识交付共享内存位图。图片长宽均须至少 128 像素，分配上限 32 MiB。该条件能过滤小图标，无法保证收到原始附件。
3. 预览按原设置出现。对稳定的图片和独立文件名，允许在按下时间加设定时长后继续接收最多 250 毫秒。可能自动提取文字的候选保留原期限。超出起点 10 dp、出现菜单、抬手及取消后均不能依赖新回调改变动作。经匹配的图片回到主线程后复查当前手势、原窗口、应用规则和输入状态。仅补充识别专用画面，原来的选图入口沿用同一位置。有效图片只替换用于识别的局部画面，文本、预览、复制、分享和保存仍使用原内容。高亮识别入口并真实松手后才编码这张图。预览截图编码回调不能消耗识别请求。取消、重新按下或服务停止时回收未交付图片。无匹配结果时沿用原有局部取图和显式选图入口。
4. 对独立文件名按钮和带无动作图标的附件行，检查同包、层级、子节点、可见边界和重叠控件。按文件名可以匹配文字区域或已核验的整行。按装饰图标只接受整行，不能把图标截成附件。播放器、编辑框、密码框和无关操作控件仍受保护。
5. Debug 为回调、匹配、接收、预览后补图、移动和超期标记相对时间。只统计接收期间实际观察到的事件，过期不能证明来源从未提供数据。Debug 区分未发起匹配、没有有效回调、回调无法解析、页面变化或超期、位置等信息不符、纯文件名、已匹配但未收到图片及已收到图片。导出时单独列出框架的作用域与运行状态，以及上次握手是否为当前版本。历史握手不能证明当前注入。排查记录不包含文字、网址、图片、窗口标题、包名、坐标或一次性标识。

## 4. 长按、跟手与取消

| 阶段 | 处理 |
| --- | --- |
| 按下 | 根据当前屏幕状态、暂停截止时间、横屏偏好与输入状态决定是否开始。记录手势号、起始时间、坐标和窗口变化序号。 |
| 约 250 ms | 手指稳定时按原坐标选择文字或局部媒体。首个内容须在 750 ms 内且确认之前锁定。窗口变化或超时会使未锁定的取样作废。 |
| 允许提前移动之前 | 移动超出 10 dp 即取消。已锁定内容只留在内存中，不挂窗、识字、暂存 PNG、查询分享目标或尝试阻止背景滑动。 |
| 最后四分之一时长，最多 500 ms | 只有已锁定的内容允许提前起拖。沿用原内容，记住最新触点。 |
| 达到设定时长 | 再检查输入、应用规则、黑名单和内容开关。通过后才显示预览。按住时已发生的位移只用于定位小窗。 |
| 出窗后继续移动 | 预览跟随移动。越过系统触摸容差后才允许选择目标。进入相应菜单区域时展开，移回中央可收起，仍能重新选。 |
| 松手 | 同一帧内先移动再抬手时保留主触点最后的轴值，不补发移动。限于已经高亮且抬手仍命中的目标。松手不能创建预览、展开菜单或换目标。未命中时取消。 |

`HoldOrigin` 用手势号、原应用和原窗口编号限制内容生命周期。同应用临时菜单不能替换已锁定的内容。原窗口被移除、前台应用切换、换指、多指、丢帧、暂停、锁屏或服务断开会取消。部分系统只上报无障碍反馈中断，已出窗的拖动等真实输入结束。窗口判定见第 11 节。

`DragShareSettings` 按截止时间计算 15 分钟暂停，无须常驻倒计时。暂停会取消当前手势，保留输入和状态检测，期间不接受新取样。首页和控制中心磁贴共用截止时间。

## 5. root 输入解析

`RootTouchSource` 的步骤如下：

1. 从 `/proc/bus/input/devices` 解析 64 位或分成两段的 32 位 ABS 位图，要求同时有多点 X、Y 轴。`INPUT_PROP_DIRECT` 按位判断，优先于名称匹配。名称候选排除间接指针和触控板。普通权限下没有可用设备时以 Root 重试。
2. 按顺序用 `getevent -lp` 验证两轴最大值。某一设备缺少范围时继续检查下一候选。
3. 优先直接打开设备节点；失败时启动 `su -c exec cat <device>` 并读取其 stdout。
4. 根据模块进程位数解析 16 字节或 24 字节 `input_event` 结构。
5. 维护最多 16 个 MT slot，处理 `ABS_MT_SLOT`、`ABS_MT_TRACKING_ID`、
   `ABS_MT_POSITION_X/Y`、`BTN_TOUCH`，并在 `SYN_REPORT` 时提交一帧。新接触只沿用同帧已上报的轴，避免按钮晚于坐标时丢失 DOWN。确认按下后可等下一帧补齐另一轴，抬起时丢弃未完成的接触。只有按键的输入设备在松手时清除占位 ID。
6. 第一个坐标完整的活动 slot 负责同一次拖动。真实 tracking-id 结束或按键松开时输出 UP。第二指介入、同槽换指和 `SYN_DROPPED` 触发 CANCEL。丢帧后忽略残缺报告，等待释放边界再接收新按下。已观察到 `BTN_TOUCH` 的设备必须等其归零。
7. 服务连接或输入重建时，打开设备的瞬间手指可能已经按下，此时
   evdev 不会补发已经发生过的 `ABS_MT_TRACKING_ID` 和 `BTN_TOUCH` 边沿，只有后续的坐标帧。
   因此 `RootTouchSource` 在打开设备后调用 `EvdevTouchParser.adoptInProgressGesture()`：
   下一帧只要有完整坐标且没有看到按键抬起，就以该坐标作为 ACTION_DOWN 接管这次手势，并为该
   slot 写入占位 tracking id，使后续的抬起与第二指判断照常工作。这个许可只对一次手势有效，
   手势一旦开始就清除，抬起后的坐标帧不会伪造第二次按下。
8. `GestureMath.mapRawPoint()` 先归一化，再按屏幕真实像素及 rotation 0/1/2/3 映射。

既有设备记录如下，本版本尚未在该设备上复测。

```text
设备名：Xiaomi_Touch_Input_0
节点：/dev/input/event7
ABS 最大值：121999 x 265599
屏幕：1220 x 2656
```

因此原始值约为屏幕像素的 100 倍，但代码使用探测到的最大值做比例映射，没有写死 100。
设备节点和范围也都不能硬编码。当前只以第一个有效活动 slot 驱动拖拽，多指中途介入不属于
已验证场景。

输入线程阻塞读取设备。设备能打开和已经收到完整 DOWN 是两种不同的状态。运行时报告两项，只有收到完整 DOWN 才显示“已收到触摸”。`MiuiMotionSource` 只留作旧适配参考，当前版本没有第二路手势来源。

读取器持续不可用时，每隔约 5 秒尝试一次，连续最多重建 3 次。就绪后清零计数。重建前废弃旧引用并取消旧会话，每次创建独立实例。事件回调同时核对读取器和内容来源身份，避免旧线程的 EOF 或 CANCEL 结束另一轮手势。关闭读取管道的工作移出主线程。近手方向的传感器只在已显示预览且需要判断方向时工作，选定后即注销。

## 6. 悬浮预览与底部菜单

预览、菜单和流光光效使用 `TYPE_ACCESSIBILITY_OVERLAY`。窗口标志如下。

```text
FLAG_NOT_FOCUSABLE
FLAG_NOT_TOUCHABLE
FLAG_LAYOUT_IN_SCREEN
```

预览由本应用的无障碍服务创建。简洁样式的文字预览为 `184 x 112 dp`，最多四行，
图片预览为 `148 x 148 dp`。预览水平居中于手指，垂直放在手指上方 `20 dp`，并根据状态栏、
刘海、导航栏和分享菜单边界做夹取。

拖拽样式设置只影响这些悬浮层，不影响模块主页面。新安装、清除设置或缺少 `ui_style` 时默认使用
现代样式；已有用户保存的样式不会因升级而被覆盖。简洁样式保持紧凑矩形预览；上下位置使用
`96 dp` 高横向菜单，左右位置使用约 `112 dp` 宽的垂直菜单。流光样式是根据 JADX MCP 中
`com.oplus.contentportal` 的拖拽实现还原的独立
渲染分支：预览保持约 `112/116 dp` 的圆角小窗，拖拽开始就挂载一个全屏
`FLAG_NOT_TOUCHABLE` 光效层，光效强度随手指向下的进度增加；进入底部热区后，光效展开并
显示透明底部托盘，分享项从屏幕下方约 `168 dp` 以错峰弹簧曲线升入。两种样式都保持不可
触摸窗口和相同的命中/边缘滚动逻辑。

现代样式沿用简洁样式的上、下、左、右和近手菜单几何，但预览与菜单根节点改为
`ModernOverlayComposeView` 内的 `ComposeView`。该根节点显式提供 `LifecycleOwner`、
`SavedStateRegistryOwner` 和 `ViewModelStoreOwner`，因此可安全地
作为独立的 `TYPE_ACCESSIBILITY_OVERLAY` 窗口运行。预览始终为正方形。
文字按 Unicode 字符数量增长，图片按像素几何平均尺寸增长，最终限制为不超过屏幕宽度的三分之一。
模糊不在 Compose 中实现，也不使用 `textureBlur()`、截图采样或
`FLAG_BLUR_BEHIND`。后者会走 WindowManager 的全局 dim layer，不满足局部效果的边界。
`ModernOverlayWindow` 将每个现代根 View 放入独立的透明 `Dialog` 窗口。通过 Android 公共 `Window.setBackgroundBlurRadius()` 使用局部背景模糊。当系统关闭 cross-window blur 或设备不支持时回退为不透明 Card。窗口的透明
`GradientDrawable` 和根 View 均提供 `16 dp` 圆角裁剪，使系统效果只在预览或菜单自己的窗口范围内渲染。Compose 可见背景由 Miuix `Card` 承载，使用零内边距、默认
`16 dp` 圆角和 `surfaceContainer` 颜色；原生模糊可用时按“玻璃不透明度”混合该颜色，不可用时回退为
不透明 Card。预览与菜单仍带
`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE`，坐标仍通过 `WindowManager.updateViewLayout()` 更新 Dialog 的
DecorView。入场和退场动画直接作用于 DecorView，因此 Card 内容和原生模糊会以同一淡入淡出/缩放曲线
出现或消失，不会留下滞后一拍的模糊层。系统关闭 cross-window blur（例如省电模式或设备不支持）时，
窗口监听器会让 Compose 切换到实色 Card，不保留截图回退。现代底部菜单两侧固定内缩 `12 dp`，
命中区域随窗口边界同步收窄。现代 View 不设置 elevation 或硬阴影；分享项按 38 ms 错峰出现，
但每个项始终保留固定布局单元，因此边缘滚动保持与简洁样式相同的连续像素偏移，不会因进入动画
重排而跳到首项。复制、保存和文本分词在 Compose 中使用固定的 Miuix 图标/标识，其他应用图标
仍以 `44 dp` 画布快照渲染。手指离开菜单时先播放退出动画，最多约 220 ms 后强制移除窗口；
同一手势重新进入触发区会创建或恢复菜单。命中、边缘滚动和真实 root `ACTION_UP` 的裁决仍由
`DragShareController` 完成。

### 6.1 流光样式与 JADX MCP 的对应关系

这套效果不是凭 UI 颜色猜测出来的。MCP 当前打开的参考 APK 是
`com.oplus.contentportal 16.9.8`，关键反编译类和调用关系如下：

| MCP 类/资源 | 参考行为 | DragShare 对应实现 |
| --- | --- | --- |
| `p334z5.C3850i` (`COEViewImpl`) | 管理底部光效窗口和 enter/process2/exit 状态 | `PortalGlowView` + `DragShareController` |
| `coe_runtime_shader_view.xml` | 全屏 `FrameLayout`，底部 `COETextureViewOwn` | 全屏透明绘制层，仍不可触摸 |
| `glow_effect.coz` | 光效素材，参数 `_HaloAlpha` | Canvas 光带、粒子、波纹，强度由拖动进度控制 |
| `process1_StandardPhone_enter/exit` | 进入/离开底部热区 | 光效从基础亮度平滑增减 |
| `process2_StandardPhone` | 到达托盘时的一次性展开动画 | `expandMenu()` 与分享项错峰进入 |
| `p280v5.C3457i` (`DragViewHelper`) | 预览 200 ms 缩放/透明度动画 | `startPreviewEnterAnimation()` |
| `p320y5.C3755m` (`MainPanelHelper`) | 处理拖动位置、边缘滚动和项目放大 | 既有命中/滚动逻辑 + `portalItemScale()` |
| `p320y5.C3746d` (`AnimationHelper`) | 列表项从约 500 px 下方弹入 | `PORTAL_ITEM_ENTER_OFFSET_DP` + `OvershootInterpolator` |

参考实现还在 `layout_bg_settling.xml` 中用截图层承载托盘，并通过系统窗口/Surface 动画做
屏幕倾斜和导航栏处理。DragShare 的旁路输入窗口不能安全地接管宿主 Surface，因此本版本
保留光效、分段展开、错峰弹入和距离缩放，暂不复制整屏倾斜；这不影响分享命中和跟手坐标。

底部菜单高 `96 dp`（流光样式为 `152 dp`）。左右位置使用 `ScrollView`，上下位置使用 `HorizontalScrollView`。简洁和现代样式在出窗后移动超过系统触摸容差即可选择，不要求再次朝边缘移动固定距离。若起点已在热区，仍需在出窗后继续移动。菜单暂时收起后，同一次手势重新进入热区仍可再次展开。

背景不透明度、背景圆角和菜单到边缘距离只作用于简洁样式。背景不透明度使用绝对 alpha，`100%` 完全不透明。简洁菜单将背景作为独立图层绘制。“图标不透明度”同时作用于所有样式的目标图标
和名称。“手指移开时关闭分享菜单”是四种样式的公共设置：简洁、现代和流光菜单只在
实际菜单或触发带内保持展开，环形菜单只在展开面板及其项目缓冲区内保持展开。离开后会暂时
收起，同一手势重新进入对应触发带仍可再次显示。普通线性菜单会在约 `160 ms` 内淡出后移除；
现代菜单由自身的窗口退出动画收起。流光样式在屏幕底部约 `96 dp` 的热区展开，收起时光效从
托盘展开态平滑退回当前下拉进度。
`ShareTargetRepository` 以当前 MIME 构造 `ACTION_SEND`，查询默认且 exported 的 Activity，
去重后加载图标和名称，按菜单方向选择横向或纵向滚动容器。“复制文本”和“复制图片”分别是
文字与图片菜单的内置首项；图片菜单随后是“保存到本地”，文字菜单随后是“文本分词”。文字复制
使用普通文本剪贴板，图片复制会等待 PNG 暂存完成后以 `ClipData.newUri()` 写入可读取的图片 URI。
两个复制项在“菜单可见性”页独立控制，所有内置动作也都遵守菜单可见性设置；保存/分词不会出现
在另一种内容类型的菜单中。复制、保存到本地和文本分词在简洁、流光、环形和现代菜单中
都复用模块已有的 `ic_copy`、`ic_download`、`ic_text_segment` 矢量图标，绘制在 `#FF3482FF` 的
圆角瓷片上并统一使用白色图案；圆角和图案内缩沿用原有内置应用图标比例。现代菜单不再显示目标名称的首个字。分词页在应用进程使用本机 `cppjieba` 词典。仅在用户调用搜索、查词、分享时把选中内容交给外部服务。

`ToolTheme` 读取首页的浅色或深色设置，`ToolSheet` 使用 Miuix 的底部面板。普通竖屏下，分词和识别内容区高度为窗口的 54%，更多应用为 78%。高度小于 480 dp 的窗口用 86%。暂存区和自定义动作沿用设置页的整页布局。四种拖动菜单共用主题色和高亮色，触摸跟踪、命中与松手仍由原控制器负责。

`WordSelection` 把分词结果映射回原文 UTF-16 区间。拆字使用 ICU 字符边界，保留组合字符。选区只记录偏移，连续选词保留间隔，全选返回原文。横向起步滑选以按下时的选择为基准，回划恢复原状。纵向或斜向起步留给列表滚动。未选择时禁用复制、分享、搜索和查词。详见[交互评审](interaction-review.md)。

命中判断使用每个菜单项的屏幕坐标。手指进入线性菜单对应滚动轴两端的热区后，主线程每约 16 ms
按当前进入深度滚动：刚进入热区时为设定速度的 `20%`，随后按深度平方缓入加速，距离物理屏幕边缘
约 `8 dp` 时即达到设定的最高速度；滚动后立即重新计算当前手指下面的目标。简洁样式的命中项轻微放大；
流光样式按距离连续缩放，中心项最高约 `1.23x`，相邻项每隔一个项目宽度减少约 `0.13`，
与 MCP 的 `C3755m.m16626x()` 公式一致。真正的 ACTION_UP 到来时，只有落点仍命中某个目标
才会分享；否则只移除预览和菜单。

### 6.2 环形样式与当前 JADX MCP 软件的对应关系

“环形”按当前 MCP 中的 `com.oplus.rom.circlemenuview` 源码和参考应用实机行为重建。MCP
返回的 dex 没有可用的 Manifest/资源列表，但菜单布局类和控制器完整可读。dex 中同时保留
上、下布局类；当前参考应用实际只开放左、右侧触发，因此 DragShare 也只启用左右两侧：

| MCP 类 | 从源码确认的行为 | DragShare 对应实现 |
| --- | --- | --- |
| `CircleMenuLeftLayout` | 左边缘容器；起始角 `18°`，每个子项增加 `36°` | `EDGE_LEFT` |
| `CircleMenuRightLayout` | 右边缘容器；起始角 `198°` | `EDGE_RIGHT` |
| `CircleMenuTopLayout` / `CircleMenuBottomLayout` | dex 中存在但参考应用当前交互不开放 | 运行时不触发 |
| `p111ha.C3154y` | 边缘热区、截图背景、菜单和窗口生命周期 | `DragShareController` 环形分支 |
| `p111ha.C3122a` | 圆菜单适配器，最多排列五个项目 | `CircleMenuOverlayView.setTargets()` |

布局的 `m(float)`/`n(float, boolean)` 使用同一组圆周公式，半径来自
`float_circle_item_to_radio_size`，相邻项目间隔固定 `36°`。关键点是它不是屏幕内部的整圆：
侧边容器的横向深度约为半径、纵向跨度约为直径，圆心落在物理屏幕左边或右边，屏幕内只
显示半圆。控制器的 `m17103W`、`m17104X` 对应左、右打开流程；`ObjectAnimator` 时长为
`500 ms`，菜单从 `0.7` 缩放并沿边缘方向偏移约 `0.3 * float_circle_view_width` 后进入。
项目切换/淡入还使用 `300 ms` 动画，关闭使用约 `400 ms` 加速动画。

DragShare 的实现细节如下：

- 只有屏幕左、右边缘的中间约 `80%` 高度可触发。手指接近时在当前位置绘制局部边缘光，
  停留 `200 ms` 后展开，和 MCP 的侧边 Rect 与 `postDelayed(..., 200L)` 一致。
- 菜单窗口仍是全屏 `FLAG_NOT_TOUCHABLE` 覆盖层，项目坐标由 root evdev 事件驱动，避免
  改变 Android 当前手势的事件归属。
- 展开瞬间记录左/右方向和纵向锚点，此后 MOVE 只更新命中目标，不移动半圆、不切换边缘。
- 开启公共的“手指移开时关闭分享菜单”后，离开半圆面板的扩展区域会折叠；重新进入左右
  触发区并停留 `200 ms` 可以在同一手势内重新展开。
- 菜单最多显示五个分享目标，按 `36°` 间隔布置；左右两侧都按自然顺序从上到下排列，第一个
  目标在最上方，第五个目标在最下方。项目进入动画为 `500 ms`，命中时放大约 `1.12x`。
- 当目标超过五个且手指停留在圆弧首/尾项目上时，按约 `300 ms`（随滚动速度设置缩放）
  滚动一个目标。重叠目标复用原 View 并沿圆弧移动，离场目标淡出，新目标从圆弧外进入；
  位移动画和命中缩放使用不同 View 层级，不会互相取消。新目标先以 `LayoutParams` 固定到
  目标圆弧坐标，再通过相对位移淡入，不使用首次布局前会以 `(0,0)` 为起点的绝对 `x/y`
  动画，因此不会从屏幕左上角飞入。
- 环形目标 View 在真正展开时才创建并立即定位，未展开的全屏覆盖层没有处于 `(0,0)` 的子项，
  避免触发拖拽时在屏幕左上角闪出半透明应用图标。
- “保存到本地”与应用目标使用同一个五项滑动窗口，不再固定占位；滚动后它也会正常离场。
- 松手仍沿用原有显式分享和图片 Provider 链路。

MCP 还会对截图背景做 `500 ms` 的缩放/平移动画，并在部分设备上配合 Surface 做整屏倾斜。
当前模块不能安全接管传送门的 Surface，因此环形样式复刻了边缘光、圆周几何、分段展开和
项目动画，暂不复制整屏倾斜；这不影响跟手、命中或分享。

## 7. 设置页与运行时参数

启动 Activity 已从旧的原生 `LinearLayout` 页面迁移为 Miuix Compose：

- `MiuixTheme(ThemeController(...))` 使用显式 `ColorSchemeMode.Light` 或 `Dark`；
- 主界面是一个外壳 `Scaffold`：底部 Miuix `NavigationBar` 有“主页/设置/关于”三个页签，内容区是
  `HorizontalPager`，三页可以左右滑动切换。点击页签用 `animateScrollToPage` 平滑滚动，高亮在
  点击瞬间就切换（`MainTabState`），不等动画结束。不在“主页”页签时系统返回键先回到主页；已在
  主页或已进入二级页时返回键仍按原行为结束 Activity 或出栈；
- 底栏和每一页的顶栏都用 miuix `textureBlur` 做背景模糊：`blurRadius = 25f`，混合色为 `surface`
  的 `0.8` alpha（`DragShareBlurredTopBar`）。外壳持有一个 `LayerBackdrop` 供底栏采样 pager
  内容，每一页再各自持有一个供自己的顶栏采样该页列表；同一个 backdrop 不能既被某个树采样又被
  它自己消费，否则 HyperOS 上会出现 RenderThread 递归。`isRuntimeShaderSupported()` 为 false 时
  两处都退回不透明 `surface` 并恢复底栏分割线；
- 页内 `Scaffold` 只消费水平方向的 system bars 与 display cutout（`pageWindowInsets()`），底部
  留白由外壳 `innerPadding` 经列表末尾的 `Spacer` 补齐；页内 `Scaffold` 传 `popupHost = { }`，
  下拉选项和对话框统一渲染在外壳 Scaffold 上；
- 主页状态卡沿用 InstallerX 的 Miuix 视觉：已激活用浅绿 `#DFFAE4`（深色 `#1A3825`），部分激活用
  `#FAF3DF`（深色 `#3A3018`），未激活用 `#FAEEEE`（深色 `#381A1A`），检测中用 `surfaceContainer`。
  状态图案使用 Material `CheckCircleOutline` 和 `ErrorOutline`，尺寸 `170 dp`，在卡片右下区域按
  `(50 dp, 38 dp)` 偏移并裁切，颜色为 `#36D167` / `#D1A336` / `#D13636`。卡片只有两段文字：
  `20 sp` 标题（正在检测 / 未激活 / 部分激活 / 已激活）、`36 dp` 间隔和 `14 sp` 状态来源
（`ROOT` 或 `ROOT · 无障碍`）。点卡片时，如果开关或连接异常就去系统设置，已开启并连接时重新检测。
- 首页展示当前样式对应的菜单方向、暂停操作和具体检测项。输入连续自动重试三次后仍未就绪时，服务已连接、屏幕解锁且未暂停才提供“重新连接触摸输入”。每次点击只启动一个新读取器，旧输入源回调失效。系统开关和连接异常时提供“开启无障碍服务”或“检查无障碍服务”，另有“检查后台限制”打开本应用信息。Debug 开启时显示最近一次长按和上次进程退出。
- 检测项依次为 Root 权限、无障碍开关、无障碍连接、Root 输入、内容获取方式和模块版本。切换页签不会触发新一轮 Root 探测。
- 关于页整体成为“关于”页签，不再有返回图标；开放源代码许可仍是二级页；
- 可见性页、排序页和无障碍应用黑名单页仍是二级页，都使用 `Scaffold` + `MiuixScrollBehavior` +
  可折叠 `TopAppBar`；二级页使用 Miuix `miuix-navigation3-ui` 的 `NavDisplay`、`NavKey` 和装饰后
  `NavEntry`，沿用其默认 500 ms 前进、返回和预测返回动画，并保留返回导航图标；
- 页面入口使用 Miuix `ArrowPreference`；可见性应用组使用 Miuix `Card` + 三态 `Checkbox`，
  Activity 子项使用二态 `Checkbox`；
- `OverlayDropdownPreference` 提供颜色和拖拽样式（简洁、流光、环形、现代）选择；
- `SwitchPreference` 控制文字分享、图片分享、拖动时阻止背景滑动、移开时关闭菜单和横屏识别等选项。横屏默认关闭。“识别与分享”中可调整长按时间，滑块松开后写入设置，无障碍调节立即写入。手势按下后固定该次时长，下一次按下再读取新值。
- `SliderPreference` 提供边缘触发距离、滚动速度和公共图标不透明度。
- 简洁样式额外提供菜单位置（上、下、左、右、近手方向）、背景不透明度、背景圆角和菜单到
  边缘距离。近手方向在
  菜单展开前根据倾斜更新：左高右低显示在右边，右高左低显示在左边；第一次展开会锁定侧边
  并立即注销传感器，本次手势后续即使菜单暂时收起也不会换边。
- 现代样式复用菜单位置（底部菜单两侧保留 `12 dp` 空隙），并提供原生局部模糊半径
  （`0..150 dp`）和 UI 标题为“模糊不透明度”的滑块（`0..90%`）。底层仍使用
`modern_glass_opacity_percent` 表示 Card 玻璃颜色混合。保存后在下一次拖拽生效。

设置页提供入口可见性和排序页面。

- 可见性页先把文字和图片 MIME 能处理的 Activity 合并，再按包名分组。列表结构按 KernelSU
  `SuperUserMiuix` 的搜索结果源码实现：应用大类卡使用正常的 `12 dp` 页面边距，不带左侧缩进
  短条和右侧箭头；父图标为 `48 dp`，文字只显示“已显示 x 个”。点击 Checkbox 以外的卡片区域
  展开/折叠 Activity 子项。子项使用 `6 x 24 dp` 左侧短条、`40 dp` 图标以及更小的标题/摘要
  字号。图标不再直接放大 `ResolveInfo.loadIcon()` 的 Drawable，而是和 KernelSU 一样使用
  `AppIconLoader 1.5.0` 先按 `48 dp` Launcher 规则归一化，再分别放入 `48 dp` / `40 dp` 容器；
  Activity 摘要会移除前置应用包名，只显示包内类名。应用 Checkbox 在全部可见、部分可见、全部隐藏时分别显示 On、Indeterminate、Off；
  点击部分选择会全选，点击全选会全部隐藏。子项 Checkbox 仍可独立控制。内置“复制文本”“复制图片”“保存到本地”和“文本分词”
  位于“内置功能”组。
- 可见性页顶部操作菜单提供“全选/全不选/全展开/全折叠”；排序页使用稳定的 `ComponentName.flattenToString()` 作为键，采用 XiaomiHelper 同款的
  `rememberLazyListState`、`dragContainer`、`DraggableItem` 和 `animateItem`：长按后列表会
  实时换位，靠近可视区域边缘会自动滚动，松手后使用弹簧回弹；顺序在拖动结束时保存。未知的
  新应用会在保存顺序之后自动追加。内置“复制文本”“复制图片”“保存到本地”和“文本分词”不进入可排序应用列表，运行时固定
  置于各自菜单的应用项之前（可见性仍可单独关闭）；在可见性页关闭的目标不会进入排序列表。
   四个内置动作与其他应用一样使用固定图标槽位；设置页和注入进程菜单都使用 `#FF3482FF` 圆角
   瓷片承载模块已有的白色复制、下载和分词矢量。
   排序项拖动时只提升 `zIndex` 和跟随位移，不额外绘制阴影。

可见性页和排序页进入后先提交 TopAppBar 与 Miuix `CircularProgressIndicator` 首帧，再在
`Dispatchers.IO` 查询 PackageManager 分享目标；查询完成后才组合列表，避免导航动画被同步
查询阻塞。`HorizontalPager` 的 `PagerState`、三个页签各自的 `LazyListState` 以及主页和设置页的
`TopAppBarState` 都提升到导航容器外层，因此进入任一子页再返回时会恢复原页签、滚动位置和标题
折叠状态。

`OverlayDropdownPreference` 必须位于 `Scaffold` 内，否则 Miuix 的弹出选项不会渲染。滑块
只在 `onValueChangeFinished` 时写入配置，避免拖动时频繁写磁盘。Activity 使用
`WindowCompat.setDecorFitsSystemWindows(false)`，系统栏透明；所有页面由 Miuix Scaffold 和
TopAppBar 统一消费 system bars、display cutout 与底部导航栏 insets，实现 edge-to-edge。

“应用黑名单”由模块自身管理。使用 `QUERY_ALL_PACKAGES` 查询已安装应用，支持名称或包名搜索。当前桌面与输入法始终跳过。每个应用规则只允许跟随全局、禁用、仅文字、仅图片，无法绕过黑名单或已关闭的内容开关。

### 7.1 激活和恢复

`ActivationMonitor` 持有进程级状态。页面首次创建时探测一次，回到前台的真实 ON_START、已连接时点状态卡或手动重启结束时可刷新。忽略注册观察者时系统重放的 ON_START。Root 授权检测使用限时任务，结果与开关及本进程的连接状态合并。Root 未授权时仍显示无障碍状态。开关开启、服务已绑定、输入已就绪且收到完整 DOWN 后才显示已激活。

`AccessibilityRuntimeStatus.isServiceEnabled` 只读 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`，按冒号分隔并用 `ComponentName.unflattenFromString` 比对包名和类名。仅保留本服务是否匹配。读取受限时再查询已连接的服务，能确认时显示开启，不能确认时显示“系统未提供状态”。`onServiceConnected`、`onUnbind` 和 `onDestroy` 分别维护服务连接。状态或输入变化只更新对应检测项。

`observeServiceSwitch` 在页面处于 STARTED 状态或磁贴可见时注册观察者。离开后注销，不在后台轮询或改写系统设置。控制中心的 `DragShareTileService` 在点击时再核对开关和连接。开关已关闭或服务未连接时经 AndroidX 进入系统无障碍设置，原有暂停截止时间不变。已连接时切换暂停，锁屏时先等用户解锁。

### 7.2 设置与传送门

设置保存在模块 UID 的 SharedPreferences，跨进程只经受限 Provider 传递。兼容的设置 Bundle 也固定为无障碍来源。旧进程若还加载着旧代码，更新后可手动重启传送门。激活握手、浮卡接管和可选的识别图片接收分别使用独立调用。

`XposedServiceStatus` 独立观察框架服务，在后台读取作用域。框架不回应、版本不支持或作用域不包含传送门时，不展示重启入口。手动重启在模块进程执行，避免重复点击，完成后提示结果，不修改暂停时间。旧版传送门的注入诊断与取词实现可以在历史版本查看，主界面不再使用该分支。

### 7.3 边缘触发距离

边缘距离范围为 `24..200 dp`，默认 `56 dp`。运行时先将 dp 转成屏幕像素，再限制为不超过
屏幕宽度的一半，避免左右触发区重叠。将滑块调到最大时，在常见手机上右侧触发区会接近
屏幕右半边，手指越过中心线不远即可开始向右滚动；左侧同理。

环形样式复用同一个设置值作为左右热区宽度；上下边缘不会触发。它控制的是半圆菜单确认
区域，而不是横向列表滚动，菜单会在热区内停留 `200 ms` 后展开。

### 7.4 滚动速度

速度范围为 `120..1200 dp/s`，默认 `560 dp/s`。该值定义手指进入距物理屏幕边缘约 `8 dp` 的
内缩满速带时的最高速度；进入热区的起点以 `20%` 速度开始，并按进入深度的平方持续加速。边缘滚动任务仍以约 16 ms 调度，
每帧根据实际经过时间计算 `速度 * 深度倍率 * deltaTime` 的像素位移，并累计不足一个像素的小数，
而不是固定每帧移动 9 dp，因此在不同刷新率和设备密度下更接近用户选择的速度。

### 7.5 悬浮窗深色配色

浅色配色保持原有白色预览、浅灰菜单和深色文字。深色配色使用深灰预览/菜单、浅色文字和
流光样式使用蓝青紫光带和低透明度选中态；颜色只影响 DragShare 自己的窗口，不改变传送门或
目标应用的主题。
配置在创建新预览时读取，因此已经显示的当前会话不会中途换色。

### 7.6 拖拽时阻止背景滑动

开关默认关闭。开启后，只有预览已显示且 Root 输入有效时才尝试启动 `BackgroundTouchBlocker`。预取期间保留原页面交互。成功时原应用可能收到取消事件，Root evdev 仍负责同一手势的结束判断。设备不支持时保持旁路观察，原页面或原应用菜单可能响应同一次触摸。结束、取消和服务销毁时清理监视器。

### 7.7 目标可见性、排序与内容开关

`DragShareSettings` 新增以下独立键：

| 键 | 含义 | 默认值 |
| --- | --- | --- |
| `preview_trigger` | 旧版触发值，仅保留用于兼容。长按入口忽略 | 3 |
| `haptic_feedback` | 小窗出现时请求系统触感 | true |
| `app_rules` | 按行保存包名与规则 | 空 |
| `preview_distance_dp` | 旧版触发距离，保留原值 12–64 dp | 24 |
| `accessibility_skip_editable_controls` | 无障碍跳过输入框、滑块和评分控件 | true |
| `pause_until_millis` | 暂停结束的 Unix 毫秒时间，0 代表未暂停 | 0 |
| `content_capture_mode` | 运行时和兼容 Bundle 均固定为无障碍 | `1` |
| `text_sharing_enabled` | 是否创建文字拖拽会话 | `true` |
| `image_sharing_enabled` | 是否创建图片拖拽会话 | `true` |
| `shared_copy_location` | 分享图片的存放位置：`0` 公共目录、`1` 仅模块私有目录 | `1` |
| `ui_style` | 拖拽样式：`0` 简洁、`1` 流光、`2` 环形、`3` 现代 | 现代（`3`） |
| `hidden_targets` | 被隐藏的 Activity/内置动作键集合 | 空集合 |
| `target_order` | 旧版通用顺序，图文各自未设置时使用 | 空（沿用系统顺序） |
| `text_order` / `image_order` | 文字或图片的分享组件顺序 | 空 |
| `pinned_text` / `pinned_image` | 两种菜单各自的固定组件，最多 6 个 | 空 |
| `aliases` | 两种菜单共用的自定义名称和单字符图标 | 空 |
| `quick_drag` | 忽略旧值，下次保存移除，兼容 Bundle 固定关闭 | 关 |
| `hold_drag` | 固定为单指长按，忽略旧值 | 开 |
| `hold_duration_ms` | 500 至 3000 毫秒，每档 100 毫秒，按下时读取 | 2000 |
| `compact_menu` | 精简菜单与更多入口 | 开 |
| `show_recent` | 精简模式使用最近打开的应用入口 | 开 |
| `recent_text` / `recent_image` | 各保留最多 6 个组件名，无文字或图片 | 空 |
| `suggestions` | 推荐文字操作 | 开 |
| `simple_menu_position` | 简洁菜单位置（上/下/左/右/近手） | 下 |
| `simple_menu_opacity_percent` | 简洁菜单背景不透明度 | `100` |
| `simple_menu_corner_radius_dp` | 简洁菜单背景圆角 | `8 dp` |
| `simple_menu_edge_distance_dp` | 简洁菜单到所选屏幕边缘的距离 | `8 dp` |
| `icon_opacity_percent` | 所有样式的分享目标图标与名称不透明度 | `100` |
| `modern_blur_radius_dp` | 现代预览/菜单 View 的原生局部模糊半径 | `60 dp` |
| `modern_glass_opacity_percent` | 现代 View 的玻璃颜色混合不透明度 | `36` |
| `close_menu_when_pointer_leaves` | 四种样式离开菜单/触发区域后暂时收起 | `true` |
| `accessibility_landscape_recognition_enabled` | 无障碍模式在横屏时是否允许长按识别 | `false` |
| `accessibility_blacklisted_packages` | 无障碍模式用户选择的应用包名集合 | 空集合 |
| `accessibility_long_press_timeout_millis` | 历史配置，不影响长按时间 | `0` |
| `accessibility_recognition_sensitivity_percent` | 历史配置，不影响长按容差 | `100` |
| `log_level` | `0` 关闭、`2` 开启 Debug。旧信息等级和未知值按关闭处理 | `0` |
| `log_destination` | `0` 系统日志、`1` root 保护的文件 | `0` |

“图片存放位置”对应 `shared_copy_location`。默认使用模块私有目录，避免相册出现临时副本。少数接收方读不到时可切换到公共目录，相册在保留期内可以看到副本。模块进程执行 `publish_image` 时重新读取本地设置，见 9.2。

设置保存在模块 UID 的 SharedPreferences 中，无障碍服务读取本地设置。
控制器按 MIME 查询可接收的目标，过滤隐藏键，按图文顺序排序，最后追加新发现的应用。
`TargetCache` 缓存组件名、名称和图标工厂 60 秒，包变化和配置变化时重新查询。图标每次单独创建。
精简菜单优先展示复制和分词，图片菜单展示复制、保存与识图扫码。随后最多补齐 4 个应用，先放已固定的，再补最多 2 个最近使用的，剩余按图文排序放置。5 或 6 个已固定的组件继续保留。
`MenuViewport` 按实际可用像素、密度、字体和方向计算可完整显示的格数。环形保留 5 格，矮侧栏改为 50 dp 高的图文并排行。若有暂存、文字操作或超出容量的应用，第一屏预留“更多”，其余固定项仍能滚动到。展开模式保留全量入口。
`ActionIcon` 以 24 单位的矢量路径绘制图标，宿主也能直接使用。只有用户自定义的单字图标依赖字体。
关闭精简菜单或最近使用会清空两类最近记录。仅在调用 startActivity 未抛异常后通过
`remember_share_target` 记录组件名，不推断发送结果。

排序页分别管理文字与图片的顺序和固定入口。点按可编辑共用名称（最多 14 个码点）或单字符图标。
`SmartActions` 用本地规则生成链接、拨号、短信、地图、日程、翻译和搜索建议，快递与商品走系统网页搜索。
推荐覆盖带标签的快递单号、部分常见快递前缀、座机、相对周次、中文时间和外语。自定义规则优先，仅在有可用目标时占用名额。外部分享和推荐通过系统核实类型并过滤不可导出、停用、暂停或需要本应用没有的权限的目标。选择“提取链接”只复制网址，其他动作等用户明确投放或点选后发起。

“更多”通过受限的 `create_target_picker` 获取不可变、一次性的 PendingIntent，打开未导出的
`MoreTargetsActivity`。仅接受文字或本模块暂存的 UUID 图片 URI。选择器遵守隐藏列表，
按“操作”和“分享给”分区，可搜索操作名、应用名、别名和包名。固定应用排在前面。只在点选真实的图片接收应用后调用 `publish_image`，搜索、取消、暂存和文字动作不会发布公共副本。

关闭某一类内容会阻止该类会话，另一类仍受应用规则约束。

#### 长按内容选择

- `HoldMediaRegion` 在当前活动窗口按原触点判断。按中明确播放器时返回带 `videoBlocked` 的拒绝结果，在截图、OCR 和传送门占用标记之前结束。判断依据包括播放器类名、资源 ID、明确的播放器描述或带视频语义的渲染表面。带前缀的播放器容器标识只有和触点处的 SurfaceView 或 TextureView 同时出现时才用于避让。暂停与播放使用同一规则。仅有一般渲染表面或“视频”标签不足以拒绝。重叠区域优先保护播放器，区域外保持正文和局部图像选择。
- 自绘封面可通过明确的封面描述、资源名或专用视图类型识别。封面必须完整可见，短边至少 44 dp，长边不超过短边 3 倍，面积小于半屏。带封面标识的外框可通过唯一可见的同尺寸空白直接子节点确认画面。子节点必须同包、同层，排除正文、编辑区和密码。触点处的独立文字和控件优先，播放器保护在判断封面前生效。
- 对照[哔哩哔哩官方下载页](https://app.bilibili.com/)提供的 9.25.0（9250300）Android 布局，首页推荐有 `cover_layout → cover`，搜索有 `cover` 与时长、标题并列或 `cover_parent → cover`。布局与实际无障碍节点可能不同。没有图片标识时，只对同卡中既有下半部小型播放信息或时长、又有图外标题的独立横图区域补充判断。时长可在同级小角标内再嵌一层。裁剪范围始终取现有节点，不能由触点、角标与标题推算。未匹配时不接管，不禁止传送门自行显示。
- Debug 会在锁定本地图片时记录相对时刻。在无候选且复读仍未找到区域时，使用已有快照区分读取不完整、只有大范围页面、组合控件、无标识或带标识的独立区域。保留抬手时的最终结果。日志不保存节点名、标识、正文或几何位置。
- 仅有图片文件名的自绘卡片需满足局部尺寸和宽高比要求。短边至少 72 dp，长边至多为短边的 3 倍，区域小于屏幕面积的 80%。当叶节点只提供文件名或明确的查看图片提示时，可以由同包、同窗口层、同边界且没有文字的直接父容器提供点击依据。图内重复的同名大标签不替换图片。可操作文字、链接、不同标题和独立文件名行保留原先的优先级。
- 仅对具备文字行形状的弱图像候选尝试本地识字。原有范围内，高度至少 72 dp 且宽度没有超过高度 3 倍的横图保留图片菜单。先检查输入、图文开关、应用规则、黑名单和识别项的可见性。待确认图片只保留在内存，不使用 Root 再次取图。二维码解码仍在主动选择识图扫码后运行。
- `FilenameScan` 保管识别专用的位图，文件名被当成纯文字时另行判断取图范围。保留文字并独立判断局部取图条件。仅在遍历完整、图片和文字都允许、没有命中屏蔽规则、独立叶节点的区域完整可见且无保护控件或播放器重叠时尝试一次。图块最短边 72 dp，长短边之比不超过 3，面积小于屏幕的 80%。原页面变化、超过取样期限或已开始拖动后到达的画面直接丢弃。复制、分词和普通分享仍只使用文字。
- 同名同边界的父子节点在文字去重时可能保留父节点。仅当其唯一直接子节点是同包、同窗口层、同名、同边界且可见的叶节点，才复用原范围。保护控件、视频、其他叶节点和树不完整仍阻止取图。
- Debug 记录菜单使用页面文字、自动取字或图片区域。若文件名无法取得画面，补充一项固定原因，包括读取不完整、形状、重叠、控件、超时、场景变化和系统取图错误。不记录文件名、页面说明或识别内容。

#### 内容工具

- 图片菜单和暂存区共同使用未导出的 `ScanActivity`。透明窗口内的 Miuix `WindowBottomSheet` 高度约为可用区域的 54%，可滚动和下滑关闭。显式投放后一次解码，先用 ZXing 读取二维码，再用随包的 ML Kit 中文模型提取文字。两种结果都有时显示切换标签，各自可以编辑，单项失败仅重试失败项，取消后不再发布迟到结果。后台读图结束后统一回收位图。
- 文件名菜单在“识图扫码”落点确认后才将局部图像编码为私有 PNG。编码完成后再次核对原手势、设置和应用规则。取消、超时或替换手势时拦截迟到结果，不创建公开图片副本。
- 无有效画面时，`builtin:pick_scan` 临时目标开启系统单图选择器，不传入文件名或聊天文字。仅接受本次选择器返回的外部图片 URI。常规识别入口 `ScanActivity` 不导出，要求私有暂存 URI。
- `IncomingImageActivity` 通过 [Android 系统分享](https://developer.android.com/develop/ui/compose/sharing/receive) 或打开方式接收单张图片，检查临时读取授权，核对各字段是否指向同一个外部 content URI，排除私有 Provider、多图及其他操作。仅复用半屏面板，不接受内部动作和模式覆盖。本应用的菜单排除自身接收入口。
- 从系统选图或其他应用接收的内容在后台核对图片类型。用同一文件描述符读取，声明大小及实际读取均限制在 32 MiB 以内，支持未预先报告大小的流。最长边限制 2048 像素。仅读取、不持久授权、不按文件名枚举文件。
- `builtin:recognize` 统一控制识图扫码。旧的 `builtin:ocr` 和 `builtin:qr` 单独隐藏时只运行另一项，双隐藏迁移为隐藏组合入口。仅当用户明确重新启用组合入口时恢复两项。网页限定有域名、不含用户信息的 HTTP(S) 地址，须点按才打开。开启推荐后可为识别出的文字给出一项拨号、地图、日程或网页操作。
- `DropTools` 从已授权的 Provider 获取一次性不可变 PendingIntent，目标固定为未导出的识别页、暂存区或应用选择器。识别页仅接收私有图片 URI，Google ML Kit 中文模型随包提供，ZXing 解析二维码，网页要再次点按。应用清单移除网络权限及数据传输后台组件。SDK 说明见 [ML Kit](https://developers.google.com/ml-kit/terms)。
- 自定义动作使用本地偏好 `custom_actions` 保存。只接受 HTTPS 查询参数中的单个 `{text}`，原文经编码，匹配时无外部调用。内置推荐开关与用户自定义动作相互独立。
- 识别结果可以直接分词，只传递当前标签编辑后的文字。分词建议用当前选区匹配，横向滑选期间保留之前的操作行并暂时禁用，结束后再求值。文本分享关闭、暂停或已隐藏分词时不显示识别页的分词入口。
- 暂存区通过 [Compose 拖放接收区](https://developer.android.com/develop/ui/compose/touch-input/user-interactions/drag-and-drop) 接受前台的明确投放。只接收单条纯文字或一个外部图片 URI，检查暂停和类型开关，拒绝同页回拖、多项、嵌套操作和混合数据。在实际投放时申请临时权限并检查读权，在后台限量读取、验证图片，完成后释放。PNG 和 JPEG 保留原始字节，其他可解码格式按识别器尺寸上限转 PNG。失败不删除旧内容。
- 长按卡片中的文字或图片以[系统跨窗口拖放](https://developer.android.com/develop/ui/views/touch-and-input/drag-drop/multi-window)送出。只使用纯文字或新暂存的只读 PNG URI。图片准备中松手即取消拖动，不提供暂存目录、写入权限或公开副本。系统拖放事件只处理暂存区自身的操作，不能替代全局输入的真实松手。
- `ShelfStore` 用私有 noBackupFilesDir 和原子索引保存最多 30 项，单条文字最多 64 KiB，单图最多 32 MiB，图片合计最多 128 MiB。导入 UUID 避免重复保存，容量不足时保留旧数据。未置顶项保留 7 天，取消置顶后重新计时。JobScheduler 按最早到期时间安排清理，模块启动和访问时补清。图片再分享时重新暂存，选择接收应用后才按配置决定是否产生公共副本。

### 7.8 设置兼容与版本迁移

1.9.10 首次采用独立正式包名和证书，与旧测试包并存。设置、授权与暂存区无法跨包继承。1.9.22 可覆盖正式版 1.9.10 至 1.9.21。统一使用无障碍长按，默认 2 秒。旧规则中的 `EDGE` 和 `DRAG` 恢复跟随全局，保留禁用、图文限制、黑名单、固定项、隐藏项、顺序、别名、暂停和暂存数据。曾只依赖传送门的用户须手动开启无障碍。

沿用旧版隐藏项迁移逻辑。原 `text_copy_enabled`、
`image_copy_enabled` 和共享的 `builtin:copy` 隐藏状态迁移为 `builtin:copy_text` 与
`builtin:copy_image` 的独立可见性；下一次保存设置时会清除旧的两个开关键。

### 7.9 日志与诊断

“设置 → 调试 → Debug”默认关闭。开启后可选系统日志或文件。关闭时清空应用内排查记录、最近一次长按结果与待写队列，停止额外采集、日志写入和分享结果探测。不会自动删除用户已经保存的文件。正式 APK 保持系统级 `debuggable=false`。

- `HoldDiagnostics` 保留最近一次持续至少 1 秒的按压结果，轻触不覆盖。小窗挂载和准备完成分开记录。选中、松手和实际动作由控制器按同一个手势编号记录。只在移动期间高亮、松手仍在同一目标内时交付。请求打开目标无法证明对方已接收。
- `HoldLog` 仅在 Debug 期间用应用私有 SharedPreferences 保存最近 160 条枚举和时间、编号、耗时，重复移动不逐帧写。只读观察本服务的系统开关变化，另记服务连接、输入状态、重试和锁屏事件。预览最近 12 条，经系统文件选择器单独导出，不读取系统日志、详细文件、包名列表或图文。清空后，旧手势回调不能写回。停止运行期间无观察数据。
- 图片暂存失败会保留失败状态。落到需要 URI 的目标时立即反馈，本地保存仍可用原位图。下一次预览接管时撤销旧等待，成功、失败及超时回调必须匹配原会话。
- `LastAppExit` 仅在 Debug 打开且页面需要展示或导出时读取本应用主进程上次退出的时间和原因分类。不会读取堆栈、详细描述、其他应用历史或原始日志。Android 13 的“用户请求停止”还可能包含应用更新，参见 [ApplicationExitInfo](https://developer.android.com/reference/android/app/ApplicationExitInfo#REASON_USER_REQUESTED)。单条退出记录无法确定系统开关关闭的原因。
- 文件日志位于 `/data/local/tmp/HyperDragShare/hyperdragshare.log`，目录仅允许 Root 使用。单进程写入超过 `4 MiB` 时轮转。导出使用系统文件选择器。日志中不保留当前轴值、触点坐标、长按文字、像素或完整分享 URI。

## 8. 文字分享

文字直接构造显式 Intent：

```text
action: ACTION_SEND
type: text/plain
component: 用户落点对应的 Activity
extra: EXTRA_TEXT
flags: FLAG_ACTIVITY_NEW_TASK
```

使用显式组件可以绕过二次系统选择器，直接进入拖拽菜单选中的目标。

## 9. 图片分享与“文件不存在”问题

当前从活动窗口的目标区域取得 Bitmap。接收应用无法直接读取模块进程的对象或私有路径。分享时使用可读取的内容 URI、正确的 MIME 类型和授权，详见 9.2 和 9.3。

旧版曾对照传送门 4.2.1 的矩形截图流程。对方直接将选区像素压缩为 PNG，保存时不会重新缩放。此记录用于解释像素和兼容性取舍。

旧模块产生“像素宽高相同，但右侧和下侧多出白边”的原因在 JPEG 转换阶段。ARGB Bitmap 的
`hasAlpha()` 表示它支持 alpha，并不表示边缘实际透明；旧实现因此新建了同宽高白底 Canvas，
再用会考虑 Bitmap density 的 `drawBitmap(bitmap, 0, 0, paint)` 重绘。源 Bitmap 与新画布
density 不一致时，内容会在固定尺寸画布内缩放，未覆盖的右、下区域露出白底。目标 Bitmap 的
宽高从未改变，所以文件分辨率仍与输入相同。当前链路直接压缩源像素，不再经过这次重绘。

图片菜单的第一项不走接收应用 Intent，而是调用 `LocalImageSaver`：Android 10 及以上通过
`MediaStore` 的 `RELATIVE_PATH=Pictures/HyperDragShare` 写入并在完成后清除 `IS_PENDING`；
更旧系统写入同名 Pictures 子目录并触发媒体扫描。文件名由本地时钟格式化为
`yyyyMMdd_HHmmss.png`，精度到秒；同一秒在旧系统上冲突时追加短序号避免覆盖。保存项直接在
工作线程把本次会话持有的原始 Bitmap 无损编码为 PNG，与传送门 4.2.1 的
`FileUtils.cacheBitmap()` 保存格式一致。PNG 也会保留图片原本存在的透明像素，但本问题中的
白边并不是透明边转换而来。宿主的 `cancelTask()` 只清空静态 Bitmap 引用而不回收对象，
会话和保存线程仍持有强引用，因此无需等待跨 UID 暂存 URI。

外部应用分享、图片剪贴板和跨 UID 暂存仍分为四步。

### 9.1 通过管道无损编码

图片暂存工作异步执行。`ImageStagingClient` 创建 `ParcelFileDescriptor` 管道，由独立编码线程
把源 Bitmap 直接写为 PNG，Provider 在另一端边读边落盘。`BitmapEncoder` 只会：

- 把 hardware Bitmap 复制为 `ARGB_8888`；
- 调用 `Bitmap.compress(PNG, 100, stream)` 写出源像素；
- 保持原宽高，不新建白底 Canvas，不按质量或边长降采样。

管道只通过 Binder 传递文件描述符，PNG 字节本身不进入 Bundle，因此不受旧 `700 KiB`
transaction 预算限制。Provider 对单个缓存文件设 `32 MiB` 上限。为兼容 APK 更新后尚未
重启的旧传送门进程，Provider 仍可接收旧的 JPEG byte-array RPC，并按 `.jpg` 暂存；新代码
不会再生成该格式。

### 9.2 跨 UID 暂存

将局部图片交给外部应用时，不能只提供模块缓存的私有文件路径。
`ImageStagingClient` 用 `ContentResolver.call()` 调用安装在模块 APK 中的
`ShareImageProvider`。Provider 在模块 UID 的 `cache/shared-images/` 中先写 UUID `.tmp`，
`fsync` 后原子重命名为 `.png`，返回：

```text
content://com.nirlvy.hyperdragshare.share/shared/<UUID>.png
```

升级前已生成的 `.jpg` URI 和更早的无后缀 JPEG URI 仍可按原 MIME 与文件名读取。

这个私有授权本身不足以让主流接收端读图。实机日志显示微信、QQ、淘宝、京东、拼多多在收到
`EXTRA_STREAM` 后**从不访问本模块的 Provider**（同一次会话里只有 `staged`、`getType` 和
`granted`，没有任何 `query` 或 `openFile`），随后各自弹出“资源不存在”；只有小米笔记这类系统
应用愿意直接打开任意第三方 authority。它们期望的是一个位于共享媒体集合中的真实文件，而不是
落在 `/data/user/0/<模块包名>/cache/` 下的能力 URI。

所以必须有一份共享媒体副本。但它是用户 `Pictures` 目录下的真实文件，只要存在就会被相册索引，
而且没有办法让它“存在但不可见”：

- `IS_PENDING=1` 和 `IS_TRASHED=1` 都能把行从相册列表里去掉，代价是同时挡住所有非所有者读取，
  接收端一样打不开；
- `.nomedia` 目录或以 `.` 开头的目录根本不会被索引，于是既没有 `content://media` URI，也没有
  接收端可读的路径；
- 换成 `Download`/`Documents` 也没用：MediaProvider 按 MIME 推导 `MEDIA_TYPE`，PNG 仍然是
  `MEDIA_TYPE_IMAGE`，相册查询 `MediaStore.Images` 时照样会返回这一行。

可控的只有“存在多久”和“到底要不要存在”，因此副本的创建被推迟到用户真的把图片交给别的应用的
那一刻：

- `stage_image` 只写私有缓存并返回私有能力 URI，不再顺手发布副本。预览、被取消的拖动、
  「保存到本地」和分词都不会在相册里留下任何东西。
- 落点确定后 `DragShareController.publishSharedCopy()` 才发一次 `publish_image` RPC，由
  Provider 在模块进程里插入 MediaStore 行并拷贝字节：

```text
Pictures/HyperDragShare/dragshare_<毫秒>.png
```

  插入时先置 `IS_PENDING=1`，用 `ContentResolver.openOutputStream()` 拷贝字节，完成后清除
  `IS_PENDING`；任何一步失败都会删除半成品行并返回空结果，本次落点继续用私有 URI，不会让整次
  分享失败。行由模块包名插入，因此模块可以无权限删除它，而任何持有 `READ_MEDIA_IMAGES` 的
  接收端都能读取。
- 「复制到剪贴板」同样会发布副本：剪贴板最终也是把图片交给另一个应用，兼容问题完全一样。
- 默认根本不发布：`shared_copy_location` 默认是 `1`（模块目录），`publish_image` 直接返回空
  Bundle 并记录 `shared copy skipped location=module`，落点用私有能力 URI。少数用户遇到接收方
  提示“资源不存在”时才把它改成 `0`（公共目录）。判断放在模块进程的 `publish_image` 里，而不是
  调用方：设置存在模块 UID 的 SharedPreferences 里，注入进程手上的 Bundle 可能是旧的，只有在
  这里读才既不会发布用户关掉的副本，也不会漏掉用户刚打开的。

`ShareLauncher.launch()` 因此拿到一对 URI：首选是刚发布的 MediaStore 副本，回退是私有
authority 的能力 URI。没有发布副本时（默认设置，或共享集合不可用）两者相同，一次性重试自动
退化为不重试。

清理有两条独立路径：

- MediaStore 副本按 10 分钟保留期清理。这 10 分钟是给接收端的读取期限而不是展示窗口：有些应用
  只在用户最终点“发送”时才去读 `EXTRA_STREAM`，那时文件必须还在。`SharedImagePublisher.sweep()`
  只按 `RELATIVE_PATH LIKE Pictures/HyperDragShare/%` + `dragshare_%` + `DATE_ADDED` 删除模块
  自己插入的行（`LIKE` 前缀同时覆盖旧版本用过的 `HyperDragShare/share/` 子目录），因此不会碰到
  用户相册里的其他图片（未提权的 MediaStore 查询本来也只能看到调用方自己的贡献）。
  发布成功时立刻用 `JobScheduler` 排一个 `SharedImageCleanupJob`（`setMinimumLatency` 为保留期
  再加 30 秒，`setOverrideDeadline` 再加 5 分钟），所以保留期是**上限**而不只是下限：分享完一张
  图就放下手机、再也不拖第二张时，副本同样会自己消失。`Handler` 做不到这件事——模块进程没有前台
  组件，随时会被回收；调度任务能活过进程死亡。任务只用一个 job id，后一次发布是重排同一个截止
  时间而不是堆积任务；`sweep()` 返回还没到期的行数，任务据此重新排期。HyperOS 的省电策略可以把
  任务推迟，但推迟期间用户也没在翻相册，而“下一次暂存”那条路径仍然存在，作为兜底。
- 私有缓存文件仍按最后修改时间超过 24 小时清理并撤销授权，让接收端有足够时间延迟读取。

媒体副本由 MediaProvider 提供，模块无法确认接收端何时读取完毕。`ShareOutcomeProbe` 只能确认目标进入前台。部分应用在界面关闭后才上传，需要保留延迟读取时间。

图片尚未暂存完成就松手时，会话保存待分享目标并提示“正在准备图片”；异步暂存完成后再启动
目标应用，而不会丢掉这次落点。这条延迟路径额外需要一个锚点窗口：HyperOS 只在模块仍有悬浮
窗附着时允许它启动 Activity，而落点发生时预览和菜单已经被移除，所以会话会在原位挂上一个
1×1 透明且 `FLAG_NOT_TOUCHABLE` 的窗口（`drag-share-pending`）顶住这次启动，并在启动完成、
暂存失败或 8 秒超时后立即移除。超时会提示“图片准备失败”。锚点单独管理，手势视图退出时暂时保留。

### 9.3 同时满足不同接收端

图片 Intent 同时设置：

```text
ACTION_SEND
type = image/png
data = content URI
EXTRA_STREAM = content URI
EXTRA_TITLE = drag-share.png
ClipData = content URI
FLAG_GRANT_READ_URI_PERMISSION
FLAG_ACTIVITY_NEW_TASK
显式目标 ComponentName
```

其中的 content URI 首选落点时发布的 MediaStore 副本，只有它不可用时才是模块私有 authority 的
能力 URI。

此外，当且仅当分享的是模块自己的 authority（`ImageStagingClient.isOwnAuthority()`）时，
Provider 才以文件所有者身份对目标包调用一次 `grantUriPermission()`；MediaStore URI 不属于本
模块，对它调用 grant 会被 AMS 的 `checkGrantUriPermission` 拒绝并抛 `SecurityException`，因此
这条路径只保留 Intent 上的 `FLAG_GRANT_READ_URI_PERMISSION`。启动失败后的 `revokeUriPermission`
同样只对模块自己的 authority 生效。同时设置 data、stream、ClipData、flag 和显式 grant 看似
重复，但 QQ、系统分享代理及其他应用读取 URI 的入口并不一致，这组组合是实机兼容所需。

首选 URI 启动失败时（例如某些 ROM 拒绝把媒体 URI 交给目标进程），`ShareLauncher` 会自动用私有
能力 URI 重试一次，并只在最后一次尝试上显示失败 Toast，避免同一次落点弹两条提示。

Provider 还实现了 `getType()` 和 `query()`，为新 URI 返回 PNG MIME、显示文件名和大小，
满足会在打开文件前先探测元数据的接收端；旧 JPEG URI 仍返回 JPEG 元数据。

分享诊断写入统一的 `DragShareLog` 文件，因此设置页导出的日志包含 `prepare`、脱敏后的
Intent URI 摘要（含 `source=mediastore|module`）、授权结果、`startActivity returned`，以及
Provider 收到的 `query`、`getType`、`open` 或对应失败异常。这一行刻意不写“succeeded”：
`startActivity()` 只会报告参数错误，后台启动被否决和接收端拒读该 URI 在这里都是静默的，日志
不能声称超过“调用已返回”的事实。

前台状态由 `ShareOutcomeProbe` 复核：仅在调试等级、启动约 1.2 秒后用一次 root
`dumpsys activity activities` 读取 `topResumedActivity`，输出
`share outcome expected=… source=… foreground=yes|no|unknown resumed=…`。探测走单线程守护
executor 并带 `pending` 标志，因此不会因连续分享而堆叠；没有 root 时结论是 `unknown`，不影响
分享本身。

只有开启 Debug 时才记录启动、授权和文件打开结果。能力 URI 的 UUID 文件名不会写入日志。

### 9.4 授权兼容与安全边界

早期实现曾在 `openFile()` 内额外执行 `checkUriPermission()`。部分 HyperOS 分享组件或目标
应用会先由被授权 Activity 接收，再交给另一个 UID/进程处理，并在二次转发中丢失 Intent
grant。URI 和文件实际存在，但 Provider 因调用 UID 不匹配拒绝读取，于是 QQ 显示“图片不
存在”，其他应用出现 `java.lang...` 读取异常。

最终方案仍向选中包提供标准 URI grant，但 `openFile()` 不再做第二次权限检查。安全边界
改为能力 URI：UUIDv4 是 128 位标识，其中约 122 位为随机信息，未持有完整 URI 的调用者
无法现实地枚举文件名；路径不提供目录列表；旧文件按 24 小时阈值机会清理。创建、授权和撤销
的 Provider RPC 仍通过调用 UID 校验，只允许模块自身或传送门。

这个取舍意味着：任何拿到完整 URI 的进程都可在文件被清理前读取图片。这正是兼容二次转发
所需的 bearer-capability 语义。不要重新加入严格的 `checkUriPermission()`，除非同时解决
跨 UID 转发并用独立 UID 接收器验证 QQ 等真实链路。

## 10. 会话结束与资源清理

- 收到 Root ACTION_UP 时先核对手指是否移出起拖容差，移动过程中是否已有高亮目标，抬手位置是否仍然命中同一个目标。命中才执行。抬手只做命中复核，不能替用户打开菜单或选中另一个目标。
- 落点确定后停止边缘滚动，尽量在预览或菜单仍附着时请求启动目标，降低部分系统拦截后台启动的概率。图片尚未准备好时按 9.2 延迟处理。普通预览约 160 ms 淡出，现代预览约 220 ms 淡出。
- ACTION_CANCEL、换指或丢帧不得转换为 UP。新会话、窗口创建失败和服务销毁均清理旧预览。中断、延迟回调和新手势要按手势号和来源处理，不能释放另一轮手势的图片或标记。
- 启动失败会撤销对应授权并提示。保存图片由工作线程写 PNG 到 Pictures。复制文字直接写剪贴板，复制图片等暂存完成后写入 ClipData。暂存与公共副本按各自规则清理。

## 11. 无障碍内容获取

### 11.1 生命周期与窗口

`DragShareAccessibilityService` 在连接时注册本地设置观察者和屏幕广播。锁屏或熄屏停止输入、取消识别、清理窗口并释放线程。解锁后按当前状态重建。部分系统先发送亮屏通知却没有发送 USER_PRESENT，后续窗口变化会再次核对锁定状态。解绑和销毁都清理观察者和运行时，重复调用安全。

XML 只订阅 `TYPE_WINDOW_STATE_CHANGED`、`TYPE_WINDOWS_CHANGED` 和 `TYPE_VIEW_SCROLLED`。事件回调只更新窗口变化序号、判断移除和焦点、核对运行条件。回调内不读取节点树、识别文字或截图。

- 内容锁定前的滚动或窗口变化会使旧结果失效。锁定后，同应用菜单不替换原图文。记录到原窗口编号时，原窗口移除立即取消。缺失编号时无法仅靠窗口移除判定同包切页。
- [窗口状态事件](https://developer.android.com/reference/android/view/accessibility/AccessibilityEvent#TYPE_WINDOW_STATE_CHANGED)可能只报告一个窗格。异包通知到达时只核对[可交互窗口](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#getWindows())的元数据，不重新取图。已按编号确认的原应用临时菜单只有在原窗口仍有焦点时才能占用活动状态。
- 预览和传送门浮层必须用本次通知的编号和窗口类型对应。焦点临时移到这些窗口时，原窗口仍须处于活动状态。传送门通知和系统浮层编号明确相符时，也允许该层同时取得焦点和活动状态，须确认它是同屏上层且下方只有原应用一个应用窗口。另一层被动引导卡的通知不能替换已确认的聚焦主卡。
- 只有预览通知或传送门编号不匹配时，若唯一聚焦的系统窗口标题精确匹配 4.2.1 的主卡、原应用仍活动，保留拖动。系统未提供该标题时不能用此项判断。未知聚焦窗口、其他活动应用、原窗口移除、锁屏及不可读窗口列表都取消。
- 保留异包通知后，在焦点变化和高亮松手交付前再次复核。取消也会使已排队的松手操作失效。只有连续的已验证传送门浮层通知允许此前已观察到的同次回调完成交付，滚动或其他页面变化仍会拒绝迟到结果。局部取样不使用这项例外。
- `onInterrupt` 表示中断无障碍反馈。尚未出窗的工作取消，已出窗的会话仍由真实输入或明确的取消事件结束。

### 11.2 目标与图片

长按取样只查询 `rootInActiveWindow`。先拦截模块自身、黑名单和禁用应用，再按当前手指坐标识别。候选来源必须与根节点包名一致。遍历最多 4000 个节点、64 层或约 120 ms。忽略不可见节点和密码内容，按设置跳过输入框、滑块、评分控件等区域。命中受保护内容时直接放弃。桌面与输入法按系统当前选择动态判断。

图片通过系统无障碍截图接口取样，按节点边界向内裁切，仅复制目标区域为软件 Bitmap，及时关闭系统缓冲区。受保护窗口、映射失败、手势过期或提前松手时放弃。不会改用整屏分享或 Root 再次截图。预览使用绑定服务的 Context 和不可触摸的无障碍悬浮窗口，不需要普通悬浮窗授权。

### 11.3 系统开关关闭

系统开关、服务连接、触摸输入分别观测。应用不调用 `disableSelf()`，不持有 `WRITE_SECURE_SETTINGS`，也不使用 Root 修改无障碍授权。开关关闭时需要用户重新开启。连接中断、锁屏暂停输入或开关关闭是三项可以独立观察的状态。

[Android 15 系统实现](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/services/accessibility/java/com/android/server/accessibility/AccessibilityManagerService.java#L763-L789)在处理强行停止时会从已启用列表中移除相关服务。厂商的任务清理方式可能不同。只有用户反馈开关关闭，尚无可确认此次原因的设备记录。[小米自启动](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1624)和省电限制值得检查，调整后仍需手动恢复关闭的开关。


## 12. 构建与验证

在工程根目录执行以下命令。当前本地使用 JDK 21，编译目标为 JVM 17。

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease
```

APK 输出：

```text
app/build/outputs/apk/debug/app-debug.apk
```

现代打包的三个文件必须真的进入 APK，所以 `packagingOptions.resources.excludes` 只能排除具体的
噪声条目，不能再用 `META-INF/**`：

```powershell
$apk=[IO.Compression.ZipFile]::OpenRead('app\build\outputs\apk\debug\app-debug.apk')
$apk.Entries | Where-Object { $_.FullName -like 'META-INF/xposed/*' } | Select-Object FullName
$apk.Dispose()
```

`assembleRelease` 的 R8 会混淆入口类名，`-adaptresourcefilecontents META-INF/xposed/java_init.list`
负责把 `java_init.list` 的内容同步成混淆后的名字，因此发布前要跑一次 release 并确认该文件里写的是
混淆后的入口类（当前为一个短名），而不是空文件或被删掉。

默认测试合计 494 项，其中 49 项为普通 JVM 用例，445 项由 Robolectric 在 API 35 下运行。额外验证时使用相同的应用源码，在独立目录将 Android 用例改到 API 33、34 各运行一次。两组结果均检查失败、错误和跳过数量。`ScanSheetTest` 调用 `verifyHoldLogPreferences` 在 320 dp 宽、1.5 倍字号的合成窗口中验证展开、导出回调、清空和收起，`HoldLogTest` 另验文件写入和清空后的回调隔离。`verifyShelfDrop` 向 Compose 拖放目标发送模拟事件并验证取消、自投拒绝与单次提交。`verifyWordSheet` 在浅色、深色、窄屏和横屏模拟窗口中实际触发选词、拆字、回调和滚动。API 33 和 34 的 Robolectric 原生渲染器不接受 Miuix 的 `layout(color)`，这两个模拟环境用列布局测试排查控件，用 Miuix 的普通圆角测试底部面板。API 35 使用默认背景。正式应用不含测试用的渲染分支。模拟框架无法替代 HyperOS 真机、实际 Root 设备或已注入的传送门。

| 重点 | 测试入口 |
| --- | --- |
| 唯一手势、预取时序与升级设置 | `DragModeTest`、`HoldDragTest`、`LongPressGestureDetectorTest`、`HoldDragSettingsTest` |
| 传送门识别图片、请求校验和编码时序 | `PortalImageBridgeTest`、`PortalTransferTest`、`PendingImageDropTest` |
| 图片文件名、原生菜单、跟手与真实松手 | `HoldMediaRegionTest`、`HoldDragServiceTest`、`DragPreviewSessionTest`、`EdgeGestureTest` |
| 系统开关、解绑、磁贴和输入清理 | `AccessibilityHealthTest`、`DragShareTileServiceTest`、`ActivationChecksTest`、`EvdevTouchParserTest` |
| 重复浮卡和手动重启 | `PortalHostFloatWindowSuppressionTest`、`PortalRestartTest` |
| 半屏识图、扫码与图标 | `ScanSheetTest`、`ImageRecognitionTest`、`LocalScannerTest`、`ActionIconTest`、`FilenameScanTest`、`FileScanPickerTest` |

[正式发布工作流](../.github/workflows/release.yml) 在主线推送后构建，独立签名并核对正式包名、证书、对齐、模块入口和作用域。Release 只附一个签名 APK。

### 12.1 真机复测

按[任务台账](tasks.md)中的 HD-37、HD-34、HD-31、HD-28、HD-24、HD-11 和 HD-20 复测。先观察首页三项状态。用不同长按时长分别按住普通文字和带文件名的图片，移动跨过中央、移出菜单再进入，分别尝试在目标内外松手。再验证原窗口关闭、系统浮层、熄屏和解锁。录屏没有窗口事件时，只记录可见现象。

需要排查时短暂开启 Debug，优先查看首页最近一次长按与上次进程退出。核对时间、结果类别、服务开关、连接和输入状态即可，无须提交原文、原图、触点或完整日志。重新关闭 Debug 后检查诊断项隐藏，额外采集停止。

## 13. 已知限制

- 同一次触摸的全局跟手需要本应用 Root 和无障碍服务。系统开关关闭后需用户重新开启。
- 默认旁路读取保留原页面触摸，页面可能滚动或弹出原生菜单。阻止背景滑动的可用性取决于 ROM。
- 流光样式使用 Canvas 重建 `glow_effect.coz` 的视觉层，素材本身属于参考 APK，未复制进模块；
- 环形样式的纵向跨度以 `300 dp`、项目半径以 `112 dp`、项目尺寸以 `68 dp` 做屏幕自适应；
  屏幕内横向深度仅约跨度的一半。MCP 资源表在当前 JADX 会话不可导出，因此没有复制 Oplus 私有 drawable。
  不同屏幕密度下的光带高度和托盘间距按 dp 动态计算。
- MCP 参考中的整屏倾斜/SurfaceControl 动画暂未实现；光效、托盘分段展开、预览进入和项目
  距离缩放已保留。
- 当前按第一个有效 MT slot 跟踪，不保证复杂多指切换体验。
- 内置保存、外部分享和图片剪贴板都使用原尺寸 PNG；跨 UID 缓存的单文件上限为 `32 MiB`，
  超限时会失败，不会静默改成 JPEG 或降采样。
- 可选的传送门取图和去重适配 4.2.1，要求 libxposed API 102 和匹配的作用域。宿主私有接口变化、浮卡已出现或本次未取得内容时，原浮卡可能显示。
- Provider 的能力 URI 优先兼容分享中继；完整 URI 在缓存清理前应被视为可读取凭证。
- 少数设备上接收方会把私有能力 URI 报成“资源不存在”，原因未查明；这些用户需要把“图片存放位置”
  改成公共目录。开启后，真正把图片交给别的应用（分享或复制到剪贴板）时会在共享媒体集合
  `Pictures/HyperDragShare` 中出现一份副本，相册在它存在期间可以看到；它由模块插入，最长
  10 分钟后由调度任务删除（不必等下一次暂存）。模块无法识别“接收端已经读完”，所以这个窗口不能
  靠检测分享成功来提前结束。默认设置、预览、被取消的拖动和本地操作都不会创建副本。共享媒体集合的可读性和相册可见性是同一件事，
  所以无法在保留期内把它藏起来（见 §9.2）。若设备没有可写的外部媒体集合，分享会退回私有
  authority，此时仍可能被只接受共享文件的接收端拒绝。
