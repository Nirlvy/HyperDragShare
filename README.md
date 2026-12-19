# HyperDragShare

HyperDragShare 是一个 Android LSPosed 模块，为 HyperOS 传送门的文字和图片长按提供同一手势内的跟手预览与分享菜单。

## 1.9.5 分支使用说明

本分支以 [上游 v1.9.3](https://github.com/Leaf-tk/HyperDragShare/releases/tag/v1.9.3) 的 Kotlin 代码为基础。
新安装默认使用“仅边缘触发”。长按后朝菜单边缘拖动至少 16 dp，在边缘 44 dp 范围内停留 90 毫秒，出现小窗后移回屏幕中央可取消。升级会保留已保存的模式。

- “设置 → 小窗与拖动 → 按应用设置”可单独禁用、仅文字、仅图片、仅边缘或改用普通拖动。游戏可按系统分类批量禁用。
- 传送门模式配置单独规则后会检查前台应用。分屏时前台与实际触点可能不同，无法确认来源时退回边缘触发。需要严格排除的应用请同时使用系统黑名单。
- 在控制中心编辑快捷开关，添加“拖动分享”即可暂停 15 分钟，再点恢复。小窗触感可在设置里关闭。

- 在“设置 → 小窗与拖动”里可调触发距离（12–64 dp），也可选“朝菜单方向拖动”或“长按即显示”。
- 编辑文档或远程操作时，可以在主页暂停 15 分钟。到点自动恢复，也可提前点“立即恢复拖动分享”。
- 无障碍模式默认跳过输入框、滑块和评分控件。这项保护可关闭，密码框始终跳过。传送门模式仍使用系统的应用黑名单。

## 功能

- 使用 Root evdev 输入，在传送门识别长按后继续跟随当前手指。
- 支持文字分享、图片分享、保存图片到本地和文本分词。
- 提供简洁、流光、环形和现代四种可配置的分享菜单，以及深浅色外观、目标排序和隐藏设置。
- 可选无障碍内容获取模式；该模式仍需要 Root 输入，且不会扩大 LSPosed 作用域。
- 支持可关闭的系统日志或 root 保护的诊断文件导出；调试模式会记录输入节点与运行环境信息。

## 要求

- Android 13 或更高版本。
- 传送门模式需要支持 libxposed API 102 的 LSPosed，模块作用域仅选择 `com.miui.contentextension`。
- Root 权限用于读取 Linux evdev，从而可靠地跟随同一次拖拽。
- 已验证传送门版本：`4.2.1`。

## 安装

1. 安装本分支构建的 APK。覆盖安装需要包名和签名均与已装版本一致，版本码也不能更低。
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

向 GitHub 推送形如 `v1.9.5` 的 tag 后，GitHub Actions 会执行测试、Lint，并通过 R8 构建已签名的 Release APK，随后自动创建对应的 GitHub Release 与 APK 附件。

## 许可证

HyperDragShare 以 [GNU General Public License v3.0](LICENSE)（`GPL-3.0-only`）发布。第三方组件的许可详见应用内“开放源代码许可”页面和 `app/src/main/cpp/NOTICE`。

## 说明

实现边界、输入源仲裁和兼容性约束记录在 [docs/IMPLEMENTATION.md](docs/IMPLEMENTATION.md)。
