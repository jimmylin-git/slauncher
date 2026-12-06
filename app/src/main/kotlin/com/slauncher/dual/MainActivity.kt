package com.slauncher.dual

import android.content.Intent
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.layout.onSizeChanged
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowCompat
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku

private val SPLIT_STEPS = listOf(0.2f, 0.4f, 0.5f, 0.6f, 0.8f)
private const val MIN_SPLIT = 0.2f
private const val MAX_SPLIT = 0.8f

private fun snapSplitFraction(value: Float): Float =
    SPLIT_STEPS.minBy { kotlin.math.abs(it - value) }

class MainActivity : ComponentActivity() {
    private lateinit var repository: LauncherRepository
    private var privilegedService: IShizukuLauncherService? = null
    private var shizukuReady by mutableStateOf(false)
    private var shizukuPermissionRequested = false
    private var shizukuLaunchAttempted = false
    private var homeSettingsOpened = false
    private var bindingShizuku = false
    private var explicitFullscreen = false
    private var recoverAfterExplicitFullscreen = false
    private var recoverAfterUnexpectedPause = false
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

        setContent {
            SLauncherTheme {
                LauncherScreen(
                    repository = repository,
                    shizukuReady = shizukuReady,
                    shizukuService = if (shizukuReady) privilegedService else null,
                    onOpenFullscreen = ::openAppFullscreen,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        autoConnectShizuku()
    }

    override fun onResume() {
        super.onResume()
        recoveryHandler.removeCallbacks(recoverLauncher)
        if (recoverAfterUnexpectedPause || recoverAfterExplicitFullscreen) {
            recoverAfterUnexpectedPause = false
            recoverAfterExplicitFullscreen = false
            runCatching { privilegedService?.recoverMirroredApps() }
        }
        explicitFullscreen = false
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
            .version(7)

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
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
    }
}

@Composable
private fun LauncherScreen(
    repository: LauncherRepository,
    shizukuReady: Boolean,
    shizukuService: IShizukuLauncherService?,
    onOpenFullscreen: (InstalledApp) -> Unit,
) {
    val uiContext = androidx.compose.ui.platform.LocalContext.current
    var apps by remember { mutableStateOf(emptyList<InstalledApp>()) }
    var leftApp by remember { mutableStateOf<InstalledApp?>(null) }
    var rightApp by remember { mutableStateOf<InstalledApp?>(null) }
    var splitFraction by remember { mutableFloatStateOf(0.6f) }
    var panesWidth by remember { mutableIntStateOf(1) }
    var sidebarVisible by remember { mutableStateOf(true) }
    var selectingSide by remember { mutableStateOf<Side?>(null) }
    var selectingShortcut by remember { mutableStateOf<Int?>(null) }
    var drawerOpen by remember { mutableStateOf(false) }
    var shortcutOne by remember { mutableStateOf<InstalledApp?>(null) }
    var shortcutTwo by remember { mutableStateOf<InstalledApp?>(null) }
    var shortcutThree by remember { mutableStateOf<InstalledApp?>(null) }
    var shortcutFour by remember { mutableStateOf<InstalledApp?>(null) }

    LaunchedEffect(repository) {
        apps = repository.loadApps()
        leftApp = apps.firstOrNull { it.id == repository.savedPackage(Side.LEFT) }
            ?: apps.firstOrNull { it.packageName == repository.savedPackage(Side.LEFT) }
        rightApp = apps.firstOrNull { it.id == repository.savedPackage(Side.RIGHT) }
            ?: apps.firstOrNull { it.packageName == repository.savedPackage(Side.RIGHT) }
        if (leftApp?.id == rightApp?.id && leftApp != null) {
            rightApp = null
            repository.clearPackage(Side.RIGHT)
        }
        splitFraction = snapSplitFraction(repository.splitFraction())
        shortcutOne = apps.firstOrNull { it.id == repository.shortcutApp(1) }
        shortcutTwo = apps.firstOrNull { it.id == repository.shortcutApp(2) }
        shortcutThree = apps.firstOrNull { it.id == repository.shortcutApp(3) }
        shortcutFour = apps.firstOrNull { it.id == repository.shortcutApp(4) }
        if (shortcutOne == null && shortcutTwo == null && leftApp != null) {
            shortcutOne = leftApp
            repository.saveShortcutApp(1, leftApp!!.id)
        }
        if (shortcutThree == null && shortcutFour == null && rightApp != null) {
            shortcutThree = rightApp
            repository.saveShortcutApp(3, rightApp!!.id)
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
                    val targetSide = if (shortcut <= 2) Side.LEFT else Side.RIGHT
                    val otherApp = if (targetSide == Side.LEFT) rightApp else leftApp
                    val peerApp = when (shortcut) {
                        1 -> shortcutTwo
                        2 -> shortcutOne
                        3 -> shortcutFour
                        else -> shortcutThree
                    }
                    if (otherApp?.id == selected.id) {
                        android.widget.Toast.makeText(
                            uiContext,
                            "左右框不能選同一個 App",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                        return@AppPicker
                    }
                    if (peerApp?.id == selected.id) {
                        android.widget.Toast.makeText(
                            uiContext,
                            "這一側已經有相同 App",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                        return@AppPicker
                    }
                    when (shortcut) {
                        1 -> shortcutOne = selected
                        2 -> shortcutTwo = selected
                        3 -> shortcutThree = selected
                        else -> shortcutFour = selected
                    }
                    repository.saveShortcutApp(shortcut, selected.id)
                    if (targetSide == Side.LEFT) {
                        leftApp = selected
                        repository.savePackage(Side.LEFT, selected.id)
                    } else {
                        rightApp = selected
                        repository.savePackage(Side.RIGHT, selected.id)
                    }
                    selectingShortcut = null
                    return@AppPicker
                }
                val side = selectingSide ?: return@AppPicker
                val duplicated = if (side == Side.LEFT) {
                    rightApp?.id == selected.id
                } else {
                    leftApp?.id == selected.id
                }
                if (duplicated) {
                    android.widget.Toast.makeText(
                        uiContext,
                        "左右框不能選同一個 App",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                    return@AppPicker
                }
                val previousPaneApp = if (side == Side.LEFT) leftApp else rightApp
                when (side) {
                    Side.LEFT -> {
                        leftApp = selected
                        val shortcutIndex = when {
                            shortcutOne?.id == selected.id ||
                                shortcutTwo?.id == selected.id -> 0
                            shortcutOne == null -> 1
                            shortcutTwo == null -> 2
                            shortcutOne?.id == previousPaneApp?.id -> 1
                            else -> 2
                        }
                        when (shortcutIndex) {
                            1 -> shortcutOne = selected
                            2 -> shortcutTwo = selected
                        }
                        if (shortcutIndex != 0) {
                            repository.saveShortcutApp(shortcutIndex, selected.id)
                        }
                    }
                    Side.RIGHT -> {
                        rightApp = selected
                        val shortcutIndex = when {
                            shortcutThree?.id == selected.id ||
                                shortcutFour?.id == selected.id -> 0
                            shortcutThree == null -> 3
                            shortcutFour == null -> 4
                            shortcutThree?.id == previousPaneApp?.id -> 3
                            else -> 4
                        }
                        when (shortcutIndex) {
                            3 -> shortcutThree = selected
                            4 -> shortcutFour = selected
                        }
                        if (shortcutIndex != 0) {
                            repository.saveShortcutApp(shortcutIndex, selected.id)
                        }
                    }
                }
                repository.savePackage(side, selected.id)
                selectingSide = null
            },
        )
    }

    BackHandler(enabled = selectingSide != null || selectingShortcut != null || drawerOpen) {
        selectingSide = null
        selectingShortcut = null
        drawerOpen = false
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF090D17),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (sidebarVisible) {
                AppSidebar(
                    shortcutOne = shortcutOne,
                    shortcutTwo = shortcutTwo,
                    shortcutThree = shortcutThree,
                    shortcutFour = shortcutFour,
                    onChooseShortcut = { selectingShortcut = it },
                    onActivateShortcut = { shortcut, selected ->
                    if (shortcut <= 2) {
                        if (rightApp?.id == selected.id) {
                            android.widget.Toast.makeText(
                                uiContext,
                                "左右框不能選同一個 App",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            leftApp = selected
                            repository.savePackage(Side.LEFT, selected.id)
                        }
                    } else if (leftApp?.id == selected.id) {
                        android.widget.Toast.makeText(
                            uiContext,
                            "左右框不能選同一個 App",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        rightApp = selected
                        repository.savePackage(Side.RIGHT, selected.id)
                    }
                    },
                    onClearShortcut = { shortcut ->
                    val removed = when (shortcut) {
                        1 -> shortcutOne.also { shortcutOne = null }
                        2 -> shortcutTwo.also { shortcutTwo = null }
                        3 -> shortcutThree.also { shortcutThree = null }
                        else -> shortcutFour.also { shortcutFour = null }
                    }
                    repository.clearShortcutApp(shortcut)
                    if (shortcut <= 2 && removed?.id == leftApp?.id) {
                        leftApp = shortcutOne ?: shortcutTwo
                        leftApp?.let { repository.savePackage(Side.LEFT, it.id) }
                            ?: repository.clearPackage(Side.LEFT)
                    } else if (shortcut > 2 && removed?.id == rightApp?.id) {
                        rightApp = shortcutThree ?: shortcutFour
                        rightApp?.let { repository.savePackage(Side.RIGHT, it.id) }
                            ?: repository.clearPackage(Side.RIGHT)
                    }
                    },
                    onOpenDrawer = { drawerOpen = true },
                    onOpenLeftFullscreen = {
                        leftApp?.let(onOpenFullscreen)
                    },
                    onHideSidebar = { sidebarVisible = false },
                )
                }
                Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                if (!shizukuReady) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "等待 Shizuku 連線",
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "左側控制列仍可使用。",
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
                            .onSizeChanged { panesWidth = it.width.coerceAtLeast(1) },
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
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(12.dp)
                                .fillMaxHeight()
                                .background(Color(0x33000000))
                                .pointerInput(leftApp, rightApp) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            val previousLeft = leftApp
                                            val previousShortcutOne = shortcutOne
                                            val previousShortcutTwo = shortcutTwo
                                            leftApp = rightApp
                                            rightApp = previousLeft
                                            shortcutOne = shortcutThree
                                            shortcutTwo = shortcutFour
                                            shortcutThree = previousShortcutOne
                                            shortcutFour = previousShortcutTwo
                                            leftApp?.let {
                                                repository.savePackage(Side.LEFT, it.id)
                                            } ?: repository.clearPackage(Side.LEFT)
                                            rightApp?.let {
                                                repository.savePackage(Side.RIGHT, it.id)
                                            } ?: repository.clearPackage(Side.RIGHT)
                                            shortcutOne?.let {
                                                repository.saveShortcutApp(1, it.id)
                                            } ?: repository.clearShortcutApp(1)
                                            shortcutTwo?.let {
                                                repository.saveShortcutApp(2, it.id)
                                            } ?: repository.clearShortcutApp(2)
                                            shortcutThree?.let {
                                                repository.saveShortcutApp(3, it.id)
                                            } ?: repository.clearShortcutApp(3)
                                            shortcutFour?.let {
                                                repository.saveShortcutApp(4, it.id)
                                            } ?: repository.clearShortcutApp(4)
                                        },
                                    )
                                }
                                .pointerInput(panesWidth) {
                                    detectHorizontalDragGestures(
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            splitFraction = (
                                                splitFraction + dragAmount / panesWidth.toFloat()
                                            ).coerceIn(MIN_SPLIT, MAX_SPLIT)
                                        },
                                        onDragEnd = {
                                            splitFraction = snapSplitFraction(splitFraction)
                                            repository.saveSplitFraction(splitFraction)
                                        },
                                        onDragCancel = {
                                            splitFraction = snapSplitFraction(splitFraction)
                                            repository.saveSplitFraction(splitFraction)
                                        },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(72.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(0xFF94A3B8)),
                            )
                        }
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
                            )
                        }
                    }
                }
            }
            }
            if (!sidebarVisible) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(28.dp)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppSidebar(
    shortcutOne: InstalledApp?,
    shortcutTwo: InstalledApp?,
    shortcutThree: InstalledApp?,
    shortcutFour: InstalledApp?,
    onChooseShortcut: (Int) -> Unit,
    onActivateShortcut: (Int, InstalledApp) -> Unit,
    onClearShortcut: (Int) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenLeftFullscreen: () -> Unit,
    onHideSidebar: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(38.dp)
            .background(Color(0xFF0C1320))
            .padding(horizontal = 2.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .width(32.dp)
                .height(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color(0xFF2563EB))
                .clickable(onClick = onHideSidebar),
            contentAlignment = Alignment.Center,
        ) {
            Text("‹", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(14.dp))
        SidebarAppSlot(
            app = shortcutOne,
            accent = Color(0xFF38BDF8),
            onChoose = { onChooseShortcut(1) },
            onClear = { onClearShortcut(1) },
            onActivate = { onActivateShortcut(1, it) },
        )
        Spacer(Modifier.height(12.dp))
        SidebarAppSlot(
            app = shortcutTwo,
            accent = Color(0xFF38BDF8),
            onChoose = { onChooseShortcut(2) },
            onClear = { onClearShortcut(2) },
            onActivate = { onActivateShortcut(2, it) },
        )
        Spacer(Modifier.height(14.dp))
        SidebarVolumeControl(
            modifier = Modifier
                .weight(1f)
                .heightIn(max = 180.dp),
        )
        Spacer(Modifier.height(14.dp))
        SidebarAppSlot(
            app = shortcutThree,
            accent = Color(0xFFF97316),
            onChoose = { onChooseShortcut(3) },
            onClear = { onClearShortcut(3) },
            onActivate = { onActivateShortcut(3, it) },
        )
        Spacer(Modifier.height(12.dp))
        SidebarAppSlot(
            app = shortcutFour,
            accent = Color(0xFFF97316),
            onChoose = { onChooseShortcut(4) },
            onClear = { onClearShortcut(4) },
            onActivate = { onActivateShortcut(4, it) },
        )
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF1E293B))
                .combinedClickable(
                    onClick = onOpenDrawer,
                    onLongClick = onOpenLeftFullscreen,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.White),
            )
        }
    }
}

private const val VOLUME_PREFERENCES = "launcher_volume"
private const val PREVIOUS_MEDIA_VOLUME = "previous_media_volume"

@Composable
private fun SidebarVolumeControl(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val audioManager = remember(context) {
        context.getSystemService(android.media.AudioManager::class.java)
    }
    var volume by remember {
        mutableIntStateOf(audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
    }
    val volumePreferences = remember(context) {
        context.getSharedPreferences(VOLUME_PREFERENCES, Context.MODE_PRIVATE)
    }
    var previousVolume by remember {
        mutableIntStateOf(
            volumePreferences.getInt(
                PREVIOUS_MEDIA_VOLUME,
                volume.coerceAtLeast(1),
            ),
        )
    }
    val maxVolume = remember {
        audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            .coerceAtLeast(1)
    }

    fun setVolume(next: Int) {
        volume = next.coerceIn(0, maxVolume)
        audioManager.setStreamVolume(
            android.media.AudioManager.STREAM_MUSIC,
            volume,
            0,
        )
        if (volume > 0) {
            previousVolume = volume
            volumePreferences.edit().putInt(PREVIOUS_MEDIA_VOLUME, previousVolume).apply()
        }
    }

    DisposableEffect(context, audioManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: android.content.Intent?) {
                val current = audioManager.getStreamVolume(
                    android.media.AudioManager.STREAM_MUSIC,
                )
                volume = current
                if (current > 0) {
                    previousVolume = current
                    volumePreferences.edit().putInt(PREVIOUS_MEDIA_VOLUME, current).apply()
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            context.unregisterReceiver(receiver)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .width(20.dp)
                .weight(1f)
                .clip(RoundedCornerShape(13.dp))
                .background(Color(0xFF1E293B))
                .pointerInput(maxVolume) {
                    detectTapGestures { offset ->
                        setVolume(((1f - offset.y / size.height) * maxVolume).toInt())
                    }
                }
                .pointerInput(maxVolume) {
                    detectVerticalDragGestures { change, _ ->
                        setVolume(((1f - change.position.y / size.height) * maxVolume).toInt())
                    }
                },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(volume.toFloat() / maxVolume)
                    .background(
                        if (volume == 0) Color(0xFF64748B) else Color(0xFF38BDF8),
                        RoundedCornerShape(13.dp),
                    ),
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (volume == 0) Color(0xFFEF4444) else Color(0xFF1E293B))
                .clickable {
                    if (volume == 0) setVolume(previousVolume) else {
                        previousVolume = volume.coerceAtLeast(1)
                        setVolume(0)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (volume == 0) "M" else "♪",
                color = Color.White,
                fontSize = if (volume == 0) 12.sp else 16.sp,
                fontWeight = FontWeight.Black,
            )
        }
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
            .size(32.dp)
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
            AppIcon(app = app, size = 24)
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
) {
    var message by remember(app.packageName, service) { mutableStateOf("正在建立 App 畫面…") }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        factory = { context ->
            val surfaceView = object : android.view.SurfaceView(context) {
                override fun performClick(): Boolean {
                    super.performClick()
                    return true
                }
            }.apply {
                isClickable = true
            }
            var displayId = -1
            var downX = 0
            var downY = 0
            var downTime = 0L
            var downEventStarted = false
            var surfaceGeneration = 0
            var startPending = false
            val worker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
            var resizeTask: java.util.concurrent.ScheduledFuture<*>? = null
            surfaceView.tag = Runnable {
                surfaceGeneration++
                resizeTask?.cancel(false)
                val releasedDisplayId = displayId
                displayId = -1
                if (releasedDisplayId >= 0) {
                    runCatching { service.releaseMirroredApp(releasedDisplayId) }
                }
                worker.shutdownNow()
            }

            fun startMirror(
                holder: android.view.SurfaceHolder,
                width: Int,
                height: Int,
            ) {
                if (startPending || displayId >= 0 || width <= 0 || height <= 0) return
                startPending = true
                val generation = surfaceGeneration
                worker.execute {
                    val result = runCatching {
                        service.startMirroredApp(
                            holder.surface,
                            app.id,
                            width,
                            height,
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
                                service.resizeMirroredApp(
                                    displayId,
                                    width,
                                    height,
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
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.x.toInt()
                        downY = event.y.toInt()
                        downTime = android.os.SystemClock.uptimeMillis()
                        downEventStarted = true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!downEventStarted) return@setOnTouchListener true
                        val upX = event.x.toInt()
                        val upY = event.y.toInt()
                        val duration = (
                            android.os.SystemClock.uptimeMillis() - downTime
                        ).coerceIn(1L, 2_000L).toInt()
                        val distance = kotlin.math.abs(upX - downX) +
                            kotlin.math.abs(upY - downY)
                        worker.execute {
                            runCatching {
                                if (distance < 24) {
                                    service.injectTap(displayId, upX, upY)
                                } else {
                                    service.injectSwipe(
                                        displayId,
                                        downX,
                                        downY,
                                        upX,
                                        upY,
                                        duration,
                                    )
                                }
                            }
                        }
                        surfaceView.performClick()
                        downEventStarted = false
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> downEventStarted = false
                }
                true
            }
            surfaceView
        },
        update = { _ -> },
        onRelease = { view ->
            (view.tag as? Runnable)?.run()
        },
    )
    Text(
        text = message,
        color = Color(0x66FFFFFF),
        fontSize = 10.sp,
        modifier = Modifier.padding(8.dp),
    )
}

@Composable
private fun AppPicker(
    title: String,
    apps: List<InstalledApp>,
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
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(app) }
                                    .height(128.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = Color(0xFF182337),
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
