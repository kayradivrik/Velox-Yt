package com.velox.studio.core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.velox.studio.data.AppIconId

/**
 * Switches the native Android home-screen launcher icon safely via PackageManager activity-aliases.
 */
object AppIconManager {
    fun applyAppIcon(context: Context, target: AppIconId): Boolean {
        return runCatching {
            val pm = context.packageManager
            val pkg = context.packageName
            // Enable the selected alias FIRST so the launcher never sees zero active entrypoints
            pm.setComponentEnabledSetting(
                ComponentName(pkg, target.aliasClassName),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            for (icon in AppIconId.entries) {
                if (icon != target) {
                    pm.setComponentEnabledSetting(
                        ComponentName(pkg, icon.aliasClassName),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
            true
        }.getOrDefault(false)
    }
}
