package com.evilflower.bilisave

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import com.evilflower.bilisave.ui.AppRoot
import com.evilflower.bilisave.ui.theme.BiliSaverTheme

/**
 * 应用入口：Compose 界面（Kotlin）+ 原有 Java 后端；启动动画沿用 SplashView。
 */
class MainActivity : ComponentActivity() {
    lateinit var state: AppState
        private set
    private lateinit var composeView: ComposeView
    private var splash: SplashView? = null
    private var contentReady = false
    private var splashAnimDone = false
    private var revealed = false
    private var pendingText = ""
    private var wake: PowerManager.WakeLock? = null

    private val loginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            runOnUiThread { state.onLoginDone() }
        }
    }

    private val notifyPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AppLog.i("Notify", if (granted) "已允许通知权限" else "通知权限未允许，下载继续但通知栏不显示进度")
        if (granted && state.dm.hasActiveWork()) DownloadService.start(this)
    }

    private val dirPickerLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                contentResolver.takePersistableUriPermission(treeUri, flags)
            } catch (e: Exception) {
                AppLog.w("DirPicker", "持久化目录授权异常: " + e.message)
            }
            runOnUiThread { state.onCustomDirPicked(treeUri) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val w = window
        @Suppress("DEPRECATION")
        w.statusBarColor = 0xFFFFFFFF.toInt()
        @Suppress("DEPRECATION")
        w.navigationBarColor = 0xFFFFFFFF.toInt()
        try {
            val ic = WindowCompat.getInsetsController(w, w.decorView)
            ic.isAppearanceLightStatusBars = true
            ic.isAppearanceLightNavigationBars = true
        } catch (e: Exception) {}
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        AppLog.init(applicationContext)
        AppLog.installCrashHandler()
        AppLog.i("App", "应用启动")
        state = AppState(this)

        // 冷启动（从桌面图标进入）播放启动动画；从分享进入或恢复重建时直接进应用
        val showSplash = savedInstanceState == null && (intent == null || intent.action == null || Intent.ACTION_MAIN == intent.action)

        composeView = ComposeView(this)
        composeView.setContent { BiliSaverTheme { AppRoot(state, onReady = { onContentReady() }) } }
        if (showSplash) {
            composeView.alpha = 0f
            composeView.scaleX = 1.06f
            composeView.scaleY = 1.06f
        } else {
            contentReady = true
            splashAnimDone = true
            revealed = true
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(0xFFFFFFFF.toInt())
        root.addView(composeView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        if (showSplash) {
            val sp = SplashView(this)
            sp.isClickable = true
            sp.setListener(object : SplashView.Listener {
                override fun onSplashAnimationEnd() {
                    runOnUiThread { onSplashAnimDone() }
                }
            })
            root.addView(sp, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            splash = sp
            // 正常情况下由首屏组合完成信号触发开播；异常时最多等 1s 兜底
            sp.postDelayed({ if (splash != null && !revealed) splash?.start() }, 1000)
        }
        setContentView(root)

        try {
            val it = intent
            if (it != null && Intent.ACTION_SEND == it.action) {
                pendingText = it.getStringExtra(Intent.EXTRA_TEXT) ?: ""
                AppLog.i("Share", "收到分享文本，长度 " + pendingText.length)
            }
        } catch (e: Exception) {}

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                state.handleBack()
            }
        })
    }

    /** 首屏 Compose 完成第一帧布局 → 启动动画开始（SplashView 先静态展示图标） */
    private fun onContentReady() {
        if (contentReady) return
        contentReady = true
        AppLog.i("Splash", "首屏预热完成")
        if (splash != null && !revealed) {
            // 留 100ms 让首帧收尾，避免开播瞬间掉帧
            splash?.postDelayed({ if (splash != null && !revealed) splash?.start() }, 100)
        }
        maybeReveal()
    }

    private fun onSplashAnimDone() {
        AppLog.i("Splash", "启动动画结束")
        splashAnimDone = true
        if (contentReady) {
            revealApp()
            return
        }
        // 兜底：组合异常也不能一直停在白屏
        Handler(Looper.getMainLooper()).postDelayed({ if (!revealed) revealApp() }, 1800)
    }

    private fun maybeReveal() {
        if (splashAnimDone && contentReady && !revealed) revealApp()
    }

    private fun revealApp() {
        if (revealed) return
        revealed = true
        AppLog.i("Splash", "穿过电视进入应用")
        composeView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320)
            .setInterpolator(DecelerateInterpolator(1.6f)).start()
        val sp = splash ?: return
        sp.animate().alpha(0f).setDuration(300).start()
        sp.postDelayed({
            try {
                (sp.parent as? FrameLayout)?.removeView(sp)
            } catch (e: Exception) {}
            if (splash === sp) splash = null
        }, 330)
    }

    // ---------------- 剪贴板 / 分享 ----------------

    private fun readClipboard(): String? {
        return try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            if (!cm.hasPrimaryClip()) return null
            val cd: ClipData = cm.primaryClip ?: return null
            if (cd.itemCount == 0) return null
            val cs = cd.getItemAt(0).coerceToText(this) ?: return null
            val text = cs.toString().trim()
            if (text.isEmpty() || text.length > 2000) null else text
        } catch (e: Exception) {
            null
        }
    }

    private fun checkClipboard() {
        val text = readClipboard() ?: return
        state.onClipboardText(text)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) checkClipboard()
    }

    override fun onResume() {
        super.onResume()
        try {
            composeView.postDelayed({ checkClipboard() }, 350)
        } catch (e: Exception) {}
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_SEND) {
            val t = intent.getStringExtra(Intent.EXTRA_TEXT) ?: ""
            AppLog.i("Share", "收到分享文本，长度 " + t.length)
            state.handleShared(t)
        }
    }

    fun consumePendingShared(): String {
        val t = pendingText
        pendingText = ""
        return t
    }

    // ---------------- 权限 / 登录 / 保活 ----------------

    fun launchLogin() {
        try {
            loginLauncher.launch(Intent(this, LoginActivity::class.java))
        } catch (e: Exception) {
            AppLog.w("Login", "打开登录页失败: " + e.message)
        }
    }

    fun launchDirPicker(initial: android.net.Uri? = null) {
        try {
            dirPickerLauncher.launch(initial)
        } catch (e: Exception) {
            AppLog.w("DirPicker", "打开文件夹选择器失败: " + e.message)
            runOnUiThread { state.toast("无法打开系统文件夹选择器") }
        }
    }

    fun ensureNotifyPermission() {
        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notifyPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } catch (e: Throwable) {}
    }

    fun acquireWakeLock() {
        try {
            if (wake == null) {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bilisave:dl")
                wake?.setReferenceCounted(false)
            }
            if (wake?.isHeld == false) wake?.acquire(60 * 60 * 1000L)
        } catch (e: Exception) {}
    }

    fun releaseWakeLock() {
        try {
            if (wake?.isHeld == true) wake?.release()
        } catch (e: Exception) {}
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }
}
