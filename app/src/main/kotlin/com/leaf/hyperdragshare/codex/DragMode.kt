package com.leaf.hyperdragshare.codex

/** One choice on the home page. Old triggers survive upgrades until the user chooses a replacement. */
internal enum class DragMode(val title: String, val legacy: Boolean = false) {
    EDGE("拖到边缘"),
    HORIZONTAL("按住横拖"),
    HOLD("长按 3 秒"),
    IMMEDIATE("旧版 · 长按即显示", true),
    MOVE("旧版 · 任意拖动", true),
    TOWARD("旧版 · 朝菜单拖", true);

    fun choices(): List<DragMode> = entries.filter { !it.legacy || it == this }

    fun hint(settings: DragShareSettings): String {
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
        return when (this) {
            EDGE -> "按住内容，拖到${edge}稍停，选中目标再松手。"
            HORIZONTAL -> "按住片刻就向左或右拖，见到小窗再拖到${edge}。"
            HOLD -> "出现菜单也别松手，看到小窗再拖到${edge}。"
            IMMEDIATE -> "长按直到小窗出现，再拖向分享目标。"
            MOVE -> "长按后向任意方向拖出小窗。"
            TOWARD -> "长按后朝${edge}拖出小窗。"
        }
    }

    companion object {
        fun current(settings: DragShareSettings): DragMode = when {
            settings.holdDrag -> HOLD
            settings.quickDrag -> HORIZONTAL
            settings.previewTrigger == DragShareSettings.PREVIEW_IMMEDIATE -> IMMEDIATE
            settings.previewTrigger == DragShareSettings.PREVIEW_AFTER_MOVE -> MOVE
            settings.previewTrigger == DragShareSettings.PREVIEW_TOWARD_MENU -> TOWARD
            else -> EDGE
        }
    }
}
