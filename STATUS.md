# HyperDragShare 项目总览

2026-12-30 更新。当前版本为 [1.9.20（105）](docs/releases/v1.9.20.md)，基于 [1.9.19（104）](https://github.com/Nirlvy/HyperDragShare/commit/c34a4973f131f003274663bb49eb2fbda7a98b4a)。分词、识别、更多应用和管理页统一使用 Miuix。分词默认空选，保留点选、横向滑选、拆字和全选。拖动菜单在浅色和深色下共用高亮规则。

- 识别系统交付的单张图片无需 Root 或无障碍。全局长按拖动仍使用无障碍服务识别内容，使用 Root 跟踪同一次触摸。每个应用的禁用和内容限制保留。LSPosed 用于可选的传送门图片接收和浮卡去重，作用域仍限 `com.miui.contentextension`，新版注入逻辑不再探测传送门的 Root 权限。
- [1.9.19 正式发布记录](https://github.com/Nirlvy/HyperDragShare/actions/runs/52549289707)。1.9.10 及以后正式版沿用包名和签名，允许覆盖安装。早期测试版与正式版可并存，授权、设置和暂存内容不跨包迁移。
- [主线工作流](https://github.com/Nirlvy/HyperDragShare/actions/workflows/release.yml) 在推送 `main` 后测试、构建、签名和发布。提交和附件以 [GitHub Releases](https://github.com/Nirlvy/HyperDragShare/releases) 为准。
- HD-49 待真机复测大字号排版、长文滑选、手势返回、横屏键盘和菜单高亮。[交互评审](docs/interaction-review.md)说明借鉴的交互与取舍。
- HD-43 的 1.9.18 真机验收未通过。反馈包括聊天附件只得到文件名、微信不能拖、哔哩哔哩图片小窗移动后消失，后两者还出现传送门浮卡。已确认用户勾选了传送门并重启过。旧日志没有实际注入状态和浮卡查询结果，无法确定弹窗来源和拦截失败原因。
- HD-46 优先复测以上三个场景。确认取图结果、浮卡消重、跨窗口拖动和高亮松手。不能通过文件名推断图片内容。HD-11、HD-20、HD-24、HD-28、HD-31、HD-34、HD-37、HD-40 的其他设备验收项见台账。系统无障碍开关自行关闭的原因仍待确认，应用只能重连触摸输入，不能恢复授权。

- [任务台账与版本流水](docs/tasks.md)记录版本、交付范围、回归结果和待验证项。
- [使用说明](README.md)列出安装、触发和内容工具的操作路径。
- [实现说明](docs/IMPLEMENTATION.md)记录输入源、应用规则、图像生命周期和兼容性取舍。
- [开发和测试入口](AGENTS.md)列出修改前要核对的行为。

完整验收包括本地单元测试和构建、APK 签名与模块入口检查、HyperOS 真机手势回归。实机结果单独记入台账。
