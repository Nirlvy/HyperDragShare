package com.leaf.hyperdragshare.codex

import android.content.ComponentName
import android.graphics.drawable.Drawable

internal class ShareTarget private constructor(
    val component: ComponentName?,
    val label: CharSequence?,
    val icon: Drawable?,
    private val key: String?,
    private val packageName: String,
    private val builtIn: Boolean,
    val suggestion: SuggestedAction? = null,
) {
    constructor(component: ComponentName?, label: CharSequence?, icon: Drawable?) : this(
        component,
        label,
        icon,
        component?.flattenToString(),
        if (component == null) "" else component.packageName,
        false,
    )

    fun key(): String? = key

    fun packageName(): String = packageName

    fun isBuiltIn(): Boolean = builtIn

    fun isSaveToLocal(): Boolean = builtIn && DragShareSettings.TARGET_SAVE_LOCAL == key

    fun isCopyTextToClipboard(): Boolean = builtIn && DragShareSettings.TARGET_COPY_TEXT == key

    fun isCopyImageToClipboard(): Boolean = builtIn && DragShareSettings.TARGET_COPY_IMAGE == key

    fun isCopyToClipboard(): Boolean = isCopyTextToClipboard() || isCopyImageToClipboard()

    fun isTextSegmentation(): Boolean =
        builtIn && DragShareSettings.TARGET_TEXT_SEGMENTATION == key

    fun dragLabel(compact: Boolean, largeFont: Boolean = false): CharSequence? = when {
        !compact -> label
        isCopyToClipboard() -> "复制"
        isSaveToLocal() -> "保存"
        isTextSegmentation() -> "分词"
        key == DropTools.RECOGNIZE && label == "提取文字" -> "提字"
        key == DropTools.RECOGNIZE && largeFont && label == "识图扫码" -> "识图"
        else -> label
    }

    companion object {
        fun action(
            key: String,
            label: String,
            icon: Drawable?,
            suggestion: SuggestedAction? = null,
        ): ShareTarget = ShareTarget(null, label, icon, key, "builtin", true, suggestion)

        fun saveToLocal(icon: Drawable?): ShareTarget = ShareTarget(
            null,
            "保存到本地",
            icon,
            DragShareSettings.TARGET_SAVE_LOCAL,
            "builtin",
            true,
        )

        fun copyTextToClipboard(icon: Drawable?): ShareTarget = ShareTarget(
            null,
            "复制文本",
            icon,
            DragShareSettings.TARGET_COPY_TEXT,
            "builtin",
            true,
        )

        fun copyImageToClipboard(icon: Drawable?): ShareTarget = ShareTarget(
            null,
            "复制图片",
            icon,
            DragShareSettings.TARGET_COPY_IMAGE,
            "builtin",
            true,
        )

        fun textSegmentation(icon: Drawable?): ShareTarget = ShareTarget(
            null,
            "文本分词",
            icon,
            DragShareSettings.TARGET_TEXT_SEGMENTATION,
            "builtin",
            true,
        )
    }
}
