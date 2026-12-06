package com.slauncher.dual

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Process
import android.view.Surface
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class ShizukuLauncherService(
    private val context: Context,
) : IShizukuLauncherService.Stub() {
    private val mirroredDisplays = ConcurrentHashMap<Int, VirtualDisplay>()
    private val mirroredTargets = ConcurrentHashMap<Int, String>()
    private val displaySizes = ConcurrentHashMap<Int, DisplaySize>()
    private val shellContext = ShellContext(context)
    private val commandReaders = Executors.newCachedThreadPool()

    override fun launchFullscreenApp(launchTarget: String): String =
        runCatching {
            launchPackageOnDisplay(launchTarget, 0)
            "已全螢幕開啟"
        }.getOrElse { error ->
            "全螢幕啟動失敗：${error.message.orEmpty()}"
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
        mirroredTargets.entries
            .firstOrNull { it.value == packageName }
            ?.key
            ?.takeIf { mirroredDisplays.containsKey(it) }
            ?.let { existingDisplayId ->
                resizeMirroredApp(existingDisplayId, width, height, density)
                setMirroredSurface(existingDisplayId, outputSurface)
                return existingDisplayId
            }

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
        mirroredTargets[displayId] = packageName
        displaySizes[displayId] = DisplaySize(width, height, density)

        runCatching {
            moveEscapedTaskOrLaunch(packageName, displayId)
        }.onFailure {
            virtualDisplay.release()
            mirroredDisplays.remove(displayId)
            mirroredTargets.remove(displayId)
            displaySizes.remove(displayId)
            throw it
        }
        return displayId
    }

    override fun releaseMirroredApp(displayId: Int) {
        mirroredDisplays.remove(displayId)?.release()
        mirroredTargets.remove(displayId)
        displaySizes.remove(displayId)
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
        displaySizes[displayId] = DisplaySize(width, height, density)
    }

    override fun setMirroredSurface(displayId: Int, outputSurface: Surface) {
        require(outputSurface.isValid) { "Surface 尚未就緒" }
        mirroredDisplays[displayId]?.setSurface(outputSurface)
            ?: error("Virtual Display $displayId 已關閉")
    }

    override fun restartMirroredApp(
        displayId: Int,
        outputSurface: Surface,
        width: Int,
        height: Int,
        density: Int,
    ): Int {
        val target = mirroredTargets[displayId]
            ?: error("Virtual Display $displayId 的 App 已不存在")
        mirroredDisplays.remove(displayId)?.release()
        mirroredTargets.remove(displayId)
        displaySizes.remove(displayId)
        return startMirroredApp(outputSurface, target, width, height, density)
    }

    override fun detachMirroredSurface(displayId: Int) {
        mirroredDisplays[displayId]?.setSurface(null)
    }

    override fun recoverMirroredApps(unexpectedEscape: Boolean) {
        val escapedTasks = resumedTasksOnDisplayZero()
        mirroredTargets.forEach { (displayId, target) ->
            if (!mirroredDisplays.containsKey(displayId)) return@forEach
            val packageName = target.substringBefore('/')
            val escapedTaskId = escapedTasks[packageName]
            if (escapedTaskId != null) {
                val moved = runCatching {
                    movePackageTaskToDisplay(target, escapedTaskId, displayId)
                }.isSuccess
                if (!moved) {
                    if (unexpectedEscape) {
                        mirroredTargets[displayId] = target
                    }
                }
                displaySizes[displayId]?.let {
                    runCatching {
                        resizeMirroredApp(displayId, it.width, it.height, it.density)
                    }
                }
            }
        }
    }

    override fun hasEscapedMirroredApp(): Boolean {
        val result = runCommand("dumpsys", "activity", "activities")
        if (result.exitCode != 0) return false
        val resumedPackages = resumedTasksOnDisplayZero(result.output).keys
        return mirroredTargets.values.any { target ->
            target.substringBefore('/') in resumedPackages
        }
    }

    private fun resumedTasksOnDisplayZero(dump: String): Map<String, Int> {
        val displayHeader = Regex("""(?m)^\s*Display #\s*0\b""").find(dump)
            ?: Regex("""(?m)^\s*Display #0""").find(dump)
            ?: return emptyMap()
        val nextDisplay = Regex("""(?m)^\s*Display #\s*\d+\b""")
            .find(dump, displayHeader.range.last + 1)
        val displayZero = dump.substring(
            displayHeader.range.first,
            nextDisplay?.range?.first ?: dump.length,
        )
        val resumedActivity = Regex(
            """(?m)^\s*mResumedActivity:.*?$""",
        ).find(displayZero)?.value.orEmpty()
        val packageMatch = Regex("""([A-Za-z0-9_.]+)/[^\s}]+""")
            .find(resumedActivity)
            ?: return emptyMap()
        val taskMatch = Regex("""\bt(\d+)\b""").find(resumedActivity)
            ?: return emptyMap()
        return mapOf(packageMatch.groupValues[1] to taskMatch.groupValues[1].toInt())
    }

    private fun resumedTasksOnDisplayZero(): Map<String, Int> {
        val result = runCommand("dumpsys", "activity", "activities")
        return if (result.exitCode == 0) {
            resumedTasksOnDisplayZero(result.output)
        } else {
            emptyMap()
        }
    }

    private fun movePackageTaskToDisplay(
        packageOrComponent: String,
        taskId: Int,
        displayId: Int,
    ) {
        val component = android.content.ComponentName.unflattenFromString(packageOrComponent)
            ?: context.packageManager.getLaunchIntentForPackage(packageOrComponent)?.component
            ?: error("找不到 $packageOrComponent 啟動入口")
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
            "--task",
            taskId.toString(),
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
            result.output.ifBlank { "系統拒絕將 task 搬回 VirtualDisplay" }
        }
    }

    private fun moveEscapedTaskOrLaunch(target: String, displayId: Int) {
        val packageName = target.substringBefore('/')
        val escapedTaskId = resumedTasksOnDisplayZero()[packageName]
        if (escapedTaskId != null) {
            runCatching {
                movePackageTaskToDisplay(target, escapedTaskId, displayId)
            }.onSuccess {
                displaySizes[displayId]?.let {
                    resizeMirroredApp(displayId, it.width, it.height, it.density)
                }
                return
            }
        }
        launchPackageOnDisplay(target, displayId)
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

    private fun runCommand(vararg command: String): CommandResult {
        val process = ProcessBuilder(*command)
            .redirectErrorStream(true)
            .start()
        val outputFuture = commandReaders.submit<String> {
            process.inputStream.bufferedReader().use { it.readText() }.trim()
        }
        val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            outputFuture.cancel(true)
            error("指令逾時：${command.joinToString(" ")}")
        }
        val output = runCatching {
            outputFuture.get(2, TimeUnit.SECONDS)
        }.getOrDefault("")
        return CommandResult(
            exitCode = process.exitValue(),
            output = output,
        )
    }

    override fun destroy() {
        mirroredDisplays.values.forEach(VirtualDisplay::release)
        mirroredDisplays.clear()
        mirroredTargets.clear()
        displaySizes.clear()
        commandReaders.shutdownNow()
        Process.killProcess(Process.myPid())
    }

    private data class CommandResult(
        val exitCode: Int,
        val output: String,
    )

    private data class DisplaySize(
        val width: Int,
        val height: Int,
        val density: Int,
    )

    companion object {
        private const val CMD = "/system/bin/cmd"
        private const val PER_USER_RANGE = 100_000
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
