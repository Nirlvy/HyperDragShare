package com.leaf.hyperdragshare.codex

/** The menu destination depends on the style. The hold gesture is always the same. */
internal fun holdInstructions(settings: DragShareSettings): String {
    val edge = when {
        settings.uiStyle == DragShareSettings.STYLE_PORTAL -> "底边"
        settings.uiStyle == DragShareSettings.STYLE_CIRCLE ||
            settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_NEAR_HAND -> "左边或右边"
        settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_TOP -> "顶边"
        settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_LEFT -> "左边"
        settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_RIGHT -> "右边"
        else -> "底边"
    }
    if (!settings.textSharingEnabled && !settings.imageSharingEnabled) {
        return "文字和图片分享已关闭，请在设置里开启。"
    }
    return "按住图文，看到小窗后拖到${edge}，对准目标再松手。"
}
