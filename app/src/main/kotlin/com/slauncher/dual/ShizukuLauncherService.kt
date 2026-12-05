package com.slauncher.dual

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Process
import android.view.Surface
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class ShizukuLauncherService(
    private val context: Context,
) : IShizukuLauncherService.Stub() {
    private val mirroredDisplays = mutableMapOf<Int, VirtualDisplay>()
    private val shellContext = ShellContext(context)

    override fun launchFullscreenApp(launchTarget: String): String =
        runCatching {
            launchPackageOnDisplay(launchTarget, 0)
            "已全螢幕開啟"
        }.getOrElse { error ->
            "全螢幕啟動失敗：${error.message.orEmpty()}"
        }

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
            val leftTask = launchInFreeform(leftIntent)
            val rightTask = launchInFreeform(rightIntent)
            resizeTask(leftTask, Rect(0, 0, splitX, displayHeight))
            resizeTask(rightTask, Rect(splitX, 0, displayWidth, displayHeight))
            "Shizuku 已建立 3:2 視窗（task $leftTask / $rightTask）"
        }.getOrElse { error ->
            "Shizuku 啟動失敗：${error.message.orEmpty()}"
        }
    }

    @Suppress("WrongConstant")
    override fun startMirroredApp(
        outputSurface: Surface,
        packageName: String,
        width: Int,
        height: Int,
        density: Int,
    ): Int {
        require(outputSurface.isValid) { "Surface 尚未就緒" }
        require(width > 0 && height > 0 && density > 0) { "無效的 mirror 尺寸" }
        val displayManager = createShellDisplayManager()
        val virtualDisplay = displayManager.createVirtualDisplay(
            "slauncher-$packageName",
            width,
            height,
            density,
            outputSurface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL,
        ) ?: error("車機拒絕建立 virtual display")
        val displayId = virtualDisplay.display.displayId
        mirroredDisplays[displayId] = virtualDisplay

        runCatching {
            launchPackageOnDisplay(packageName, displayId)
        }.onFailure {
            virtualDisplay.release()
            mirroredDisplays.remove(displayId)
            throw it
        }
        return displayId
    }

    override fun releaseMirroredApp(displayId: Int) {
        mirroredDisplays.remove(displayId)?.release()
    }

    override fun resizeMirroredApp(
        displayId: Int,
        width: Int,
        height: Int,
        density: Int,
    ) {
        require(width > 0 && height > 0 && density > 0) { "無效的 mirror 尺寸" }
        mirroredDisplays[displayId]?.resize(width, height, density)
            ?: error("Virtual Display $displayId 已關閉")
    }

    override fun injectTap(displayId: Int, x: Int, y: Int) {
        runInputCommand(displayId, "tap", x.toString(), y.toString())
    }

    override fun injectSwipe(
        displayId: Int,
        startX: Int,
        startY: Int,
        endX: Int,
        endY: Int,
        durationMs: Int,
    ) {
        runInputCommand(
            displayId,
            "swipe",
            startX.toString(),
            startY.toString(),
            endX.toString(),
            endY.toString(),
            durationMs.coerceAtLeast(1).toString(),
        )
    }

    private fun launchInFreeform(intent: Intent): Int {
        val component = intent.component
            ?: intent.resolveActivity(context.packageManager)
            ?: error("無法解析 App Activity")
        val result = runCommand(
            CMD,
            "activity",
            "start-activity",
            "-W",
            "--user",
            Process.myUid().div(PER_USER_RANGE).toString(),
            "--display",
            "0",
            "--windowingMode",
            WINDOWING_MODE_FREEFORM.toString(),
            "-a",
            Intent.ACTION_MAIN,
            "-c",
            Intent.CATEGORY_LAUNCHER,
            "-n",
            component.flattenToString(),
            "-f",
            "0x" + (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                .toString(16),
        )
        check(result.exitCode == 0) {
            result.output.ifBlank { "系統拒絕 freeform 啟動" }
        }

        return findTaskId(component.packageName)
            ?: error("已啟動 ${component.packageName}，但無法取得 task id")
    }

    private fun createShellDisplayManager(): DisplayManager {
        allowHiddenApi()
        val constructor = DisplayManager::class.java
            .getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
        return constructor.newInstance(shellContext) as DisplayManager
    }

    private fun allowHiddenApi() {
        runCatching {
            val runtimeClass = Class.forName("dalvik.system.VMRuntime")
            val runtime = runtimeClass.getDeclaredMethod("getRuntime").invoke(null)
            runtimeClass.getDeclaredMethod(
                "setHiddenApiExemptions",
                Array<String>::class.java,
            ).invoke(
                runtime,
                arrayOf("Landroid/hardware/display/DisplayManager;"),
            )
        }
    }

    private fun launchPackageOnDisplay(packageName: String, displayId: Int) {
        val explicitComponent = android.content.ComponentName.unflattenFromString(packageName)
        val component = explicitComponent
            ?: context.packageManager.getLaunchIntentForPackage(packageName)?.component
            ?: context.packageManager.getLaunchIntentForPackage(packageName)
                ?.resolveActivity(context.packageManager)
            ?: error("找不到 $packageName 啟動入口")
        val result = runCommand(
            CMD,
            "activity",
            "start-activity",
            "-W",
            "--user",
            Process.myUid().div(PER_USER_RANGE).toString(),
            "--display",
            displayId.toString(),
            "--windowingMode",
            WINDOWING_MODE_FULLSCREEN.toString(),
            "-a",
            Intent.ACTION_MAIN,
            "-c",
            Intent.CATEGORY_LAUNCHER,
            "-n",
            component.flattenToString(),
            "-f",
            "0x10200000",
        )
        check(result.exitCode == 0) {
            result.output.ifBlank { "系統拒絕在 virtual display 啟動 App" }
        }
    }

    private fun runInputCommand(displayId: Int, vararg arguments: String) {
        val result = runCommand(
            CMD,
            "input",
            "-d",
            displayId.toString(),
            *arguments,
        )
        check(result.exitCode == 0) {
            result.output.ifBlank { "系統拒絕注入觸控事件" }
        }
    }

    private fun resizeTask(taskId: Int, bounds: Rect) {
        val result = runCommand(
            CMD,
            "activity",
            "task",
            "resize",
            taskId.toString(),
            bounds.left.toString(),
            bounds.top.toString(),
            bounds.right.toString(),
            bounds.bottom.toString(),
        )
        check(result.exitCode == 0) {
            result.output.ifBlank { "系統拒絕調整 task $taskId" }
        }
    }

    private fun findTaskId(packageName: String): Int? {
        val result = runCommand("dumpsys", "activity", "activities")
        if (result.exitCode != 0) return null
        val packageIndex = result.output.lastIndexOf(packageName)
        if (packageIndex < 0) return null
        val precedingOutput = result.output.substring(0, packageIndex)
        val taskPattern = Pattern.compile(
            """Task(?: id)?[^\r\n#]*#(\d+)|taskId=(\d+)""",
        )
        val matcher = taskPattern.matcher(precedingOutput)
        var taskId: Int? = null
        while (matcher.find()) {
            taskId = (matcher.group(1) ?: matcher.group(2)).toInt()
        }
        return taskId
    }

    private fun runCommand(vararg command: String): CommandResult {
        val process = ProcessBuilder(*command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!finished) {
            process.destroy()
            error("指令逾時：${command.joinToString(" ")}")
        }
        return CommandResult(
            exitCode = process.exitValue(),
            output = output,
        )
    }

    override fun destroy() {
        mirroredDisplays.values.forEach(VirtualDisplay::release)
        mirroredDisplays.clear()
        Process.killProcess(Process.myPid())
    }

    private data class CommandResult(
        val exitCode: Int,
        val output: String,
    )

    companion object {
        private const val CMD = "/system/bin/cmd"
        private const val PER_USER_RANGE = 100_000
        private const val WINDOWING_MODE_FREEFORM = 5
        private const val WINDOWING_MODE_FULLSCREEN = 1
        private const val VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        private const val COMMAND_TIMEOUT_SECONDS = 15L
    }

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL_PACKAGE

        override fun getOpPackageName(): String = SHELL_PACKAGE

        companion object {
            private const val SHELL_PACKAGE = "com.android.shell"
        }
    }
}
