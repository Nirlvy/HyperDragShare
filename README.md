# HyperDragShare

HyperDragShare 是一个 Android LSPosed 模块，为 HyperOS 传送门的文字和图片长按提供同一手势内的跟手预览与分享菜单。

## 功能

- 使用 Root evdev 输入，长按识别后再拖动才显示小窗，松手即可结束。
- 支持文字分享、图片分享、保存图片到本地和文本分词。
- 提供简洁、现代、流光和环形四种分享菜单，以及深浅色外观、目标排序和隐藏设置。
- 可选无障碍内容获取模式；该模式仍需要 Root 输入，且不会扩大 LSPosed 作用域。
- 支持可关闭的系统日志或 root 保护的诊断文件导出；调试模式会记录输入节点与运行环境信息。

## 减少误触

从 1.7.49 起，长按文字或图片后继续移动 **24 dp** 才会弹出小窗。按住不动或轻微晃动后松手，模块不会弹窗、锁住背景或执行分享。升级时保留已有的内容来源和菜单设置。

在首页「分享内容」中调整「小窗触发方式」和「小窗触发距离」。

| 方式 | 适用场景 |
| --- | --- |
| 长按后拖动（默认） | 长按后向任意方向拖动，距离可调 12–64 dp |
| 朝菜单方向拖动 | 经常选字或拖动列表时使用。简洁和现代按菜单位置判断，流光向下，环形与近手方向向左或向右 |
| 长按立即显示 | 保留原有的即时预览习惯 |

无障碍模式默认避开能识别的输入框和滑块。需要拖动输入框中的文字时，可关闭「避开输入框和滑块」。密码区域始终排除。

## 要求

- Android 13 或更高版本。
- 已安装并启用 LSPosed；模块作用域仅选择 `com.miui.contentextension`。
- Root 权限用于读取 Linux evdev，从而可靠地跟随同一次拖拽。
- 已验证传送门版本：`4.2.1`。

## 安装

1. 从 [Releases](https://github.com/Leaf-lsgtky/HyperDragShare/releases) 下载 APK 并安装。
2. 在 LSPosed 中启用 HyperDragShare，作用域只勾选传送门。
3. 重新启动传送门作用域进程后，打开 HyperDragShare 完成设置。

不要将 `com.miui.contentcatcher` 加入 LSPosed 作用域，也不要强行停止它。

## 构建

项目使用 Java/Kotlin 17。Windows 下执行：

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 发布

向 GitHub 推送形如 `v1.7.12` 的 tag 后，GitHub Actions 会执行测试、Lint，并通过 R8 构建已签名的 Release APK，随后自动创建对应的 GitHub Release 与 APK 附件。

## 许可证

HyperDragShare 以 [GNU General Public License v3.0](LICENSE)（`GPL-3.0-only`）发布。第三方组件的许可详见应用内“开放源代码许可”页面和 `app/src/main/cpp/NOTICE`。

## 说明

实现边界、输入源仲裁和兼容性约束记录在 [docs/IMPLEMENTATION.md](docs/IMPLEMENTATION.md)。
