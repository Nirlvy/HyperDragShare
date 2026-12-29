# HyperDragShare 项目总览

2026-12-29 更新。当前版本为 [1.9.19（104）](docs/releases/v1.9.19.md)，基于 [1.9.18（103）](https://github.com/Nirlvy/HyperDragShare/commit/a0d3c1c52c271e0a8da099b34d9e93a68e6c0358)。针对图片预览拖动中断、传送门重复浮卡和附件按钮未参与取图的问题，调整窗口复核、补接宿主上下文，并区分文件名和实际图片。

- 识别系统交付的单张图片无需 Root 或无障碍。全局长按拖动仍使用无障碍服务识别内容，使用 Root 跟踪同一次触摸。每个应用的禁用和内容限制保留。LSPosed 用于可选的传送门图片接收和浮卡去重，作用域仍限 `com.miui.contentextension`，新版注入逻辑不再探测传送门的 Root 权限。
- [1.9.18 正式发布记录](https://github.com/Nirlvy/HyperDragShare/actions/runs/52542976090)。1.9.10 及以后正式版沿用包名和签名，允许覆盖安装。早期测试版与正式版可并存，授权、设置和暂存内容不跨包迁移。
- [主线工作流](https://github.com/Nirlvy/HyperDragShare/actions/workflows/release.yml) 在推送 `main` 后测试、构建、签名和发布。提交和附件以 [GitHub Releases](https://github.com/Nirlvy/HyperDragShare/releases) 为准。
- HD-43 的 1.9.18 真机验收未通过。反馈包括聊天附件只得到文件名、微信不能拖、哔哩哔哩图片小窗移动后消失，后两者还出现传送门浮卡。已确认用户勾选了传送门并重启过。旧日志没有实际注入状态和浮卡查询结果，无法确定弹窗来源和拦截失败原因。
- HD-46 优先复测以上三个场景。确认取图结果、浮卡消重、跨窗口拖动和高亮松手。不能通过文件名推断图片内容。HD-11、HD-20、HD-24、HD-28、HD-31、HD-34、HD-37、HD-40 的其他设备验收项见台账。系统无障碍开关自行关闭的原因仍待确认，应用只能重连触摸输入，不能恢复授权。

- [任务台账与版本流水](docs/tasks.md)记录版本、交付范围、回归结果和待验证项。
- [使用说明](README.md)列出安装、触发和内容工具的操作路径。
- [实现说明](docs/IMPLEMENTATION.md)记录输入源、应用规则、图像生命周期和兼容性取舍。
- [开发和测试入口](AGENTS.md)列出修改前要核对的行为。

完整验收包括本地单元测试和构建、APK 签名与模块入口检查、HyperOS 真机手势回归。实机结果单独记入台账。
