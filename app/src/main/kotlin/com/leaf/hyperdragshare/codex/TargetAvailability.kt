package com.leaf.hyperdragshare.codex

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/** MIME / scheme matching is handled by PackageManager. Check the actual endpoint as well. */
internal object TargetAvailability {
    fun allows(context: Context, activity: ActivityInfo?): Boolean {
        if (activity == null || !activity.exported || !activity.enabled ||
            activity.packageName.isNullOrBlank() || activity.name.isNullOrBlank() ||
            activity.packageName == BuildConfig.APPLICATION_ID
        ) return false
        val app = activity.applicationInfo
        if (app != null && (!app.enabled || app.flags and ApplicationInfo.FLAG_SUSPENDED != 0)) return false
        val permission = activity.permission
        return permission.isNullOrBlank() ||
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }
}
