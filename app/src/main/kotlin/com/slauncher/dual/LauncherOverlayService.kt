package com.slauncher.dual

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.app.NotificationCompat

class LauncherOverlayService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var repository: LauncherRepository
    private var windowManager: WindowManager? = null
    private var edgeView: View? = null
    private var barView: LinearLayout? = null

    override fun onCreate() {
        super.onCreate()
        repository = LauncherRepository(applicationContext)
        windowManager = getSystemService(WindowManager::class.java)
        startForeground(NOTIFICATION_ID, createNotification())
        addEdgeView()
        handleVisibility()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_VISIBILITY_CHANGED) handleVisibility()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeOverlayViews()
        super.onDestroy()
    }

    private fun createNotification(): android.app.Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "SLauncher 邊緣控制",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SLauncher 邊緣控制")
            .setContentText("全螢幕 App 可從左邊緣滑出控制列")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setOngoing(true)
            .build()
    }

    private fun addEdgeView() {
        val view = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            var downX = 0f
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> downX = event.rawX
                    MotionEvent.ACTION_MOVE -> if (event.rawX - downX > dp(8)) showBar()
                }
                true
            }
        }
        windowManager?.addView(
            view,
            overlayParams(dp(24), WindowManager.LayoutParams.MATCH_PARENT),
        )
        edgeView = view
    }

    private fun handleVisibility() {
        edgeView?.visibility = if (MainActivity.isLauncherVisible()) View.GONE else View.VISIBLE
        if (MainActivity.isLauncherVisible()) hideBar()
    }

    private fun showBar() {
        if (MainActivity.isLauncherVisible() || barView != null) return
        val bar = buildBar()
        windowManager?.addView(
            bar,
            overlayParams(dp(68), WindowManager.LayoutParams.MATCH_PARENT),
        )
        barView = bar
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(::hideBar, 5_000)
    }

    private fun hideBar() {
        barView?.let {
            runCatching { windowManager?.removeView(it) }
        }
        barView = null
        handler.removeCallbacksAndMessages(null)
    }

    private fun buildBar(): LinearLayout {
        val apps = repository.loadApps().associateBy { it.id }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0C1320"))
            setPadding(dp(7), dp(8), dp(7), dp(8))
        }
        bar.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) resetHideTimer()
            false
        }
        bar.addView(controlButton("↻", Color.WHITE) { openLauncher(MainActivity.COMMAND_REFRESH_LEFT) })
        listOf(1, 2, 3).forEach { bar.addView(shortcutButton(it, apps, Color.parseColor("#38BDF8"))) }
        bar.addView(drawerButton())
        bar.addView(controlButton("⇄", Color.WHITE) { openLauncher(MainActivity.COMMAND_TOGGLE_PANES) })
        listOf(6, 7, 8).forEach { bar.addView(shortcutButton(it, apps, Color.parseColor("#F97316"))) }
        bar.addView(controlButton("↻", Color.WHITE) { openLauncher(MainActivity.COMMAND_REFRESH_RIGHT) })
        insertSpacing(bar)
        return bar
    }

    private fun insertSpacing(bar: LinearLayout) {
        for (index in bar.childCount - 2 downTo 0) {
            bar.addView(
                Space(this),
                index + 1,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )
        }
    }

    private fun shortcutButton(
        shortcut: Int,
        apps: Map<String, InstalledApp>,
        accent: Int,
    ): View {
        val app = repository.shortcutApp(shortcut)?.let(apps::get)
        val button = FrameLayout(this)
        button.background = roundedBackground(
            if (app == null) Color.argb(42, Color.red(accent), Color.green(accent), Color.blue(accent))
            else Color.parseColor("#172033"),
        )
        button.layoutParams = squareButtonParams()
        if (app == null) {
            button.addView(
                TextView(this).apply {
                    text = "+"
                    textSize = 18f
                    setTextColor(accent)
                    gravity = Gravity.CENTER
                },
            )
        } else {
            button.addView(
                ImageView(this).apply {
                    setImageDrawable(app.icon)
                    setPadding(dp(7), dp(7), dp(7), dp(7))
                },
            )
            button.setOnClickListener {
                hideBar()
                openLauncher(MainActivity.COMMAND_LAUNCH_PREFIX + app.id)
            }
        }
        return button
    }

    private fun drawerButton(): View =
        FrameLayout(this).apply {
            background = roundedBackground(Color.parseColor("#1E293B"))
            layoutParams = squareButtonParams()
            addView(
                View(context).apply {
                    setBackgroundColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.WHITE)
                    }
                    layoutParams = FrameLayout.LayoutParams(dp(9), dp(9), Gravity.CENTER)
                },
            )
            setOnClickListener {
                hideBar()
                startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }

    private fun controlButton(text: String, color: Int, action: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 24f
            setTextColor(color)
            gravity = Gravity.CENTER
            background = roundedBackground(Color.parseColor("#1E293B"))
            layoutParams = squareButtonParams()
            setOnClickListener {
                hideBar()
                action()
            }
        }

    private fun openLauncher(command: String) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OVERLAY_COMMAND, command)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
    }

    private fun resetHideTimer() {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(::hideBar, 5_000)
    }

    private fun squareButtonParams() =
        LinearLayout.LayoutParams(dp(50), dp(50))

    private fun roundedBackground(color: Int) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(color)
        }

    private fun overlayParams(width: Int, height: Int) =
        WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.START or Gravity.TOP
        }

    private fun removeOverlayViews() {
        barView?.let { runCatching { windowManager?.removeView(it) } }
        edgeView?.let { runCatching { windowManager?.removeView(it) } }
        barView = null
        edgeView = null
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val CHANNEL_ID = "launcher_overlay"
        private const val NOTIFICATION_ID = 8201
        const val ACTION_VISIBILITY_CHANGED = "com.slauncher.dual.OVERLAY_VISIBILITY"

        fun ensureRunning(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, LauncherOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun notifyVisibility(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            ensureRunning(context)
            context.startService(
                Intent(context, LauncherOverlayService::class.java)
                    .setAction(ACTION_VISIBILITY_CHANGED),
            )
        }
    }
}
