package com.slauncher.dual

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Process

class ShizukuLauncherService(
    private val context: Context,
) : IShizukuLauncherService.Stub() {
    override fun launchPair(
        leftPackage: String,
        rightPackage: String,
        displayWidth: Int,
        displayHeight: Int,
    ): String {
        if (displayWidth <= 0 || displayHeight <= 0) {
            return "無效的螢幕尺寸"
        }

        val packageManager = context.packageManager
        val leftIntent = packageManager.getLaunchIntentForPackage(leftPackage)
            ?: return "找不到左側 App 啟動入口"
        val rightIntent = packageManager.getLaunchIntentForPackage(rightPackage)
            ?: return "找不到右側 App 啟動入口"
        val splitX = displayWidth * 3 / 5

        return runCatching {
            launchFreeform(
                intent = leftIntent,
                bounds = Rect(0, 0, splitX, displayHeight),
            )
            launchFreeform(
                intent = rightIntent,
                bounds = Rect(splitX, 0, displayWidth, displayHeight),
            )
            "Shizuku 3:2 視窗啟動完成"
        }.getOrElse { error ->
            "Shizuku 啟動失敗：${error.message.orEmpty()}"
        }
    }

    private fun launchFreeform(intent: Intent, bounds: Rect) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        val options = ActivityOptions.makeBasic().setLaunchBounds(bounds)
        allowHiddenApi()
        val setWindowingMode = ActivityOptions::class.java
            .getMethod(
                "setLaunchWindowingMode",
                Integer.TYPE,
            )
        setWindowingMode.invoke(options, WINDOWING_MODE_FREEFORM)
        context.startActivity(intent, options.toBundle())
    }

    private fun allowHiddenApi() {
        runCatching {
            val runtimeClass = Class.forName("dalvik.system.VMRuntime")
            val runtime = runtimeClass.getDeclaredMethod("getRuntime").invoke(null)
            runtimeClass.getDeclaredMethod(
                "setHiddenApiExemptions",
                Array<String>::class.java,
            ).invoke(runtime, arrayOf("Landroid/app/ActivityOptions;"))
        }
    }

    override fun destroy() {
        Process.killProcess(Process.myPid())
    }

    companion object {
        private const val WINDOWING_MODE_FREEFORM = 5
    }
}
