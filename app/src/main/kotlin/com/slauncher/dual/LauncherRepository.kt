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

    fun getLaunchIntent(packageName: String): Intent? =
        packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }

    companion object {
        private const val PREFERENCES = "launcher_selection"
    }
}

enum class Side(val preferenceKey: String) {
    LEFT("left_app"),
    RIGHT("right_app"),
}
