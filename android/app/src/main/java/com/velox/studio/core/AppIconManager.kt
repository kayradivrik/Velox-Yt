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
            val targetComp = ComponentName(pkg, target.aliasClassName)
            if (pm.getComponentEnabledSetting(targetComp) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                    targetComp,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            for (icon in AppIconId.entries) {
                if (icon != target) {
                    val comp = ComponentName(pkg, icon.aliasClassName)
                    val cur = pm.getComponentEnabledSetting(comp)
                    if (cur != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                        pm.setComponentEnabledSetting(
                            comp,
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP
                        )
                    }
                }
            }
            true
        }.getOrDefault(false)
    }
}
