package com.slauncher.dual

import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable

data class InstalledApp(
    val label: String,
    val packageName: String,
    val icon: Drawable,
)

internal fun ResolveInfo.toInstalledApp(
    packageManager: android.content.pm.PackageManager,
): InstalledApp {
    val applicationLabel = loadLabel(packageManager).toString()
    return InstalledApp(
        label = applicationLabel,
        packageName = activityInfo.packageName,
        icon = loadIcon(packageManager),
    )
}
