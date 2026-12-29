# 1.9.13 长按、视频避让与掉线排查

**本次决定**　按住图文 2 秒，看到预览后继续移动；只有移动时目标已亮起、松手仍在同一目标内才执行。播放器内优先保留长按倍速。排查记录回答两个问题，手指松开前后发生了什么，以及系统开关、服务和输入各自处于什么状态。

## 两份独立评审

基线为 [1.9.12](https://github.com/Nirlvy/HyperDragShare/tree/57a1eb47a281e367349a12a9c9e7d4370d12abdb)。两方在提交各自判断之前没有交换结论。子代理只读完整仓库，AGY（Gemini 4 Neon High）独立阅读了 15 份标注行号的公开 Kotlin 源码摘选。两方从代码审阅界面和流程，未使用私人截图或操作手机。下列优先级按核实程度整理。

| 观察 | 独立来源和基线 | 判断与处置 |
| --- | --- | --- |
| 抬手可能沿用上一帧坐标 | 子代理 · [原始输入处理](https://github.com/Nirlvy/HyperDragShare/blob/57a1eb47a281e367349a12a9c9e7d4370d12abdb/app/src/main/kotlin/com/leaf/hyperdragshare/codex/EvdevTouchParser.kt#L120-L136) | 已由合成输入复现。保留最后一轴或两轴的变化，抬手不补发能打开菜单的移动。 |
| 后一张图会受前一张暂存回调干扰 | 子代理 · [暂存回调](https://github.com/Nirlvy/HyperDragShare/blob/57a1eb47a281e367349a12a9c9e7d4370d12abdb/app/src/main/kotlin/com/leaf/hyperdragshare/codex/DragShareController.kt#L684-L712) | 新预览接管后，旧回调和超时失效。提前失败不再等 8 秒，本地保存仍用原位图。 |
| 已显示小窗，松手结果仍未知 | 子代理 · [指针事件](https://github.com/Nirlvy/HyperDragShare/blob/57a1eb47a281e367349a12a9c9e7d4370d12abdb/app/src/main/kotlin/com/leaf/hyperdragshare/codex/AccessibilityContentCaptureSource.kt#L83-L92)，AGY · [结果覆盖](https://github.com/Nirlvy/HyperDragShare/blob/57a1eb47a281e367349a12a9c9e7d4370d12abdb/app/src/main/kotlin/com/leaf/hyperdragshare/codex/HoldDiagnostics.kt#L51-L67) | 记录挂载、准备完成、移动、菜单、高亮、松手复核及动作。保留已知失败原因。区分请求打开、操作失败和已复制。 |
| 无障碍已连，输入重试耗尽 | 两方 · [重试逻辑](https://github.com/Nirlvy/HyperDragShare/blob/57a1eb47a281e367349a12a9c9e7d4370d12abdb/app/src/main/kotlin/com/leaf/hyperdragshare/codex/DragShareAccessibilityService.kt#L27-L68) | 自动尝试三次后仍不可用，可点击一次重新连接输入。服务开关关闭时仅引导系统设置。 |
| 取样依赖 750 ms 时限及窗口变化 | AGY · [起手内容](https://github.com/Nirlvy/HyperDragShare/blob/57a1eb47a281e367349a12a9c9e7d4370d12abdb/app/src/main/kotlin/com/leaf/hyperdragshare/codex/HoldOrigin.kt) | 动态页面有失败风险。保留原图文的时限，避免把后来出现的菜单当作用户按住的内容。先核对失败记录，不扩大截图范围。 |
| 小窗出现前已经拖到边缘 | AGY · [高亮与松手](https://github.com/Nirlvy/HyperDragShare/blob/57a1eb47a281e367349a12a9c9e7d4370d12abdb/app/src/main/kotlin/com/leaf/hyperdragshare/codex/DragShareController.kt#L1225-L1282) | 保留出窗后的移动与同目标复核，避免用户刚看到小窗就误发。首页提示高亮和取消方式，记录移动不足。 |
| 窄屏、低透明度、长菜单、主线程加载 | 两方 · [菜单处理](https://github.com/Nirlvy/HyperDragShare/blob/57a1eb47a281e367349a12a9c9e7d4370d12abdb/app/src/main/kotlin/com/leaf/hyperdragshare/codex/DragShareController.kt#L1285-L1342) | 提示随内容开关和方向变化。仍需测试大字号下的目标可见性、系统栏附近滚动、冷启动加载和分屏焦点。不据此认定用户手机的故障原因。 |

## 对照已有做法

检查了下列开源仓库的源码归档，链接固定到本次审阅的提交。没有安装第三方应用或复制其实现。对厂商产品仅比较公开交互。

| 参照 | 观察及取舍 |
| --- | --- |
| [vivo 原子岛拖放直达演示](https://bbs.vivo.com.cn/newbbs/thread/37935961) | 长按内容、拖到服务、松手。沿用一个起手动作和清晰落点，具体方向以当前菜单为准。 |
| [小米全局拖拽](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1594) · [Android 跨窗口拖放](https://developer.android.com/develop/ui/views/touch-and-input/drag-drop/multi-window) | 标准路径需要来源应用发起拖动。无法假定任意聊天页都已适配。目前仍由本应用使用 Root 跟踪同一次触摸。 |
| [MMGG 导出](https://github.com/chenran0408/MMGG/blob/ab294590a4759547391c82924505b1688a4a55db/app/src/main/java/com/leaf/hyperdragshare/codex/DiagnosticBundleExporter.java#L136-L163) · [手势记录](https://github.com/chenran0408/MMGG/blob/ab294590a4759547391c82924505b1688a4a55db/app/src/main/java/com/leaf/hyperdragshare/codex/GestureTraceRecorder.java#L23-L85) | 把手势摘要与详细日志分开。本版摘要仅接受固定事件及计时，不收原文、图像、包名、坐标或 URI。 |
| [TaplusEnhance 松手判断](https://github.com/peacegm365/TaplusEnhance/blob/152b6f585b8d1c15c11328b53064d9e7224325cb/app/src/main/java/com/taplus/enhance/hooks/LongPressDrag.kt#L61-L96) | 分开判断是否拖出、是否选中和能否执行，便于区分取消与交付失败。 |
| [GKD 开关观察](https://github.com/gkd-kit/gkd/blob/301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/diagnostics/AccessibilitySettingsRecorder.kt#L19-L98) | Debug 开启期间订阅开关变化，只保留本应用的匹配结果。未运行期间无法监测，也没有写系统设置。 |
| [BigBang NovaText 悬浮球](https://github.com/CashewTeam/BigBang_NovaText/blob/76d4278a2b6c193572cbe0725182efdf6857dd66/app/src/main/kotlin/com/smartisanos/textboom/service/FloatingBallService.kt#L213-L286) | 拖球到内容再释放需要一个常驻入口。当前保留直接按住内容，省去寻找悬浮球的步骤。 |
| [HyperDragShare 上游手势](https://github.com/Leaf-tk/HyperDragShare/blob/1a042132194643d470fa58163abf7504c8963f88/app/src/main/java/com/leaf/hyperdragshare/codex/LongPressGestureDetector.java#L84-L122) | 同一手势的移动和松手由同一状态机处理，不让其他输入来源代替它作出交付决定。 |

## 与 AGY 讨论后保留的边界

- **播放器**　不以全局音频活动推断播放，避免静音漏判或背景音乐影响图文。按中明确播放器时在截图前结束。暂停画面沿用同一规则。没有播放器标识的自绘控件可能漏判，覆盖在播放器上的评论可能一起被跳过。
- **落点**　讨论过允许预览前的移动直接选目标。未采用，用户尚未看到接收方。最后半秒可提前起拖，但出窗后要继续移动。原页面先弹菜单时仍使用最初取到的内容。
- **排查**　AGY 最终文字复核未发现明确的阻断问题，提醒窄屏展开和重叠评论。排查卡片将操作放在列表之前，展开后仍可直接导出。窄屏测试不调用真实导出选择器，文件写入另行验证。日志不会把进程启动时尚未连接记成解绑。收到系统开关关闭事件，只能证明读到了关闭状态。
- **仍需实机**　在相同聊天页拖过中央、离开菜单再进入、移出高亮后松手。另测连续两张图片、分屏切换、锁屏解锁、视频倍速、暂停画面及评论区。复现掉线后先导出排查记录，再恢复授权。
