# HyperDragShare 项目总览

2026-12-29 更新。当前版本为 [1.9.11（96）](docs/releases/v1.9.11.md)，基于 [1.9.10（95）](https://github.com/Nirlvy/HyperDragShare/commit/fb1fd0b93263aa056fcc4378f89c0058ba447b9a)。首页统一选择拖到边缘、按住横拖或长按 3 秒。横拖也支持图片和视频单帧。图片识别和扫码共用本地半屏面板。

- 首次安装默认通过传送门识别，在边缘停留触发。传送门模式只勾选 `com.miui.contentextension`。跟手拖动仍需 Root。横拖和长按 3 秒使用手动启用的无障碍服务。已注入传送门时，模块取得有效内容后还会尝试拦下重复浮卡。
- 1.9.10 是首个使用独立正式包名和签名的版本，已通过 [Actions 发布](https://github.com/Nirlvy/HyperDragShare/actions/runs/52360507720)。1.9.11 可覆盖安装并保留已有设置。早期测试版与正式版可并存，设置、权限和暂存内容不跨包迁移。
- [主线工作流](https://github.com/Nirlvy/HyperDragShare/actions/workflows/release.yml) 在推送 `main` 后测试、构建、签名和发布。提交和附件以 [GitHub Releases](https://github.com/Nirlvy/HyperDragShare/releases) 为准。
- HD-11、HD-20 待真机复测。重点检查三秒预览、X 和 B 站的原生菜单、传送门浮卡时序、横拖视频单帧和半屏输入。缺少此前原设备的输入与授权状态，无预览的具体原因仍待核实。

- [任务台账与版本流水](docs/tasks.md)记录版本、交付范围、回归结果和待验证项。
- [使用说明](README.md)列出安装、触发和内容工具的操作路径。
- [实现说明](docs/IMPLEMENTATION.md)记录输入源、应用规则、图像生命周期和兼容性取舍。
- [开发和测试入口](AGENTS.md)列出修改前要核对的行为。

完整验收包括本地单元测试和构建、APK 签名与模块入口检查、HyperOS 真机手势回归。实机结果单独记入台账。
