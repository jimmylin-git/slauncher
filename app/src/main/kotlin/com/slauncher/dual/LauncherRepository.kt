package com.slauncher.dual

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager

class LauncherRepository(private val context: Context) {
    private val packageManager = context.packageManager
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun loadApps(): List<InstalledApp> {
        val queryIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launcherApps = packageManager.queryIntentActivities(queryIntent, 0)
            .asSequence()
            .map { it.toInstalledApp(packageManager) }
            .distinctBy { it.packageName }
            .filterNot { it.packageName == context.packageName }
            .toList()
        val hiddenSystemApps = packageManager.getInstalledPackages(PackageManager.GET_ACTIVITIES)
            .asSequence()
            .flatMap { it.toSystemActivities() }
            .toList()

        return (launcherApps + hiddenSystemApps)
            .distinctBy(InstalledApp::id)
            .sortedBy { it.label.lowercase() }
    }

    fun savedPackage(side: Side): String? =
        preferences.getString(side.preferenceKey, null)

    fun savePackage(side: Side, packageName: String) {
        preferences.edit().putString(side.preferenceKey, packageName).apply()
    }

    fun clearPackage(side: Side) {
        preferences.edit().remove(side.preferenceKey).apply()
    }

    fun ratioSwapped(): Boolean =
        preferences.getBoolean(RATIO_SWAPPED, false)

    fun saveRatioSwapped(swapped: Boolean) {
        preferences.edit().putBoolean(RATIO_SWAPPED, swapped).apply()
    }

    fun homeRolePrompted(): Boolean =
        preferences.getBoolean(HOME_ROLE_PROMPTED, false)

    fun markHomeRolePrompted() {
        preferences.edit().putBoolean(HOME_ROLE_PROMPTED, true).apply()
    }

    fun getLaunchIntent(app: InstalledApp): Intent? {
        val intent = app.activityClassName?.let { className ->
            Intent(Intent.ACTION_MAIN).setClassName(app.packageName, className)
        } ?: packageManager.getLaunchIntentForPackage(app.packageName)
        return intent?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }
    }

    private fun PackageInfo.toSystemActivities(): Sequence<InstalledApp> {
        val application = applicationInfo ?: return emptySequence()
        if (application.packageName == context.packageName) return emptySequence()
        val isSystem = application.flags and ApplicationInfo.FLAG_SYSTEM != 0
        val packageText = "$packageName ${application.loadLabel(packageManager)}".lowercase()
        val packageLooksRelevant = SYSTEM_ACTIVITY_KEYWORDS.any(packageText::contains)
        if (!isSystem && !packageLooksRelevant) return emptySequence()

        val activities = activities ?: return emptySequence()
        return activities.asSequence()
            .filter { activity -> activity.enabled }
            .filter { activity ->
                val text = "${activity.name} ${activity.loadLabel(packageManager)}".lowercase()
                SYSTEM_ACTIVITY_KEYWORDS.any(text::contains)
            }
            .map { activity ->
                val appLabel = application.loadLabel(packageManager).toString()
                val activityLabel = activity.loadLabel(packageManager).toString()
                    .ifBlank { activity.name.substringAfterLast('.') }
                InstalledApp(
                    label = if (activityLabel == appLabel) appLabel else "$appLabel · $activityLabel",
                    packageName = application.packageName,
                    icon = application.loadIcon(packageManager),
                    activityClassName = activity.name,
                )
            }
    }

    companion object {
        private const val PREFERENCES = "launcher_selection"
        private const val RATIO_SWAPPED = "ratio_swapped"
        private const val HOME_ROLE_PROMPTED = "home_role_prompted"
        private val SYSTEM_ACTIVITY_KEYWORDS = listOf(
            "systeminfo",
            "system_info",
            "system info",
            "systemsettings",
            "system settings",
            "system",
            "vehicle",
            "carinfo",
            "car info",
            "canbus",
            "can ",
            "mcu",
            "factory",
            "setting",
            "settings",
            "message",
            "info",
            "車",
            "系統",
            "訊息",
            "信息",
        )
    }
}

enum class Side(val preferenceKey: String) {
    LEFT("left_app"),
    RIGHT("right_app"),
}
