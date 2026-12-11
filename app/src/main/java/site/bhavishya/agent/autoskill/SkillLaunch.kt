// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import site.bhavishya.agent.utils.XLog

/** Opening apps for Skills, always from their start screen, the same way when teaching and running. */
object SkillLaunch {
    private const val TAG = "SkillLaunch"

    class App(val pkg: String, val label: String)

    /** Starts [pkg] fresh (its task cleared), so every run begins on the same screen as the teaching did. */
    fun openClean(context: Context, pkg: String): Boolean = try {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            XLog.e(TAG, "no launch intent for $pkg")
            false
        } else {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            context.startActivity(intent)
            XLog.i(TAG, "opened $pkg (clean)")
            true
        }
    } catch (e: Exception) {
        XLog.e(TAG, "open $pkg failed", e)
        false
    }

    fun label(context: Context, pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    fun isInstalled(context: Context, pkg: String): Boolean =
        context.packageManager.getLaunchIntentForPackage(pkg) != null

    /** Apps with a home-screen icon, by name; Bhavishya itself left out. */
    fun launchable(context: Context): List<App> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != context.packageName }
            .map { App(it, label(context, it)) }
            .sortedBy { it.label.lowercase() }
    }

    /** Home-screen apps (launchers): taps there are not part of a skill. */
    fun launchers(context: Context): Set<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet()
    }

    /** Keyboard apps: their windows are never part of a skill. */
    fun keyboards(context: Context): Set<String> = try {
        val imm = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        imm.enabledInputMethodList.map { it.packageName }.toSet()
    } catch (e: Exception) {
        emptySet()
    }
}
