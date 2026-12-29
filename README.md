# HyperDragShare

按住文字、图片或视频画面 3 秒。小窗出现后，保持同一根手指按住，拖到目标上松手。

[下载正式版](https://github.com/Nirlvy/HyperDragShare/releases/latest) · [1.9.12 更新说明](docs/releases/v1.9.12.md) · [实现与测试](docs/IMPLEMENTATION.md)

## 安装与升级

- **已安装 1.9.10 或 1.9.11 正式版**　直接安装 1.9.12 即可。包名、证书和暂存区不变。旧手势统一改为长按 3 秒，应用规则中的“仅边缘触发”和“拖动后显示”恢复跟随全局。禁用、仅文字、仅图片、黑名单、排序和固定项保留。
- **从 1.9.9 或更早的测试版迁移**　1.9.10 起正式包名为 `com.nirlvy.hyperdragshare`，使用独立签名。它能与旧测试包共存。请先保留旧暂存区里需要的内容，停用旧无障碍服务和旧模块，再配置新版。设置、授权和暂存区不能跨包继承。

需要 Android 13 或更高版本。**无障碍服务**负责读取按住的文字或图片区域，**Root** 负责跟踪同一次按下、移动和松手。Android 允许无障碍服务[监听触摸来源](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#onMotionEvent(android.view.MotionEvent))，但会占用该来源的事件。[触摸交互控制器](https://developer.android.com/reference/android/accessibilityservice/TouchInteractionController)把手势交还原应用后，会停止接收本次触摸。因此当前的全局跟手拖动仍需把 Root 授给 HyperDragShare。

## 第一次拖动

1. 打开 HyperDragShare，允许本应用使用 Root。在首页点“开启无障碍服务”，到系统设置中手动开启 **HyperDragShare · Nirlvy**。回到首页轻点一下，确认检测项依次显示“已开启”“已连接”“已收到触摸”。
2. 打开其他应用，先试一段普通正文。单指按住 3 秒，原应用先弹出选区或菜单时继续按住。看到小窗后向首页提示的方向拖动，默认朝屏幕底边。
3. 看到目标高亮后松手。想取消时，把手指移到目标以外再松开。移回屏幕中央可以收起菜单，手指仍按着时小窗会继续跟随，可以再拖过去。

为保留原内容，应用会在按稳约 0.25 秒后尝试读取当前窗口的目标。只有图像边界明确时才截取局部，视频只取一帧。稳定按住至少 2.5 秒并已取得内容时可以开始移动，仍须满 3 秒才出现小窗。小窗出现后直接松手不会发送。提前松手、换指、切换应用、原窗口关闭或锁屏都会取消。

**小米传送门为可选功能。** 只想拖动分享无需安装 LSPosed。若经常遇到传送门重复浮卡，可使用支持 libxposed API 102 的框架，作用域只选 `com.miui.contentextension`。新版模块无需向传送门授予 Root。更新后若旧代码还在运行，可在首页手动重启传送门。模块只在已取得本次内容后尝试拦下尚未显示的重复浮卡，其他应用自带的长按菜单仍可能出现。适配基线为传送门 4.2.1。请勿勾选或强行停止 `com.miui.contentcatcher`。

## 分享、识图和暂存

文字可以复制或分词，图片可以复制、保存或选择 **识图扫码**。常用应用按可用宽度排列，默认最多 4 个。更多操作和接收应用在 **更多** 里，放上去松手后可以按名称或包名搜索。

- **识图扫码** 在本机查找二维码和文字。只命中一种时直接显示结果，两种都有时点标签切换。半屏面板里可以编辑、复制或分享，点空白处或下滑即可收起。网址需要自己点开。打开文字推荐后，识别出的电话号码、地址或日程可以直接选择相关操作。
- **暂存** 在“更多”里选择“存入暂存区”。可在“设置 → 暂存区”重新分享、识图、置顶或删除。未置顶的内容保留 7 天。关闭精简菜单时可直接拖到暂存入口。
- **顺序与固定** 分别管理文字和图片菜单。长按拖动排序，轻点可固定、改名或换图标。最多固定 6 个，放不下时靠近菜单末端继续滚动。名称和图标在两种菜单中通用。
- **显示哪些入口** 可隐藏工具或应用。升级前只隐藏了扫码或提取文字时，仍只运行原先开启的识别项。需要两项一起开启时，关闭再开启“识图扫码”。关闭整个入口也会停用无障碍手势的自动区域识字。
- **自定义文字动作** 可以按关键词匹配搜索网站。内置推荐在本机判断链接、地址和日程等。自定义动作优先，合计最多显示两项。选中后才交给其他应用。最近使用仅保存应用入口，关闭最近使用或精简菜单时清空。

## 少打扰和故障排查

- 在首页或控制中心的“拖动分享”磁贴暂停 15 分钟，到点恢复，也可提前恢复。系统开关关闭或服务未连接时，点按磁贴会打开无障碍设置，原暂停时间保持不变。
- “设置 → 按应用设置”可禁用某个应用，或只分享它的文字、图片。需要完全跳过的应用请加入“跳过的应用”。桌面和输入法始终跳过。
- “设置 → 高级设置”可调整近期应用、推荐操作、手势反馈、识别和菜单滚动。图片默认保存在模块私有目录。接收方读不到时可以改用公共副本，副本会出现在相册里，最长保留 10 分钟。
- **无障碍开关已关闭**　从首页进入系统设置重新开启。频繁发生时，点“检查后台限制”，查看本应用的自启动和省电限制。尽量避免强行停止应用。[Android 15 的系统代码](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/services/accessibility/java/com/android/server/accessibility/AccessibilityManagerService.java#L763-L789)会在处理强停时移除对应服务。[小米自启动设置](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1624)只影响应用启动，无法替你恢复关闭的无障碍开关。
- **开关已开启，服务未连接**　解锁后稍等。如果一直显示“未连接”，在系统设置中关闭该服务再开启。
- **已连接，但拖动没有反应**　先确认未暂停、当前应用允许分享、Root 已授权。轻触屏幕，检查“Root 输入”能否变成“已收到触摸”。若只有某张图无法拖动，可能是窗口受保护、缺少明确边界，或原页面在取样前已变化。
- **需要排查时**　在“设置 → 调试”打开 Debug。重试后查看首页“最近一次长按”和“上次进程退出”。退出时间可以与故障时间对照，单条退出记录无法证明开关为何关闭。Debug 默认关闭，关闭后停止额外采集和写入，清除最近一次长按结果。

本分支基于[上游 v1.9.3](https://github.com/Leaf-tk/HyperDragShare/releases/tag/v1.9.3) 的 Kotlin 代码。

## 构建

构建环境使用 JDK 21，Java 和 Kotlin 编译目标为 17。安装 SDK 平台 `platforms;android-37.0`、Build Tools 35.0.0、NDK 26.1.10909125 和 CMake 3.22.1。Windows 本地验证命令如下。

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease
```

本地调试产物位于 `app/build/outputs/apk/debug/`。未配置本地签名时，`assembleRelease` 生成未签名产物，仅用于构建检查。

## 发布

每次更新递增版本名和版本码，在开发分支验证后合入 `main`。[Release 工作流](.github/workflows/release.yml) 自动运行测试、Lint 和构建，随后独立签名并检查证书指纹、包名、对齐、R8 入口和作用域。通过后以 APK 的版本名创建标签和正式 Release，只上传一个已签名 APK。已发布的版本不能被另一提交覆盖。

使用本仓库的四项 Actions Secrets 管理签名，分别为 `SIGNING_KEYSTORE_BASE64`、`SIGNING_KEYSTORE_PASSWORD`、`SIGNING_KEY_ALIAS` 和 `SIGNING_KEY_PASSWORD`。正式证书的 SHA-256 为 `92a1c4dfa9cc4b0ac7ad88c14670a0c7949ab0b2435a505f6ec7f295d6209b7e`。

## 许可证

HyperDragShare 以 [GNU General Public License v3.0](LICENSE)（`GPL-3.0-only`）发布。第三方组件的许可详见应用内“开放源代码许可”页面和 `app/src/main/cpp/NOTICE`。

## 说明

实现边界、输入源仲裁和兼容性约束记录在 [docs/IMPLEMENTATION.md](docs/IMPLEMENTATION.md)。
