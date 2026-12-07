package com.kodos.tablet

import android.content.Context
import android.content.Intent

object AppLauncher {
    data class App(val label: String, val pkg: String)

    fun installed(ctx: Context): List<App> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return ctx.packageManager.queryIntentActivities(i, 0)
            .map { App(it.loadLabel(ctx.packageManager).toString(), it.activityInfo.packageName) }
    }

    fun find(ctx: Context, name: String): App? {
        val n = name.trim().lowercase()
        val apps = installed(ctx).filter { it.pkg != ctx.packageName }
        return apps.firstOrNull { it.label.equals(n, true) }
            ?: apps.firstOrNull { it.label.lowercase().startsWith(n) }
            ?: apps.firstOrNull { it.label.lowercase().contains(n) }
    }

    fun launchIntent(ctx: Context, app: App): Intent? = ctx.packageManager.getLaunchIntentForPackage(app.pkg)

    fun labelFor(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() } }
}
