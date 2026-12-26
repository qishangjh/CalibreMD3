package io.legado.app.help

import android.content.ComponentName
import android.content.pm.PackageManager
import io.legado.app.ui.main.Launcher0
import io.legado.app.ui.main.LauncherW
import io.legado.app.ui.main.MainActivity
import splitties.init.appCtx

/**
 * 更换桌面图标：只保留两套（默认第一套 / 第二套），其余旧值统一回退到第一套。
 */
object LauncherIconHelp {
    private val packageManager: PackageManager = appCtx.packageManager
    private val launcherW = ComponentName(appCtx, LauncherW::class.java.name)
    private val launcher0 = ComponentName(appCtx, Launcher0::class.java.name)
    private val mainActivity = ComponentName(appCtx, MainActivity::class.java.name)
    private val componentNames = arrayListOf(launcherW, launcher0)

    private fun targetFor(icon: String?): ComponentName =
        if (icon?.trim()?.equals("launcher0", ignoreCase = true) == true) launcher0 else launcherW

    fun changeIcon(icon: String?) {
        if (icon.isNullOrEmpty()) return
        val target = targetFor(icon)
        componentNames.forEach {
            if (it == target) {
                packageManager.setComponentEnabledSetting(
                    it,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            } else {
                packageManager.setComponentEnabledSetting(
                    it,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
        packageManager.setComponentEnabledSetting(
            mainActivity,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
    }

    /**
     * 启动时校正：把旧版本已下线的图标值（launcher1..6 等）归到第一个图标，
     * 避免升级后桌面入口被禁用/消失；状态已正确时不重复设置。
     */
    fun sync(icon: String?) {
        if (icon.isNullOrBlank()) return
        val wantAlt = icon.trim().equals("launcher0", ignoreCase = true)
        runCatching {
            val altEnabled = packageManager.getComponentEnabledSetting(launcher0) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val firstEnabled = packageManager.getComponentEnabledSetting(launcherW) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val mainEnabled = packageManager.getComponentEnabledSetting(mainActivity) !=
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (wantAlt) {
                if (altEnabled && !firstEnabled) return
                changeIcon("launcher0")
            } else {
                if (!altEnabled && (firstEnabled || mainEnabled)) return
                changeIcon("ic_launcher")
            }
        }
    }
}
