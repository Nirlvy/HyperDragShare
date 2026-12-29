# HyperDragShare 项目总览

2026-12-29 更新。当前版本为 [1.9.17（102）](docs/releases/v1.9.17.md)，基于 [1.9.16（101）](https://github.com/Nirlvy/HyperDragShare/commit/6151d411f7f10794344a6e1a4c77722319edeeee)。附件可通过系统分享或打开方式直接进入半屏识别。原页面只有图标和文件名时，长按无法从图标还原附件内容。

- 识别系统交付的单张图片无需 Root 或无障碍。全局长按拖动仍使用无障碍服务识别内容，使用 Root 跟踪同一次触摸。每个应用的禁用和内容限制保留。LSPosed 仅用于传送门浮卡去重，作用域仍限 `com.miui.contentextension`，新版注入逻辑不再探测传送门的 Root 权限。
- [1.9.16 正式发布记录](https://github.com/Nirlvy/HyperDragShare/actions/runs/52520276296)。1.9.10 及以后正式版沿用包名和签名，允许覆盖安装。早期测试版与正式版可并存，授权、设置和暂存内容不跨包迁移。
- [主线工作流](https://github.com/Nirlvy/HyperDragShare/actions/workflows/release.yml) 在推送 `main` 后测试、构建、签名和发布。提交和附件以 [GitHub Releases](https://github.com/Nirlvy/HyperDragShare/releases) 为准。
- HD-11、HD-20、HD-24、HD-28、HD-31、HD-34、HD-37、HD-40 待真机复测。1.9.16 的用户反馈已确认 1.2 秒左右挂窗和文件名手动选图入口。需在实际附件来源中复测系统单图分享与打开方式。重点看长按时长保存和连续触发、文件名对应的两种识别入口、含字聊天图片能否使用识图扫码、静态封面与播放器的区分、临时浮层出现后的图片预览、拖过屏幕中央、真实松手和跨应用取消，检查系统无障碍开关、连接和输入是否分别正确。用户已确认系统开关会自行关闭，暂时没有能确定原因的设备记录。重试耗尽后的手动重连仅恢复触摸读取器。

- [任务台账与版本流水](docs/tasks.md)记录版本、交付范围、回归结果和待验证项。
- [使用说明](README.md)列出安装、触发和内容工具的操作路径。
- [实现说明](docs/IMPLEMENTATION.md)记录输入源、应用规则、图像生命周期和兼容性取舍。
- [开发和测试入口](AGENTS.md)列出修改前要核对的行为。

完整验收包括本地单元测试和构建、APK 签名与模块入口检查、HyperOS 真机手势回归。实机结果单独记入台账。
