package com.slauncher.dual

import android.content.ActivityNotFoundException
import android.content.Intent
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Rect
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.core.view.WindowCompat
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private lateinit var repository: LauncherRepository
    private var privilegedService: IShizukuLauncherService? = null
    private var shizukuReady by mutableStateOf(false)
    private var shizukuPermissionRequested = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            privilegedService = IShizukuLauncherService.Stub.asInterface(service)
            shizukuReady = privilegedService != null
            showMessage("Shizuku 連線完成，可嘗試 3:2 分屏")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            privilegedService = null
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
            shizukuReady = false
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        repository = LauncherRepository(applicationContext)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListener(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)

        setContent {
            SLauncherTheme {
                LauncherScreen(
                    repository = repository,
                    onLaunch = ::launchSplitScreen,
                    onMessage = ::showMessage,
                    shizukuReady = shizukuReady,
                    onEnableShizuku = ::enableShizuku,
                    shizukuService = if (shizukuReady) privilegedService else null,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        autoConnectShizuku()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        if (privilegedService != null) {
            Shizuku.unbindUserService(serviceArgs(), serviceConnection, true)
        }
        super.onDestroy()
    }

    private fun launchSplitScreen(leftApp: InstalledApp, rightApp: InstalledApp) {
        privilegedService?.let { service ->
            val bounds = if (android.os.Build.VERSION.SDK_INT >= 30) {
                windowManager.currentWindowMetrics.bounds
            } else {
                @Suppress("DEPRECATION")
                android.util.DisplayMetrics().also { windowManager.defaultDisplay.getMetrics(it) }
                    .let { Rect(0, 0, it.widthPixels, it.heightPixels) }
            }
            val result = runCatching {
                service.launchPair(
                    leftApp.packageName,
                    rightApp.packageName,
                    bounds.width(),
                    bounds.height(),
                )
            }.getOrElse { "Shizuku 服務呼叫失敗：${it.message.orEmpty()}" }
            showMessage(result)
            return
        }

        val leftIntent = repository.getLaunchIntent(leftApp.packageName)
        val rightIntent = repository.getLaunchIntent(rightApp.packageName)
        if (leftIntent == null || rightIntent == null) {
            showMessage("無法開啟已移除或停用的 App，請重新選擇")
            return
        }

        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) {
            launchNativeSplitScreen(leftIntent, rightIntent)
            return
        }

        val displayBounds = if (android.os.Build.VERSION.SDK_INT >= 30) {
            windowManager.currentWindowMetrics.bounds
        } else {
            @Suppress("DEPRECATION")
            android.util.DisplayMetrics().also { windowManager.defaultDisplay.getMetrics(it) }.let {
                Rect(0, 0, it.widthPixels, it.heightPixels)
            }
        }
        val splitX = displayBounds.left + displayBounds.width() * 3 / 5
        val leftBounds = Rect(
            displayBounds.left,
            displayBounds.top,
            splitX,
            displayBounds.bottom,
        )
        val rightBounds = Rect(
            splitX,
            displayBounds.top,
            displayBounds.right,
            displayBounds.bottom,
        )

        try {
            startActivity(
                leftIntent,
                freeformOptions(leftBounds),
            )
            startActivity(
                rightIntent,
                freeformOptions(rightBounds),
            )
        } catch (error: ActivityNotFoundException) {
            showMessage("找不到 App 啟動入口：${error.message.orEmpty()}")
        } catch (error: SecurityException) {
            showMessage("系統不允許啟動所選 App：${error.message.orEmpty()}")
        }
    }

    private fun launchNativeSplitScreen(leftIntent: Intent, rightIntent: Intent) {
        rightIntent.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        showMessage("此車機只提供原生 1:1 分屏；普通 APK 無法改成 3:2")
        try {
            startActivity(leftIntent)
            startActivity(rightIntent)
        } catch (error: ActivityNotFoundException) {
            showMessage("找不到 App 啟動入口：${error.message.orEmpty()}")
        } catch (error: SecurityException) {
            showMessage("系統不允許原生分屏啟動：${error.message.orEmpty()}")
        }
    }

    private fun freeformOptions(bounds: Rect): Bundle =
        ActivityOptions.makeBasic()
            .setLaunchBounds(bounds)
            .toBundle()

    private fun enableShizuku() {
        if (!Shizuku.pingBinder()) {
            packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.let { intent ->
                startActivity(intent)
            } ?: showMessage("請先安裝並啟動 Shizuku")
            return
        }

        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            shizukuPermissionRequested = true
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST)
            return
        }

        bindShizukuService()
    }

    private fun autoConnectShizuku() {
        if (!Shizuku.pingBinder() || privilegedService != null) return
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindShizukuService()
        } else if (!shizukuPermissionRequested) {
            shizukuPermissionRequested = true
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST)
        }
    }

    private fun bindShizukuService() {
        if (privilegedService != null) return
        Shizuku.bindUserService(serviceArgs(), serviceConnection)
    }

    private fun serviceArgs(): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(
            ComponentName(this, ShizukuLauncherService::class.java),
        ).daemon(false)
            .processNameSuffix("launcher")
            .version(3)

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val SHIZUKU_PERMISSION_REQUEST = 1407
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}

@Composable
private fun LauncherScreen(
    repository: LauncherRepository,
    onLaunch: (InstalledApp, InstalledApp) -> Unit,
    onMessage: (String) -> Unit,
    shizukuReady: Boolean,
    onEnableShizuku: () -> Unit,
    shizukuService: IShizukuLauncherService?,
) {
    var apps by remember { mutableStateOf(emptyList<InstalledApp>()) }
    var leftApp by remember { mutableStateOf<InstalledApp?>(null) }
    var rightApp by remember { mutableStateOf<InstalledApp?>(null) }
    var activeSide by remember { mutableStateOf(Side.LEFT) }
    var selectingSide by remember { mutableStateOf<Side?>(null) }
    var pickingFromBar by remember { mutableStateOf(false) }
    var pinnedPackageNames by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(repository) {
        apps = repository.loadApps()
        leftApp = apps.firstOrNull { it.packageName == repository.savedPackage(Side.LEFT) }
        rightApp = apps.firstOrNull { it.packageName == repository.savedPackage(Side.RIGHT) }
        pinnedPackageNames = buildSet {
            addAll(repository.pinnedPackages())
            leftApp?.let { add(it.packageName) }
            rightApp?.let { add(it.packageName) }
        }
        pinnedPackageNames.forEach(repository::addPinnedPackage)
    }

    if (selectingSide != null) {
        AppPicker(
            title = if (selectingSide == Side.LEFT) "選擇左側 App" else "選擇右側 App",
            apps = apps,
            onDismiss = { selectingSide = null },
            onSelect = { selected ->
                val side = selectingSide ?: return@AppPicker
                when (side) {
                    Side.LEFT -> leftApp = selected
                    Side.RIGHT -> rightApp = selected
                }
                repository.savePackage(side, selected.packageName)
                if (pickingFromBar) {
                    repository.addPinnedPackage(selected.packageName)
                    pinnedPackageNames = pinnedPackageNames + selected.packageName
                }
                selectingSide = null
                pickingFromBar = false
            },
        )
    }

    BackHandler(enabled = selectingSide != null) {
        selectingSide = null
    }

    val compactHeader = shizukuReady && (leftApp != null || rightApp != null)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF090D17),
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            AppSidebar(
                apps = apps,
                pinnedPackageNames = pinnedPackageNames,
                activeSide = activeSide,
                onSideChange = { activeSide = it },
                onAddApp = {
                    pickingFromBar = true
                    selectingSide = activeSide
                },
                onLaunchApp = { selected ->
                    when (activeSide) {
                        Side.LEFT -> leftApp = selected
                        Side.RIGHT -> rightApp = selected
                    }
                    repository.savePackage(activeSide, selected.packageName)
                },
                onRemoveApp = { selected ->
                    repository.removePinnedPackage(selected.packageName)
                    pinnedPackageNames = pinnedPackageNames - selected.packageName
                },
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(
                        horizontal = if (compactHeader) 12.dp else 24.dp,
                        vertical = if (compactHeader) 6.dp else 22.dp,
                    ),
            ) {
            if (!compactHeader) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "SLAUNCHER",
                            color = Color.White,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 4.sp,
                        )
                        Text(
                            text = "1920 × 720・3:2 雙 App 工作區",
                            color = Color(0xFF94A3B8),
                            fontSize = 15.sp,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onEnableShizuku,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (shizukuReady) Color(0xFF2563EB)
                                else Color(0xFF334155),
                            ),
                            modifier = Modifier.height(52.dp),
                        ) {
                            Text(
                                if (shizukuReady) "Shizuku 已連線" else "連接 Shizuku",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        if (shizukuReady) {
                            Text(
                                text = "選擇 App 後直接顯示在框內",
                                color = Color(0xFF86EFAC),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        } else {
                            Button(
                                onClick = {
                                    val left = leftApp
                                    val right = rightApp
                                    when {
                                        left == null || right == null ->
                                            onMessage("請先選擇左右兩側的 App")
                                        left.packageName == right.packageName ->
                                            onMessage("左右兩側請選擇不同的 App")
                                        else -> onLaunch(left, right)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF22C55E),
                                    contentColor = Color(0xFF052E16),
                                ),
                                modifier = Modifier.height(52.dp),
                            ) {
                                Text("原生分屏", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(
                    if (compactHeader) 10.dp else 22.dp,
                ),
            ) {
                AppPane(
                    title = "LEFT",
                    accent = Color(0xFF38BDF8),
                    app = leftApp,
                    modifier = Modifier.weight(3f),
                    onClick = {
                        pickingFromBar = false
                        activeSide = Side.LEFT
                        selectingSide = Side.LEFT
                    },
                    shizukuService = shizukuService,
                )
                AppPane(
                    title = "RIGHT",
                    accent = Color(0xFFF97316),
                    app = rightApp,
                    modifier = Modifier.weight(2f),
                    onClick = {
                        pickingFromBar = false
                        activeSide = Side.RIGHT
                        selectingSide = Side.RIGHT
                    },
                    shizukuService = shizukuService,
                )
            }
        }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppSidebar(
    apps: List<InstalledApp>,
    pinnedPackageNames: Set<String>,
    activeSide: Side,
    onSideChange: (Side) -> Unit,
    onAddApp: () -> Unit,
    onLaunchApp: (InstalledApp) -> Unit,
    onRemoveApp: (InstalledApp) -> Unit,
) {
    val pinnedApps = apps.filter { it.packageName in pinnedPackageNames }
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(76.dp)
            .background(Color(0xFF0C1320))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SidebarSideButton(
            text = "L",
            selected = activeSide == Side.LEFT,
            accent = Color(0xFF38BDF8),
            onClick = { onSideChange(Side.LEFT) },
        )
        Spacer(Modifier.height(6.dp))
        SidebarSideButton(
            text = "R",
            selected = activeSide == Side.RIGHT,
            accent = Color(0xFFF97316),
            onClick = { onSideChange(Side.RIGHT) },
        )
        Spacer(Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(pinnedApps, key = { it.packageName }) { app ->
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .combinedClickable(
                            onClick = { onLaunchApp(app) },
                            onLongClick = { onRemoveApp(app) },
                        )
                        .background(Color(0xFF172033)),
                    contentAlignment = Alignment.Center,
                ) {
                    AppIcon(app = app, size = 38)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF2563EB))
                .clickable(onClick = onAddApp),
            contentAlignment = Alignment.Center,
        ) {
            Text("+", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Light)
        }
    }
}

@Composable
private fun SidebarSideButton(
    text: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .width(56.dp)
            .height(34.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent else Color(0xFF1E293B))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) Color(0xFF07111F) else Color(0xFF94A3B8),
            fontSize = 14.sp,
            fontWeight = FontWeight.Black,
        )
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
            androidx.compose.runtime.key(mirroredApp!!.packageName) {
                MirroredAppSurface(
                    app = mirroredApp,
                    service = shizukuService!!,
                    modifier = Modifier.fillMaxSize(),
                )
            }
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
private fun MirroredAppSurface(
    app: InstalledApp,
    service: IShizukuLauncherService,
    modifier: Modifier = Modifier,
) {
    var message by remember(app.packageName, service) { mutableStateOf("正在建立 App 畫面…") }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        factory = { context ->
            val surfaceView = android.view.SurfaceView(context)
            var displayId = -1
            var downX = 0
            var downY = 0
            var downTime = 0L
            var downEventStarted = false
            val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

            surfaceView.holder.addCallback(object : android.view.SurfaceHolder.Callback {
                override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                    val width = surfaceView.width
                    val height = surfaceView.height
                    worker.execute {
                        val result = runCatching {
                            service.startMirroredApp(
                                holder.surface,
                                app.packageName,
                                width,
                                height,
                                context.resources.displayMetrics.densityDpi,
                            )
                        }
                        surfaceView.post {
                            if (result.isSuccess) {
                                displayId = result.getOrThrow()
                                message = "觸控已連接 virtual display $displayId"
                            } else {
                                message = "框內畫面啟動失敗：${result.exceptionOrNull()?.message.orEmpty()}"
                            }
                        }
                    }
                }

                override fun surfaceChanged(
                    holder: android.view.SurfaceHolder,
                    format: Int,
                    width: Int,
                    height: Int,
                ) = Unit

                override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                    if (displayId >= 0) {
                        worker.execute {
                            runCatching { service.releaseMirroredApp(displayId) }
                            worker.shutdown()
                        }
                    } else {
                        worker.shutdown()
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
                        downEventStarted = false
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> downEventStarted = false
                }
                true
            }
            surfaceView
        },
        update = { _ -> },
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
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(apps, key = { it.packageName }) { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(app) }
                                    .padding(horizontal = 24.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(app = app, size = 48)
                                Spacer(Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.label,
                                        color = Color.White,
                                        fontSize = 17.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = app.packageName,
                                        color = Color(0xFF64748B),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "可選",
                                    color = Color(0xFF4ADE80),
                                    fontSize = 13.sp,
                                )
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
