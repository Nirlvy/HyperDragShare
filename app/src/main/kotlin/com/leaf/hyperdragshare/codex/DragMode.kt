package com.leaf.hyperdragshare.codex

/** The menu destination depends on the style. The hold gesture is always the same. */
internal fun holdInstructions(settings: DragShareSettings): String {
    val edge = when {
        settings.uiStyle == DragShareSettings.STYLE_PORTAL -> "底边"
        settings.uiStyle == DragShareSettings.STYLE_CIRCLE -> "左边或右边"
        settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_NEAR_HAND -> "手机倾斜的一侧（左边或右边）"
        settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_TOP -> "顶边"
        settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_LEFT -> "左边"
        settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_RIGHT -> "右边"
        else -> "底边"
    }
    if (!settings.textSharingEnabled && !settings.imageSharingEnabled) {
        return "文字和图片分享已关闭，请在设置里开启。"
    }
    val content = when {
        !settings.textSharingEnabled -> "图片"
        !settings.imageSharingEnabled -> "文字"
        else -> "图文"
    }
    return "按住$content，小窗出现后别松手，拖到${edge}。目标亮起后松手，移到空白处松手可取消。"
}
