package com.slauncher.dual

import android.content.Intent
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.view.PixelCopy
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt

private const val MIN_SPLIT = 0.25f
private const val MAX_SPLIT = 0.75f
private const val DEFAULT_SPLIT = 0.7f
private const val CENTER_BAR_WIDTH_DP = 68
private const val DIVIDER_WIDTH_DP = 5
private const val VIDEO_ASPECT_RATIO = 16f / 9f
private const val SIDEBAR_AUTO_HIDE_MS = 5_000L

private fun calculateVideoSplitFraction(
    containerWidth: Int,
    containerHeight: Int,
    dividerWidth: Int,
): Float {
    val weightedWidth = (containerWidth - dividerWidth).coerceAtLeast(1)
    return (containerHeight * VIDEO_ASPECT_RATIO / weightedWidth)
        .coerceIn(MIN_SPLIT, MAX_SPLIT)
}

private fun snapSplitFraction(value: Float, largeLeftSplit: Float): Float =
    listOf(largeLeftSplit, 1f - largeLeftSplit)
        .minBy { kotlin.math.abs(it - value) }

private fun mirroredDisplaySize(viewWidth: Int, viewHeight: Int): Pair<Int, Int> {
    if (viewWidth <= 0 || viewHeight <= 0) return 1 to 1
    return if (viewWidth.toFloat() / viewHeight >= 1.5f) {
        (viewHeight * VIDEO_ASPECT_RATIO).roundToInt() to viewHeight
    } else {
        viewWidth to viewWidth
    }
}

private fun candidateDisplaySizes(viewWidth: Int, viewHeight: Int): List<Pair<Int, Int>> {
    val full = mirroredDisplaySize(viewWidth, viewHeight)
    return listOf(full)
}

private fun hasSolidBlackBorder(bitmap: android.graphics.Bitmap): Boolean {
    fun dark(x: Int, y: Int): Boolean {
        val pixel = bitmap.getPixel(x, y)
        return android.graphics.Color.red(pixel) < 12 &&
            android.graphics.Color.green(pixel) < 12 &&
            android.graphics.Color.blue(pixel) < 12
    }
    fun darkColumn(x: Int): Boolean =
        (0 until 8).count { sample ->
            dark(x, bitmap.height * (sample + 1) / 9)
        } >= 7
    fun darkRow(y: Int): Boolean =
        (0 until 8).count { sample ->
            dark(bitmap.width * (sample + 1) / 9, y)
        } >= 7

    val minWidth = (bitmap.width / 20).coerceAtLeast(4)
    val minHeight = (bitmap.height / 20).coerceAtLeast(4)
    val left = (0 until bitmap.width / 3).takeWhile(::darkColumn).count()
    val right = (0 until bitmap.width / 3).takeWhile { darkColumn(bitmap.width - 1 - it) }.count()
    val top = (0 until bitmap.height / 3).takeWhile(::darkRow).count()
    val bottom = (0 until bitmap.height / 3).takeWhile { darkRow(bitmap.height - 1 - it) }.count()
    return maxOf(left, right) >= minWidth || maxOf(top, bottom) >= minHeight
}

class MainActivity : ComponentActivity() {
    private lateinit var repository: LauncherRepository
    private var privilegedService: IShizukuLauncherService? = null
    private var shizukuReady by mutableStateOf(false)
    private var shizukuPermissionRequested = false
    private var shizukuLaunchAttempted = false
    private var homeSettingsOpened = false
    private var bindingShizuku = false
    private var overlayCommand by mutableStateOf<String?>(null)
    private var overlayCommandToken by mutableIntStateOf(0)
    private var launcherForegroundToken by mutableIntStateOf(0)
    private var overlayPermissionRequested = false
    private var explicitFullscreen = false
    private var recoverAfterExplicitFullscreen = false
    private var recoverAfterUnexpectedPause = false
    private var bootSequencePending = false
    private var bootSequenceRunning = false
    private var bootSequenceCompleted = false
    private val recoveryHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val recoverLauncher = Runnable {
        val escapedApp = runCatching {
            privilegedService?.hasEscapedMirroredApp() == true
        }.getOrDefault(false)
        if (!explicitFullscreen && !isFinishing && escapedApp) {
            recoverAfterUnexpectedPause = true
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            privilegedService = IShizukuLauncherService.Stub.asInterface(service)
            bindingShizuku = false
            shizukuReady = privilegedService != null
            requestHomeRoleIfNeeded()
            showMessage("Shizuku 連線完成，工作區已就緒")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            privilegedService = null
            bindingShizuku = false
            shizukuReady = false
        }
    }

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST &&
                grantResult == PackageManager.PERMISSION_GRANTED
            ) {
                bindShizukuService()
            } else if (requestCode == SHIZUKU_PERMISSION_REQUEST) {
                showMessage("需要允許 Shizuku 權限才能使用 privileged 分屏")
            }
        }

    private val binderReceivedListener =
        Shizuku.OnBinderReceivedListener {
            autoConnectShizuku()
        }

    private val binderDeadListener =
        Shizuku.OnBinderDeadListener {
            privilegedService = null
            bindingShizuku = false
            shizukuReady = false
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        repository = LauncherRepository(applicationContext)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListener(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        bootSequencePending = intent.getBooleanExtra(EXTRA_BOOT_SEQUENCE, false)
        handleOverlayCommand(intent)

        setContent {
            SLauncherTheme {
                LauncherScreen(
                    repository = repository,
                    shizukuReady = shizukuReady,
                    shizukuService = if (shizukuReady) privilegedService else null,
                    overlayCommand = overlayCommand,
                    overlayCommandToken = overlayCommandToken,
                    launcherForegroundToken = launcherForegroundToken,
                    onOpenFullscreen = ::openAppFullscreen,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        launcherVisible = true
        launcherForegroundToken++
        LauncherOverlayService.notifyVisibility(this)
        autoConnectShizuku()
    }

    override fun onResume() {
        super.onResume()
        ensureOverlayPermission()
        recoveryHandler.removeCallbacks(recoverLauncher)
        if (recoverAfterUnexpectedPause || recoverAfterExplicitFullscreen) {
            val unexpectedEscape = recoverAfterUnexpectedPause
            recoverAfterUnexpectedPause = false
            recoverAfterExplicitFullscreen = false
            runCatching {
                privilegedService?.recoverMirroredApps(unexpectedEscape)
            }
            if (unexpectedEscape) {
                showMessage("App 不支援目前小框，已停止；放大框後按 Refresh")
            }
        }
        explicitFullscreen = false
        startBootSequenceIfNeeded()
    }

    override fun onStop() {
        launcherVisible = false
        LauncherOverlayService.notifyVisibility(this)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_BOOT_SEQUENCE, false)) {
            bootSequencePending = true
            bootSequenceCompleted = false
            startBootSequenceIfNeeded()
        }
        handleOverlayCommand(intent)
    }

    override fun onPause() {
        super.onPause()
        if (!explicitFullscreen) {
            recoveryHandler.postDelayed(recoverLauncher, 350L)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        recoveryHandler.removeCallbacks(recoverLauncher)
        recoveryHandler.removeCallbacksAndMessages(null)
        runCatching {
            if (privilegedService != null || bindingShizuku) {
                Shizuku.unbindUserService(serviceArgs(), serviceConnection, true)
            }
        }
        super.onDestroy()
    }

    private fun enableShizuku() {
        if (!Shizuku.pingBinder()) {
            packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.let { intent ->
                explicitFullscreen = true
                startActivity(intent)
            } ?: showMessage("請先安裝並啟動 Shizuku")
            return
        }

        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            shizukuPermissionRequested = true
            explicitFullscreen = true
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST)
            return
        }

        bindShizukuService()
    }

    private fun autoConnectShizuku() {
        if (!Shizuku.pingBinder()) {
            if (!shizukuLaunchAttempted) {
                shizukuLaunchAttempted = true
                enableShizuku()
            }
            return
        }
        if (privilegedService != null) return
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindShizukuService()
        } else if (!shizukuPermissionRequested) {
            shizukuPermissionRequested = true
            explicitFullscreen = true
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST)
        }
    }

    private fun bindShizukuService() {
        if (privilegedService != null || bindingShizuku) return
        bindingShizuku = true
        runCatching {
            Shizuku.bindUserService(serviceArgs(), serviceConnection)
        }.onFailure {
            bindingShizuku = false
            shizukuReady = false
            showMessage("Shizuku 服務連線失敗，請重新啟動 Shizuku")
        }
    }

    private fun serviceArgs(): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(
            ComponentName(this, ShizukuLauncherService::class.java),
        ).daemon(false)
            .processNameSuffix("launcher")
            .version(12)

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun startBootSequenceIfNeeded() {
        if (!bootSequencePending || bootSequenceRunning || bootSequenceCompleted) return
        bootSequencePending = false
        bootSequenceRunning = true
        recoveryHandler.postDelayed(
            {
                val apps = repository.loadApps()
                val bootApps = repository.bootApps().mapNotNull { id ->
                    apps.firstOrNull { app ->
                        app.id == id || app.packageName == id
                    }
                }
                if (bootApps.isEmpty()) {
                    bootSequenceRunning = false
                    bootSequenceCompleted = true
                    return@postDelayed
                }
                fun launchNext(index: Int) {
                    if (index >= bootApps.size) {
                        bootSequenceRunning = false
                        bootSequenceCompleted = true
                        return
                    }
                    val app = bootApps[index]
                    explicitFullscreen = true
                    val launched = repository.getLaunchIntent(app)?.let { launchIntent ->
                        runCatching { startActivity(launchIntent) }.isSuccess
                    } == true
                    if (!launched) {
                        explicitFullscreen = false
                        showMessage("無法在開機時啟動 ${app.label}")
                        recoveryHandler.post {
                            launchNext(index + 1)
                        }
                        return
                    }
                    recoveryHandler.postDelayed(
                        {
                            startActivity(
                                Intent(this@MainActivity, MainActivity::class.java)
                                    .addFlags(
                                        Intent.FLAG_ACTIVITY_NEW_TASK or
                                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                                    ),
                            )
                            recoveryHandler.postDelayed(
                                { launchNext(index + 1) },
                                BOOT_SEQUENCE_INITIAL_DELAY_MS,
                            )
                        },
                        BOOT_APP_STARTUP_DELAY_MS,
                    )
                }
                launchNext(0)
            },
            BOOT_SEQUENCE_INITIAL_DELAY_MS,
        )
    }

    private fun ensureOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            LauncherOverlayService.ensureRunning(this)
            return
        }
        if (overlayPermissionRequested) return
        overlayPermissionRequested = true
        showMessage("請允許 SLauncher 顯示在其他 App 上方")
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun handleOverlayCommand(intent: Intent?) {
        val command = intent?.getStringExtra(EXTRA_OVERLAY_COMMAND) ?: return
        overlayCommand = command
        overlayCommandToken++
    }

    private fun openAppFullscreen(app: InstalledApp) {
        explicitFullscreen = true
        recoverAfterExplicitFullscreen = true
        privilegedService?.let { service ->
            val result = runCatching { service.launchFullscreenApp(app.id) }
                .getOrElse {
                    explicitFullscreen = false
                    recoverAfterExplicitFullscreen = false
                    privilegedService = null
                    shizukuReady = false
                    "Shizuku 已斷線，請重新連線後再試"
                }
            showMessage(result)
            return
        }
        val intent = repository.getLaunchIntent(app)
        if (intent == null) {
            explicitFullscreen = false
            recoverAfterExplicitFullscreen = false
            showMessage("找不到 ${app.label} 啟動入口")
            return
        }
        runCatching { startActivity(intent) }
            .onFailure {
                explicitFullscreen = false
                recoverAfterExplicitFullscreen = false
                showMessage("無法全螢幕開啟 ${app.label}")
            }
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun requestHomeRoleIfNeeded() {
        val roleManager = getSystemService(RoleManager::class.java) ?: return
        if (roleManager.isRoleHeld(RoleManager.ROLE_HOME) || homeSettingsOpened) {
            return
        }
        homeSettingsOpened = true
        val openedHomeSettings = runCatching {
            explicitFullscreen = true
            startActivity(
                Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.isSuccess
        if (openedHomeSettings) return
        if (!roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) return
        explicitFullscreen = true
        runCatching {
            startActivity(roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME))
        }
    }

    companion object {
        private const val SHIZUKU_PERMISSION_REQUEST = 1407
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val BOOT_SEQUENCE_INITIAL_DELAY_MS = 1_500L
        private const val BOOT_APP_STARTUP_DELAY_MS = 5_000L
        internal const val EXTRA_OVERLAY_COMMAND = "overlay_command"
        internal const val EXTRA_BOOT_SEQUENCE = "boot_sequence"
        internal const val COMMAND_REFRESH_LEFT = "refresh_left"
        internal const val COMMAND_REFRESH_RIGHT = "refresh_right"
        internal const val COMMAND_TOGGLE_PANES = "toggle_panes"
        internal const val COMMAND_LAUNCH_PREFIX = "launch:"
        private var launcherVisible = false

        internal fun isLauncherVisible(): Boolean = launcherVisible
    }
}

@Composable
@OptIn(ExperimentalComposeUiApi::class)
private fun LauncherScreen(
    repository: LauncherRepository,
    shizukuReady: Boolean,
    shizukuService: IShizukuLauncherService?,
    overlayCommand: String?,
    overlayCommandToken: Int,
    launcherForegroundToken: Int,
    onOpenFullscreen: (InstalledApp) -> Unit,
) {
    val uiContext = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current
    val centerBarWidth = CENTER_BAR_WIDTH_DP.dp
    val dividerWidth = DIVIDER_WIDTH_DP.dp
    val dividerWidthPx = with(density) { dividerWidth.roundToPx() }
    val wifiConnected = rememberWifiConnected()
    var apps by remember { mutableStateOf(emptyList<InstalledApp>()) }
    var leftApp by remember { mutableStateOf<InstalledApp?>(null) }
    var rightApp by remember { mutableStateOf<InstalledApp?>(null) }
    var splitFraction by remember { mutableFloatStateOf(DEFAULT_SPLIT) }
    var largeLeftSplit by remember { mutableFloatStateOf(DEFAULT_SPLIT) }
    var largePaneOnLeft by remember { mutableStateOf(true) }
    var dividerPressed by remember { mutableStateOf(false) }
    var leftRefreshToken by remember { mutableIntStateOf(0) }
    var rightRefreshToken by remember { mutableIntStateOf(0) }
    var panesWidth by remember { mutableIntStateOf(1) }
    var sidebarVisible by remember { mutableStateOf(true) }
    var sidebarInteractionToken by remember { mutableIntStateOf(0) }
    var selectingSide by remember { mutableStateOf<Side?>(null) }
    var selectingShortcut by remember { mutableStateOf<Int?>(null) }
    var drawerOpen by remember { mutableStateOf(false) }
    var bootAppIds by remember { mutableStateOf(listOf<String>()) }
    var shortcutOne by remember { mutableStateOf<InstalledApp?>(null) }
    var shortcutTwo by remember { mutableStateOf<InstalledApp?>(null) }
    var shortcutThree by remember { mutableStateOf<InstalledApp?>(null) }
    var shortcutSix by remember { mutableStateOf<InstalledApp?>(null) }
    var shortcutSeven by remember { mutableStateOf<InstalledApp?>(null) }
    var shortcutEight by remember { mutableStateOf<InstalledApp?>(null) }
    var initialRefreshDone by remember { mutableStateOf(false) }

    fun setLargePaneOnLeft(value: Boolean) {
        largePaneOnLeft = value
        splitFraction = if (value) largeLeftSplit else 1f - largeLeftSplit
    }

    fun launchPaneApp(side: Side, app: InstalledApp) {
        when (side) {
            Side.LEFT -> leftApp = app
            Side.RIGHT -> rightApp = app
        }
        repository.savePackage(side, app.id)
    }

    fun toggleLargePane() {
        setLargePaneOnLeft(!largePaneOnLeft)
    }

    fun swapPanesAndApps() {
        val previousLeftApp = leftApp
        leftApp = rightApp
        rightApp = previousLeftApp
        leftApp?.let { repository.savePackage(Side.LEFT, it.id) }
            ?: repository.clearPackage(Side.LEFT)
        rightApp?.let { repository.savePackage(Side.RIGHT, it.id) }
            ?: repository.clearPackage(Side.RIGHT)
        toggleLargePane()
    }

    LaunchedEffect(
        sidebarVisible,
        sidebarInteractionToken,
        selectingSide,
        selectingShortcut,
        drawerOpen,
    ) {
        if (
            sidebarVisible &&
            selectingSide == null &&
            selectingShortcut == null &&
            !drawerOpen
        ) {
            delay(SIDEBAR_AUTO_HIDE_MS)
            sidebarVisible = false
        }
    }

    var handledOverlayCommandToken by remember { mutableIntStateOf(-1) }
    LaunchedEffect(overlayCommandToken, overlayCommand, apps, shizukuService) {
        if (
            overlayCommandToken == 0 ||
            overlayCommandToken == handledOverlayCommandToken ||
            shizukuService == null
        ) {
            return@LaunchedEffect
        }
        handledOverlayCommandToken = overlayCommandToken
        when (overlayCommand) {
            MainActivity.COMMAND_REFRESH_LEFT -> leftRefreshToken++
            MainActivity.COMMAND_REFRESH_RIGHT -> rightRefreshToken++
            MainActivity.COMMAND_TOGGLE_PANES -> setLargePaneOnLeft(!largePaneOnLeft)
            else -> overlayCommand
                ?.takeIf { it.startsWith(MainActivity.COMMAND_LAUNCH_PREFIX) }
                ?.removePrefix(MainActivity.COMMAND_LAUNCH_PREFIX)
                ?.let { appId -> apps.firstOrNull { app -> app.id == appId } }
                ?.let(onOpenFullscreen)
        }
    }

    LaunchedEffect(shizukuService, leftApp, rightApp, launcherForegroundToken) {
        if (
            initialRefreshDone ||
            shizukuService == null ||
            !MainActivity.isLauncherVisible() ||
            (if (largePaneOnLeft) rightApp else leftApp) == null
        ) {
            return@LaunchedEffect
        }
        delay(5_000)
        if (!MainActivity.isLauncherVisible()) return@LaunchedEffect
        initialRefreshDone = true
        if (largePaneOnLeft) {
            rightRefreshToken++
        } else {
            leftRefreshToken++
        }
    }

    LaunchedEffect(repository) {
        apps = repository.loadApps()
        leftApp = apps.firstOrNull { it.id == repository.savedPackage(Side.LEFT) }
            ?: apps.firstOrNull { it.packageName == repository.savedPackage(Side.LEFT) }
        rightApp = apps.firstOrNull { it.id == repository.savedPackage(Side.RIGHT) }
            ?: apps.firstOrNull { it.packageName == repository.savedPackage(Side.RIGHT) }
        splitFraction = DEFAULT_SPLIT
        largeLeftSplit = DEFAULT_SPLIT
        largePaneOnLeft = true
        repository.saveSplitFraction(splitFraction)
        shortcutOne = apps.firstOrNull { it.id == repository.shortcutApp(1) }
        shortcutTwo = apps.firstOrNull { it.id == repository.shortcutApp(2) }
        shortcutThree = apps.firstOrNull { it.id == repository.shortcutApp(3) }
        shortcutSix = apps.firstOrNull { it.id == repository.shortcutApp(6) }
        shortcutSeven = apps.firstOrNull { it.id == repository.shortcutApp(7) }
        shortcutEight = apps.firstOrNull { it.id == repository.shortcutApp(8) }
        bootAppIds = repository.bootApps()
        if (
            shortcutOne == null &&
            shortcutTwo == null &&
            shortcutThree == null &&
            leftApp != null
        ) {
            shortcutOne = leftApp
            repository.saveShortcutApp(1, leftApp!!.id)
        }

        if (
            shortcutSix == null &&
            shortcutSeven == null &&
            shortcutEight == null &&
            rightApp != null
        ) {
            shortcutSix = rightApp
            repository.saveShortcutApp(6, rightApp!!.id)
        }
        if (leftApp?.id == rightApp?.id && leftApp != null) {
            rightApp = listOf(shortcutSix, shortcutSeven, shortcutEight)
                .firstOrNull { it != null && it.id != leftApp?.id }
            rightApp?.let { repository.savePackage(Side.RIGHT, it.id) }
                ?: repository.clearPackage(Side.RIGHT)
        }
    }

    LaunchedEffect(selectingSide, selectingShortcut, drawerOpen, repository) {
        if (selectingSide != null || selectingShortcut != null || drawerOpen) {
            apps = repository.loadApps()
        }
    }

    if (selectingSide != null || selectingShortcut != null || drawerOpen) {
        AppPicker(
            title = if (drawerOpen) {
                "App Drawer"
            } else if (selectingShortcut != null) {
                "選擇快捷 App ${selectingShortcut}"
            } else if (selectingSide == Side.LEFT) {
                "選擇左側 App"
            } else {
                "選擇右側 App"
            },
            apps = apps,
            bootAppIds = if (drawerOpen) bootAppIds else emptyList(),
            onToggleBootApp = if (drawerOpen) {
                { selected ->
                    if (bootAppIds.contains(selected.id)) {
                        bootAppIds = bootAppIds - selected.id
                        android.widget.Toast.makeText(
                            uiContext,
                            "已取消 ${selected.label} 開機自動啟動",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        bootAppIds = bootAppIds + selected.id
                        android.widget.Toast.makeText(
                            uiContext,
                            "已加入 ${selected.label}（目前共 ${bootAppIds.size} 個開機 App）",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    repository.saveBootApps(bootAppIds)
                }
            } else {
                null
            },
            onDismiss = {
                selectingSide = null
                selectingShortcut = null
                drawerOpen = false
            },
            onSelect = { selected ->
                if (drawerOpen) {
                    drawerOpen = false
                    onOpenFullscreen(selected)
                    return@AppPicker
                }
                selectingShortcut?.let { shortcut ->
                    repository.pipWarning(selected)?.let {
                        android.widget.Toast.makeText(
                            uiContext,
                            it,
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    }
                    val leftShortcut = shortcut in 1..3
                    val targetSide = if (leftShortcut) Side.LEFT else Side.RIGHT
                    val otherApp = if (targetSide == Side.LEFT) rightApp else leftApp
                    if (otherApp?.id == selected.id) {
                        val replacement = if (targetSide == Side.LEFT) {
                            listOf(shortcutSix, shortcutSeven, shortcutEight)
                                .firstOrNull { it != null && it.id != selected.id }
                        } else {
                            listOf(shortcutOne, shortcutTwo, shortcutThree)
                                .firstOrNull { it != null && it.id != selected.id }
                        }
                        if (replacement == null) {
                            android.widget.Toast.makeText(
                                uiContext,
                                "另一側沒有可切換的 App，請先設定另一個 slot",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                            return@AppPicker
                        }
                        if (targetSide == Side.LEFT) {
                            rightApp = replacement
                            repository.savePackage(Side.RIGHT, replacement.id)
                        } else {
                            leftApp = replacement
                            repository.savePackage(Side.LEFT, replacement.id)
                        }
                    }
                    when (shortcut) {
                        1 -> shortcutOne = selected
                        2 -> shortcutTwo = selected
                        3 -> shortcutThree = selected
                        6 -> shortcutSix = selected
                        7 -> shortcutSeven = selected
                        8 -> shortcutEight = selected
                    }
                    repository.saveShortcutApp(shortcut, selected.id)
                    if (targetSide == Side.LEFT) {
                        launchPaneApp(Side.LEFT, selected)
                    } else {
                        launchPaneApp(Side.RIGHT, selected)
                    }
                    selectingShortcut = null
                    return@AppPicker
                }
                val side = selectingSide ?: return@AppPicker
                repository.pipWarning(selected)?.let {
                    android.widget.Toast.makeText(
                        uiContext,
                        it,
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
                val duplicated = if (side == Side.LEFT) {
                    rightApp?.id == selected.id
                } else {
                    leftApp?.id == selected.id
                }
                if (duplicated) {
                    val replacement = if (side == Side.LEFT) {
                        listOf(shortcutSix, shortcutSeven, shortcutEight)
                            .firstOrNull { it != null && it.id != selected.id }
                    } else {
                        listOf(shortcutOne, shortcutTwo, shortcutThree)
                            .firstOrNull { it != null && it.id != selected.id }
                    }
                    if (replacement == null) {
                        android.widget.Toast.makeText(
                            uiContext,
                            "另一側沒有可切換的 App，請先設定另一個 slot",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                        return@AppPicker
                    }
                    if (side == Side.LEFT) {
                        rightApp = replacement
                        repository.savePackage(Side.RIGHT, replacement.id)
                    } else {
                        leftApp = replacement
                        repository.savePackage(Side.LEFT, replacement.id)
                    }
                }
                val previousPaneApp = if (side == Side.LEFT) leftApp else rightApp
                when (side) {
                    Side.LEFT -> {
                        val shortcutIndex = when {
                            shortcutOne?.id == selected.id ||
                                shortcutTwo?.id == selected.id ||
                            shortcutThree?.id == selected.id -> 0
                            shortcutOne == null -> 1
                            shortcutTwo == null -> 2
                            shortcutThree == null -> 3
                            shortcutOne?.id == previousPaneApp?.id -> 1
                            else -> 2
                        }
                        when (shortcutIndex) {
                            1 -> shortcutOne = selected
                            2 -> shortcutTwo = selected
                            3 -> shortcutThree = selected
                        }
                        if (shortcutIndex != 0) {
                            repository.saveShortcutApp(shortcutIndex, selected.id)
                        }
                        launchPaneApp(Side.LEFT, selected)
                    }
                    Side.RIGHT -> {
                        val shortcutIndex = when {
                            shortcutSix?.id == selected.id ||
                                shortcutSeven?.id == selected.id ||
                            shortcutEight?.id == selected.id -> 0
                            shortcutSix == null -> 6
                            shortcutSeven == null -> 7
                            shortcutEight == null -> 8
                            shortcutSix?.id == previousPaneApp?.id -> 6
                            else -> 7
                        }
                        when (shortcutIndex) {
                            6 -> shortcutSix = selected
                            7 -> shortcutSeven = selected
                            8 -> shortcutEight = selected
                        }
                        if (shortcutIndex != 0) {
                            repository.saveShortcutApp(shortcutIndex, selected.id)
                        }
                        launchPaneApp(Side.RIGHT, selected)
                    }
                }
                selectingSide = null
            },
        )
    }

    BackHandler(
        enabled = selectingSide != null ||
            selectingShortcut != null ||
            drawerOpen,
    ) {
        selectingSide = null
        selectingShortcut = null
        drawerOpen = false
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF090D17),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (sidebarVisible) {
                AppSidebar(
                    modifier = Modifier.zIndex(1f),
                    shortcutOne = shortcutOne,
                    shortcutTwo = shortcutTwo,
                    shortcutThree = shortcutThree,
                    shortcutSix = shortcutSix,
                    shortcutSeven = shortcutSeven,
                    shortcutEight = shortcutEight,
                    onInteraction = { sidebarInteractionToken++ },
                    onChooseShortcut = { selectingShortcut = it },
                    onActivateShortcut = { shortcut, selected ->
                    if (shortcut in 1..3) {
                        if (rightApp?.id == selected.id) {
                            val replacement = listOf(
                                shortcutSix, shortcutSeven, shortcutEight
                            )
                                .firstOrNull { it != null && it.id != selected.id }
                            if (replacement == null) {
                                android.widget.Toast.makeText(
                                    uiContext,
                                    "右側沒有其他 App 可切換",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                                return@AppSidebar
                            }
                            rightApp = replacement
                            repository.savePackage(Side.RIGHT, replacement.id)
                        }
                        launchPaneApp(Side.LEFT, selected)
                    } else if (leftApp?.id == selected.id) {
                        val replacement = listOf(
                            shortcutOne, shortcutTwo, shortcutThree
                        )
                            .firstOrNull { it != null && it.id != selected.id }
                        if (replacement == null) {
                            android.widget.Toast.makeText(
                                uiContext,
                                "左側沒有其他 App 可切換",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                            return@AppSidebar
                        }
                        leftApp = replacement
                        repository.savePackage(Side.LEFT, replacement.id)
                        launchPaneApp(Side.RIGHT, selected)
                    } else {
                        launchPaneApp(Side.RIGHT, selected)
                    }
                    },
                    onClearShortcut = { shortcut ->
                    val removed = when (shortcut) {
                        1 -> shortcutOne.also { shortcutOne = null }
                        2 -> shortcutTwo.also { shortcutTwo = null }
                        3 -> shortcutThree.also { shortcutThree = null }
                        6 -> shortcutSix.also { shortcutSix = null }
                        7 -> shortcutSeven.also { shortcutSeven = null }
                        8 -> shortcutEight.also { shortcutEight = null }
                        else -> null
                    }
                    repository.clearShortcutApp(shortcut)
                    val wasLeftShortcut = shortcut in 1..3
                    if (wasLeftShortcut && removed?.id == leftApp?.id) {
                        leftApp = shortcutOne ?: shortcutTwo ?: shortcutThree
                        leftApp?.let { repository.savePackage(Side.LEFT, it.id) }
                            ?: repository.clearPackage(Side.LEFT)
                    } else if (!wasLeftShortcut && removed?.id == rightApp?.id) {
                        rightApp = shortcutSix ?: shortcutSeven ?: shortcutEight
                        rightApp?.let { repository.savePackage(Side.RIGHT, it.id) }
                            ?: repository.clearPackage(Side.RIGHT)
                    }
                    },
                    onOpenDrawer = { drawerOpen = true },
                    onToggleLargePane = ::toggleLargePane,
                    onSwapPanesAndApps = ::swapPanesAndApps,
                    onRefreshLeft = {
                        leftRefreshToken++
                    },
                    onRefreshRight = {
                        rightRefreshToken++
                    },
                )
                }
                Column(
                modifier = Modifier
                    .fillMaxSize(),
            ) {
                if (!shizukuReady) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (wifiConnected) {
                                    "等待受信任 Wi‑Fi"
                                } else {
                                    "等待 Wi‑Fi"
                                },
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (wifiConnected) {
                                    "Wi‑Fi 已連線，等待 Shizuku 啟動"
                                } else {
                                    "連上 Wi‑Fi 後會自動繼續"
                                },
                                color = Color(0xFF94A3B8),
                                fontSize = 14.sp,
                            )
                        }

                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onSizeChanged {
                                panesWidth = it.width.coerceAtLeast(1)
                                largeLeftSplit = calculateVideoSplitFraction(
                                    containerWidth = panesWidth,
                                    containerHeight = it.height.coerceAtLeast(1),
                                    dividerWidth = 0,
                                )
                                splitFraction = if (largePaneOnLeft) {
                                    largeLeftSplit
                                } else {
                                    1f - largeLeftSplit
                                }
                            },
                    ) {
                        androidx.compose.runtime.key(
                            leftApp?.id ?: "empty-left",
                            shizukuService?.asBinder(),
                        ) {
                            AppPane(
                                title = "LEFT",
                                accent = Color(0xFF38BDF8),
                                app = leftApp,
                                modifier = Modifier.weight(splitFraction.coerceAtLeast(0.05f)),
                                onClick = { selectingSide = Side.LEFT },
                                shizukuService = shizukuService,
                                refreshToken = leftRefreshToken,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(0.dp)
                                .fillMaxHeight(),
                        )
                        androidx.compose.runtime.key(
                            rightApp?.id ?: "empty-right",
                            shizukuService?.asBinder(),
                        ) {
                            AppPane(
                                title = "RIGHT",
                                accent = Color(0xFFF97316),
                                app = rightApp,
                                modifier = Modifier.weight(
                                    (1f - splitFraction).coerceAtLeast(0.05f),
                                ),
                                onClick = { selectingSide = Side.RIGHT },
                                shizukuService = shizukuService,
                                refreshToken = rightRefreshToken,
                            )
                        }
                    }
                }
            }
            }
            Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (panesWidth * splitFraction).toInt() -
                            dividerWidthPx / 2,
                        0,
                    )
                }
                .width(dividerWidth)
                .fillMaxHeight()
                .background(
                    if (dividerPressed) Color(0xFF38BDF8) else Color(0x66FFFFFF),
                )
                .pointerInteropFilter { event ->
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> dividerPressed = true
                        android.view.MotionEvent.ACTION_UP,
                        android.view.MotionEvent.ACTION_CANCEL,
                        -> dividerPressed = false
                    }
                    false
                }
                .pointerInput(panesWidth, largeLeftSplit) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            splitFraction = (
                                splitFraction +
                                    dragAmount / panesWidth.coerceAtLeast(1).toFloat()
                            ).coerceIn(MIN_SPLIT, MAX_SPLIT)
                        },
                        onDragEnd = {
                            dividerPressed = false
                            splitFraction = snapSplitFraction(
                                splitFraction,
                                largeLeftSplit,
                            )
                            largePaneOnLeft = splitFraction >= 0.5f
                        },
                        onDragCancel = {
                            dividerPressed = false
                            splitFraction = snapSplitFraction(
                                splitFraction,
                                largeLeftSplit,
                            )
                            largePaneOnLeft = splitFraction >= 0.5f
                        },
                    )
                }
                .zIndex(2f),
            )
            if (!sidebarVisible) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(24.dp)
                        .fillMaxHeight()
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, dragAmount ->
                                if (dragAmount > 0) {
                                    sidebarVisible = true
                                    change.consume()
                                }
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun rememberWifiConnected(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    val connectivityManager = remember(context) {
        context.getSystemService(ConnectivityManager::class.java)
    }
    val hasWifi = remember {
        mutableStateOf(
            connectivityManager.activeNetwork?.let { network ->
                connectivityManager.getNetworkCapabilities(network)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            } == true,
        )
    }
    DisposableEffect(connectivityManager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val capabilities = connectivityManager.getNetworkCapabilities(network)
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                    hasWifi.value = true
                }
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    hasWifi.value = true
                }
            }

            override fun onLost(network: Network) {
                hasWifi.value = connectivityManager.activeNetwork?.let { active ->
                    connectivityManager.getNetworkCapabilities(active)
                        ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                } == true
            }
        }
        connectivityManager.registerNetworkCallback(
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build(),
            callback,
        )
        onDispose {
            runCatching { connectivityManager.unregisterNetworkCallback(callback) }
        }
    }
    return hasWifi.value
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun AppSidebar(
    modifier: Modifier = Modifier,
    shortcutOne: InstalledApp?,
    shortcutTwo: InstalledApp?,
    shortcutThree: InstalledApp?,
    shortcutSix: InstalledApp?,
    shortcutSeven: InstalledApp?,
    shortcutEight: InstalledApp?,
    onInteraction: () -> Unit,
    onChooseShortcut: (Int) -> Unit,
    onActivateShortcut: (Int, InstalledApp) -> Unit,
    onClearShortcut: (Int) -> Unit,
    onOpenDrawer: () -> Unit,
    onToggleLargePane: () -> Unit,
    onSwapPanesAndApps: () -> Unit,
    onRefreshLeft: () -> Unit,
    onRefreshRight: () -> Unit,
) {
    val drawerInteractionSource = remember { MutableInteractionSource() }
    val toggleInteractionSource = remember { MutableInteractionSource() }
    val leftRefreshInteractionSource = remember { MutableInteractionSource() }
    val rightRefreshInteractionSource = remember { MutableInteractionSource() }
    val drawerPressed by drawerInteractionSource.collectIsPressedAsState()
    val togglePressed by toggleInteractionSource.collectIsPressedAsState()
    val leftRefreshPressed by leftRefreshInteractionSource.collectIsPressedAsState()
    val rightRefreshPressed by rightRefreshInteractionSource.collectIsPressedAsState()

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .width(CENTER_BAR_WIDTH_DP.dp)
                .background(Color(0xFF0C1320))
                .padding(horizontal = 7.dp, vertical = 8.dp)
                .pointerInteropFilter {
                    if (it.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                        onInteraction()
                    }
                    false
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (leftRefreshPressed) Color(0xFF334155) else Color(0xFF1E293B),
                )
                .clickable(
                    interactionSource = leftRefreshInteractionSource,
                    indication = null,
                    onClick = onRefreshLeft,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text("↻", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        SidebarAppSlot(
            app = shortcutOne,
            accent = Color(0xFF38BDF8),
            onChoose = { onChooseShortcut(1) },
            onClear = { onClearShortcut(1) },
            onActivate = { onActivateShortcut(1, it) },
        )
        SidebarAppSlot(
            app = shortcutTwo,
            accent = Color(0xFF38BDF8),
            onChoose = { onChooseShortcut(2) },
            onClear = { onClearShortcut(2) },
            onActivate = { onActivateShortcut(2, it) },
        )
        SidebarAppSlot(
            app = shortcutThree,
            accent = Color(0xFF38BDF8),
            onChoose = { onChooseShortcut(3) },
            onClear = { onClearShortcut(3) },
            onActivate = { onActivateShortcut(3, it) },
        )
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (drawerPressed) Color(0xFF334155) else Color(0xFF1E293B),
                )
                .clickable(
                    interactionSource = drawerInteractionSource,
                    indication = null,
                    onClick = onOpenDrawer,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.White),
            )
        }
        FullscreenButton(
            pressed = togglePressed,
            interactionSource = toggleInteractionSource,
            accent = Color.White,
            onClick = onToggleLargePane,
            onLongClick = onSwapPanesAndApps,
        )
        SidebarAppSlot(
            app = shortcutSix,
            accent = Color(0xFFF97316),
            onChoose = { onChooseShortcut(6) },
            onClear = { onClearShortcut(6) },
            onActivate = { onActivateShortcut(6, it) },
        )
        SidebarAppSlot(
            app = shortcutSeven,
            accent = Color(0xFFF97316),
            onChoose = { onChooseShortcut(7) },
            onClear = { onClearShortcut(7) },
            onActivate = { onActivateShortcut(7, it) },
        )
        SidebarAppSlot(
            app = shortcutEight,
            accent = Color(0xFFF97316),
            onChoose = { onChooseShortcut(8) },
            onClear = { onClearShortcut(8) },
            onActivate = { onActivateShortcut(8, it) },
        )
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (rightRefreshPressed) Color(0xFF7C2D12) else Color(0xFF1E293B),
                )
                .clickable(
                    interactionSource = rightRefreshInteractionSource,
                    indication = null,
                    onClick = onRefreshRight,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text("↻", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun FullscreenButton(
    pressed: Boolean,
    interactionSource: MutableInteractionSource,
    accent: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) accent.copy(alpha = 0.35f) else Color(0xFF1E293B))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text("⇄", color = accent, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun SidebarAppSlot(
    app: InstalledApp?,
    accent: Color,
    onChoose: () -> Unit,
    onClear: () -> Unit,
    onActivate: (InstalledApp) -> Unit,
) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (app == null) accent.copy(alpha = 0.16f) else Color(0xFF172033))
            .then(
                if (app == null) {
                    Modifier.clickable(onClick = onChoose)
                } else {
                    Modifier.combinedClickable(
                        onClick = { onActivate(app) },
                        onLongClick = onClear,
                    )
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (app == null) {
            Text("+", color = accent, fontSize = 18.sp, fontWeight = FontWeight.Light)
        } else {
            AppIcon(app = app, size = 36)
        }
    }
}

@Composable
private fun AppPane(
    title: String,
    accent: Color,
    app: InstalledApp?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    shizukuService: IShizukuLauncherService?,
    refreshToken: Int,
) {
    val mirroredApp = app?.takeIf { shizukuService != null }
    val mirrored = mirroredApp != null
    Card(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(24.dp))
            .then(
                if (shizukuService != null && app != null) Modifier
                else Modifier.clickable(onClick = onClick),
            ),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
        border = androidx.compose.foundation.BorderStroke(
            if (mirrored) 1.dp else 2.dp,
            accent.copy(alpha = if (mirrored) 0.2f else 0.65f),
        ),
    ) {
        if (mirrored) {
            MirroredAppSurface(
                app = mirroredApp!!,
                service = shizukuService!!,
                modifier = Modifier.fillMaxSize(),
                refreshToken = refreshToken,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onClick),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        color = accent,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 2.sp,
                    )
                    Text(
                        text = "點此選擇",
                        color = Color(0xFF94A3B8),
                        fontSize = 14.sp,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (app == null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(92.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(accent.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("+", color = accent, fontSize = 48.sp, fontWeight = FontWeight.Light)
                            }
                            Spacer(Modifier.height(18.dp))
                            Text(
                                text = "尚未選擇 App",
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "從已安裝 App 清單選擇",
                                color = Color(0xFF94A3B8),
                                fontSize = 15.sp,
                            )
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AppIcon(app = app, size = 92)
                            Spacer(Modifier.height(18.dp))
                            Text(
                                text = app.label,
                                color = Color.White,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = app.packageName,
                                color = Color(0xFF94A3B8),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "連接 Shizuku 後即會顯示於此框",
                                color = Color(0xFFFBBF24),
                                fontSize = 14.sp,
                            )
                        }
                    }
                }

                Text(
                    text = "連接 Shizuku 後可使用框內 Virtual Display；未連線時按原生分屏。",
                    color = Color(0xFF64748B),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
@Suppress("ClickableViewAccessibility")
private fun MirroredAppSurface(
    app: InstalledApp,
    service: IShizukuLauncherService,
    modifier: Modifier = Modifier,
    refreshToken: Int,
) {
    var message by remember(app.packageName, service) { mutableStateOf("正在建立 App 畫面…") }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        factory = { context ->
            val surfaceView = object : android.view.SurfaceView(context) {
                var onViewSizeChanged: ((Int, Int) -> Unit)? = null

                override fun performClick(): Boolean {
                    super.performClick()
                    return true
                }

                override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                    super.onSizeChanged(w, h, oldw, oldh)
                    onViewSizeChanged?.invoke(w, h)
                }
            }.apply {
                isClickable = true
            }
            var displayId = -1
            var displayCandidates = emptyList<Pair<Int, Int>>()
            var candidateIndex = 0
            var surfaceGeneration = 0
            var startPending = false
            val worker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
            var resizeTask: java.util.concurrent.ScheduledFuture<*>? = null
            val handle = MirrorRefreshHandle()
            fun targetDisplaySize(): Pair<Int, Int> =
                displayCandidates.getOrElse(candidateIndex) {
                    mirroredDisplaySize(surfaceView.width, surfaceView.height)
                }
            fun setCandidates(width: Int, height: Int) {
                displayCandidates = candidateDisplaySizes(width, height)
                candidateIndex = 0
                val displaySize = targetDisplaySize()
                surfaceView.holder.setFixedSize(displaySize.first, displaySize.second)
            }
            fun checkForBlackBorders() {
                if (displayId < 0 || !surfaceView.holder.surface.isValid) return
                surfaceView.postDelayed({
                    if (displayId < 0 || !surfaceView.holder.surface.isValid) {
                        return@postDelayed
                    }
                    val bitmap = android.graphics.Bitmap.createBitmap(
                        surfaceView.width.coerceAtLeast(1),
                        surfaceView.height.coerceAtLeast(1),
                        android.graphics.Bitmap.Config.ARGB_8888,
                    )
                    runCatching {
                        PixelCopy.request(
                            surfaceView,
                            bitmap,
                            { result ->
                                val shouldTryNext = result == PixelCopy.SUCCESS &&
                                    hasSolidBlackBorder(bitmap) &&
                                    candidateIndex + 1 < displayCandidates.size
                                bitmap.recycle()
                                if (shouldTryNext) {
                                    candidateIndex++
                                    val next = targetDisplaySize()
                                    surfaceView.post {
                                        surfaceView.holder.setFixedSize(next.first, next.second)
                                    }
                                    worker.execute {
                                        runCatching {
                                            service.resizeMirroredApp(
                                                displayId,
                                                next.first,
                                                next.second,
                                                context.resources.displayMetrics.densityDpi,
                                            )
                                        }
                                    }
                                    checkForBlackBorders()
                                }
                            },
                            android.os.Handler(android.os.Looper.getMainLooper()),
                        )
                    }.onFailure { bitmap.recycle() }
                }, 900L)
            }
            surfaceView.onViewSizeChanged = { width, height ->
                setCandidates(width, height)
                if (displayId >= 0) {
                    val displaySize = targetDisplaySize()
                    worker.execute {
                        runCatching {
                            service.resizeMirroredApp(
                                displayId,
                                displaySize.first,
                                displaySize.second,
                                context.resources.displayMetrics.densityDpi,
                            )
                        }
                    }
                    checkForBlackBorders()
                }
            }
            handle.refresh = {
                if (displayId >= 0 && surfaceView.holder.surface.isValid) {
                    worker.execute {
                        val refreshed = runCatching {
                            val displaySize = targetDisplaySize()
                            service.restartMirroredApp(
                                displayId,
                                surfaceView.holder.surface,
                                displaySize.first,
                                displaySize.second,
                                context.resources.displayMetrics.densityDpi,
                            )
                        }.getOrNull()
                        if (refreshed != null) {
                            surfaceView.post {
                                displayId = refreshed
                                checkForBlackBorders()
                            }
                        }
                    }
                }
            }
            handle.release = Runnable {
                surfaceGeneration++
                resizeTask?.cancel(false)
                if (displayId >= 0) {
                    runCatching { service.detachMirroredSurface(displayId) }
                }
                displayId = -1
                worker.shutdownNow()
            }
            surfaceView.tag = handle

            fun startMirror(
                holder: android.view.SurfaceHolder,
                width: Int,
                height: Int,
            ) {
                if (startPending || displayId >= 0 || width <= 0 || height <= 0) return
                startPending = true
                val generation = surfaceGeneration
                if (displayCandidates.isEmpty()) {
                    setCandidates(width, height)
                }
                worker.execute {
                    val displaySize = targetDisplaySize()
                    val result = runCatching {
                        service.startMirroredApp(
                            holder.surface,
                            app.id,
                            displaySize.first,
                            displaySize.second,
                            context.resources.displayMetrics.densityDpi,
                        )
                    }
                    val createdDisplayId = result.getOrNull()
                    startPending = false
                    if (generation != surfaceGeneration) {
                        if (createdDisplayId != null) {
                            runCatching { service.releaseMirroredApp(createdDisplayId) }
                        }
                        if (holder.surface.isValid) {
                            surfaceView.post {
                                startMirror(
                                    surfaceView.holder,
                                    surfaceView.width,
                                    surfaceView.height,
                                )
                            }
                        }
                        return@execute
                    }
                    surfaceView.post {
                        if (createdDisplayId != null) {
                            displayId = createdDisplayId
                            message = "觸控已連接 virtual display $displayId"
                        } else {
                            message = "框內畫面啟動失敗：${result.exceptionOrNull()?.message.orEmpty()}"
                        }
                        if (createdDisplayId != null) {
                            checkForBlackBorders()
                        }
                    }
                }
            }

            surfaceView.holder.addCallback(object : android.view.SurfaceHolder.Callback {
                override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                    surfaceGeneration++
                    if (displayId >= 0) {
                        worker.execute {
                            runCatching {
                                service.setMirroredSurface(displayId, holder.surface)
                            }.onFailure {
                                displayId = -1
                                surfaceView.post {
                                    startMirror(holder, surfaceView.width, surfaceView.height)
                                }
                            }
                        }
                        return
                    }
                    startMirror(holder, surfaceView.width, surfaceView.height)
                }

                override fun surfaceChanged(
                    holder: android.view.SurfaceHolder,
                    format: Int,
                    width: Int,
                    height: Int,
                ) {
                    if (displayId < 0) {
                        startMirror(holder, width, height)
                        return
                    }
                    resizeTask?.cancel(false)
                    resizeTask = worker.schedule(
                        {
                            runCatching {
                                val displaySize = targetDisplaySize()
                                service.resizeMirroredApp(
                                    displayId,
                                    displaySize.first,
                                    displaySize.second,
                                    context.resources.displayMetrics.densityDpi,
                                )
                                service.setMirroredSurface(displayId, holder.surface)
                            }
                        },
                        180L,
                        java.util.concurrent.TimeUnit.MILLISECONDS,
                    )
                }

                override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                    surfaceGeneration++
                    resizeTask?.cancel(false)
                    if (displayId >= 0) {
                        worker.execute {
                            runCatching { service.detachMirroredSurface(displayId) }
                        }
                    }
                }
            })

            surfaceView.setOnTouchListener { _, event ->
                if (displayId < 0) return@setOnTouchListener true
                val pointerCount = event.pointerCount.coerceAtMost(5)
                val pointerIds = IntArray(pointerCount) { event.getPointerId(it) }
                val displaySize = targetDisplaySize()
                val xs = IntArray(pointerCount) {
                    (event.getX(it) / surfaceView.width.toFloat() * displaySize.first)
                        .roundToInt()
                        .coerceIn(0, displaySize.first - 1)
                }
                val ys = IntArray(pointerCount) {
                    (event.getY(it) / surfaceView.height.toFloat() * displaySize.second)
                        .roundToInt()
                        .coerceIn(0, displaySize.second - 1)
                }
                val action = event.action
                worker.execute {
                    runCatching {
                        service.injectTouchSnapshot(
                            displayId,
                            action,
                            pointerIds,
                            xs,
                            ys,
                        )
                    }
                }
                if (event.actionMasked == android.view.MotionEvent.ACTION_UP ||
                    event.actionMasked == android.view.MotionEvent.ACTION_CANCEL
                ) {
                    surfaceView.performClick()
                }
                true
            }
            surfaceView
        },
        update = { view ->
            val handle = view.tag as? MirrorRefreshHandle ?: return@AndroidView
            if (handle.refreshToken != refreshToken) {
                handle.refreshToken = refreshToken
                handle.refresh?.invoke()
            }
        },
        onRelease = { view ->
            (view.tag as? MirrorRefreshHandle)?.release?.run()
        },
    )
    Text(
        text = message,
        color = Color(0x66FFFFFF),
        fontSize = 10.sp,
        modifier = Modifier.padding(8.dp),
    )
}

private class MirrorRefreshHandle {
    var refreshToken: Int = Int.MIN_VALUE
    var refresh: (() -> Unit)? = null
    var release: Runnable? = null
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun AppPicker(
    title: String,
    apps: List<InstalledApp>,
    bootAppIds: List<String> = emptyList(),
    onToggleBootApp: ((InstalledApp) -> Unit)? = null,
    onDismiss: () -> Unit,
    onSelect: (InstalledApp) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.72f)
                .fillMaxHeight(0.84f),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, top = 16.dp, end = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) {
                        Text("關閉", color = Color(0xFF38BDF8))
                    }
                }

                if (apps.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("找不到可啟動的 App", color = Color(0xFF94A3B8))
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 140.dp),
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 20.dp,
                            top = 10.dp,
                            end = 20.dp,
                            bottom = 16.dp,
                        ),
                    ) {
                        items(apps, key = { it.id }) { app ->
                            val isBootApp = app.id in bootAppIds
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (onToggleBootApp == null) {
                                            Modifier.clickable { onSelect(app) }
                                        } else {
                                            Modifier.combinedClickable(
                                                onClick = { onSelect(app) },
                                                onLongClick = { onToggleBootApp(app) },
                                            )
                                        },
                                    )
                                    .height(128.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isBootApp) {
                                        Color(0xFF164E63)
                                    } else {
                                        Color(0xFF182337)
                                    },
                                ),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    AppIcon(app = app, size = 54)
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = app.label,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                    Text(
                                        text = app.activityClassName?.let {
                                            "${app.packageName}/${it.substringAfterLast('.')}"
                                        } ?: app.packageName,
                                        color = Color(0xFF64748B),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                    if (isBootApp) {
                                        Text(
                                            text = "開機自動啟動",
                                            color = Color(0xFF67E8F9),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(app: InstalledApp, size: Int) {
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { context ->
            android.widget.ImageView(context).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setImageDrawable(app.icon)
            }
        },
        update = { it.setImageDrawable(app.icon) },
        modifier = Modifier.size(size.dp),
    )
}

@Composable
private fun SLauncherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF38BDF8),
            background = Color(0xFF090D17),
            surface = Color(0xFF111827),
        ),
        content = content,
    )
}
