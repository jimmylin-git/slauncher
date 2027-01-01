package com.slauncher.dual

import android.content.Context
import android.content.Intent

class LauncherRepository(private val context: Context) {
    private val packageManager = context.packageManager
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun loadApps(): List<InstalledApp> {
        val queryIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(queryIntent, 0)
            .asSequence()
            .map { it.toInstalledApp(packageManager) }
            .distinctBy { it.packageName }
            .filterNot { it.packageName == context.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun savedPackage(side: Side): String? =
        preferences.getString(side.preferenceKey, null)

    fun savePackage(side: Side, packageName: String) {
        preferences.edit().putString(side.preferenceKey, packageName).apply()
    }

    fun clearPackage(side: Side) {
        preferences.edit().remove(side.preferenceKey).apply()
    }

    fun splitFraction(): Float =
        preferences.getFloat(SPLIT_FRACTION, 0.6f)

    fun saveSplitFraction(fraction: Float) {
        preferences.edit().putFloat(SPLIT_FRACTION, fraction).apply()
    }

    fun shortcutApp(index: Int): String? =
        preferences.getString("$SHORTCUT_APP_PREFIX$index", null)

    fun saveShortcutApp(index: Int, appId: String) {
        preferences.edit().putString("$SHORTCUT_APP_PREFIX$index", appId).apply()
    }

    fun clearShortcutApp(index: Int) {
        preferences.edit().remove("$SHORTCUT_APP_PREFIX$index").apply()
    }

    fun bootApp(): String? =
        preferences.getString(BOOT_APP, null)

    fun saveBootApp(appId: String) {
        preferences.edit().putString(BOOT_APP, appId).apply()
    }

    fun clearBootApp() {
        preferences.edit().remove(BOOT_APP).apply()
    }

    fun getLaunchIntent(app: InstalledApp): Intent? {
        val intent = app.activityClassName?.let { className ->
            Intent(Intent.ACTION_MAIN).setClassName(app.packageName, className)
        } ?: packageManager.getLaunchIntentForPackage(app.packageName)
        return intent?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }
    }

    fun pipWarning(app: InstalledApp): String? =
        if (
            app.packageName == "org.smarttube.beta" ||
            app.packageName == "org.smarttube.stable" ||
            app.packageName == "app.smarttube" ||
            app.packageName == "app.smarttube.fdroid"
        ) {
            "SmartTube 請先在播放器設定關閉「Picture-in-picture / 背景播放」，才能穩定顯示在框內"
        } else {
            null
        }

    companion object {
        private const val PREFERENCES = "launcher_selection"
        private const val SPLIT_FRACTION = "split_fraction"
        private const val SHORTCUT_APP_PREFIX = "shortcut_app_"
        private const val BOOT_APP = "boot_app"
    }
}

enum class Side(val preferenceKey: String) {
    LEFT("left_app"),
    RIGHT("right_app"),
}
