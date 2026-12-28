# HyperDragShare 项目总览

2026-12-29 更新，当前版本为 [1.9.10（95）](docs/releases/v1.9.10.md)。基于已合入主线的 [1.9.9](https://github.com/Nirlvy/HyperDragShare/commit/a677c3593cd38cc0d2a18afa1ac7c687689c9f90)，本版修正部分设备触摸识别、长按取消和首页激活反馈。默认传送门取词、边缘触发，LSPosed 作用域只有传送门。三秒拖动和横拖优先需在首页手动选择并启用新版无障碍服务。

- 1.9.10 使用独立包名和正式签名，与测试版并存，设置与暂存内容不跨包迁移。
- [主线发布工作流](https://github.com/Nirlvy/HyperDragShare/actions/workflows/release.yml) 在合入 `main` 后测试、构建和验签。[正式标签和附件](https://github.com/Nirlvy/HyperDragShare/releases/tag/v1.9.10) 可核对发布提交和 APK。
- 本地回归覆盖原菜单出现、晚起拖、换指、丢帧、窗口切换、取图失败和 Debug 关闭。缺少原设备的输入事件和权限状态，尚不能确认导致上次无预览的具体原因。下一步按 HD-11 复测真机。

- [任务台账与版本流水](docs/tasks.md)记录版本、交付范围、回归结果和待验证项。
- [使用说明](README.md)列出安装、触发和内容工具的操作路径。
- [实现说明](docs/IMPLEMENTATION.md)记录输入源、应用规则、图像生命周期和兼容性取舍。
- [开发和测试入口](AGENTS.md)列出修改前要核对的行为。

完整验收包括本地单元测试和构建、APK 签名与模块入口检查、HyperOS 真机手势回归。实机结果单独记入台账。
