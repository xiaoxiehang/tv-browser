package com.jizai.tvbrowser

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.webkit.URLUtil
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.jizai.tvbrowser.companion.CompanionListener
import com.jizai.tvbrowser.companion.CompanionServer

/**
 * 单 Activity 架构（零 AndroidX 依赖）：
 * 首页 / 浏览器页 / 视频源页均为普通 View，手动切换；返回键手动处理。
 * 浏览器支持多标签页：tabs 列表 + 顶部暗房胶囊标签栏，遥控器方向键可完整操作。
 */
class MainActivity : Activity(), CompanionListener {

    companion object {
        private const val REQ_AUDIO = 101
        private const val REQ_NOTIFY = 102
        private const val REQ_STORAGE = 103
    }

    lateinit var companion: CompanionServer
        private set
    lateinit var store: BookmarkStore
        private set

    private lateinit var container: FrameLayout
    private lateinit var tabBarScroll: HorizontalScrollView
    private lateinit var tabBar: LinearLayout
    private var homeView: View? = null
    private var videoView: View? = null

    private val tabs = mutableListOf<BrowserScreen>()
    private var currentTab = -1
    private var lastTabTitles: List<String> = emptyList()
    private var lastActiveTab = -2
    private var fullscreenLocked = false

    private data class PendingDownload(
        val url: String, val userAgent: String, val contentDisposition: String, val mimeType: String
    )
    private var pendingDownload: PendingDownload? = null
    private var voiceCallback: ((String) -> Unit)? = null

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(st: Bundle?) {
        super.onCreate(st)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        setContentView(R.layout.activity_main)
        enableImmersiveFullscreen()
        container = findViewById(R.id.container)
        tabBarScroll = findViewById(R.id.tabBarScroll)
        tabBar = findViewById(R.id.tabBar)
        store = BookmarkStore(this)
        AdBlocker.init(this)

        val html = resources.openRawResource(R.raw.remote).bufferedReader().readText()
        companion = CompanionServer(html, this)
        companion.start()

        showHome()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveFullscreen()
    }

    @Suppress("DEPRECATION")
    fun enableImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { ctrl ->
                ctrl.hide(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars()
                )
                ctrl.systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        }
    }

    /** 浏览器全屏浏览或视频全屏时同步隐藏顶部标签栏 */
    fun setFullscreenMode(fullscreen: Boolean) {
        fullscreenLocked = fullscreen
        updateTabBarVisibility()
        enableImmersiveFullscreen()
    }

    override fun onDestroy() {
        tabs.forEach { it.destroy() }
        tabs.clear()
        try {
            AudioService.target = null
            stopService(android.content.Intent(this, AudioService::class.java))
        } catch (_: Exception) {
        }
        companion.stop()
        super.onDestroy()
    }

    // ---------- 首页 / 标签页 / 视频源 ----------
    fun showHome() {
        if (homeView == null) {
            HomeScreen(this, container)
            homeView = container.getChildAt(container.childCount - 1)
        }
        fullscreenLocked = false
        currentTab = -1
        showOnly(homeView!!)
    }

    fun showVideoSources() {
        if (videoView == null) {
            VideoSourceScreen(this, container)
            videoView = container.getChildAt(container.childCount - 1)
        }
        fullscreenLocked = false
        currentTab = -1
        showOnly(videoView!!)
    }

    fun openUrl(raw: String) {
        val url = normalizeUrl(raw)
        if (currentTab in tabs.indices) {
            tabs[currentTab].load(url)
            showOnly(tabs[currentTab].root)
        } else {
            newTab(url)
            return
        }
        refreshTabBar()
    }

    fun newTab(raw: String) {
        val url = if (raw.trim() == "about:blank") "about:blank" else normalizeUrl(raw)
        val tab = BrowserScreen(this, container, url)
        tab.onTabUpdate = { refreshTabBar() }
        tabs.add(tab)
        currentTab = tabs.lastIndex
        fullscreenLocked = false
        showOnly(tab.root)
        refreshTabBar(force = true)
    }

    fun closeCurrentTab() = closeTab(currentTab)

    fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        tabs.removeAt(i).destroy()
        fullscreenLocked = false
        if (tabs.isEmpty()) {
            currentTab = -1
            showHome()
        } else {
            currentTab = i.coerceAtMost(tabs.lastIndex)
            showOnly(tabs[currentTab].root)
        }
        refreshTabBar(force = true)
    }

    fun switchTab(i: Int) {
        if (i !in tabs.indices || i == currentTab) return
        currentTab = i
        fullscreenLocked = tabs[i].isFullscreenBrowsing()
        showOnly(tabs[i].root)
        refreshTabBar(force = true)
    }

    private fun currentBrowser(): BrowserScreen? = tabs.getOrNull(currentTab)

    private fun updateTabBarVisibility() {
        val inBrowser = currentTab in tabs.indices
        tabBarScroll.visibility =
            if (inBrowser && tabs.size > 1 && !fullscreenLocked) View.VISIBLE
            else View.GONE
    }

    private fun showOnly(v: View) {
        for (i in 0 until container.childCount) {
            val c = container.getChildAt(i)
            val show = (c === v)
            if (show && c.visibility != View.VISIBLE) {
                c.visibility = View.VISIBLE
                c.alpha = 0f
                c.animate().cancel()
                c.animate().alpha(1f).setDuration(160L).start()
            } else if (!show) {
                c.animate().cancel()
                c.alpha = 1f
                c.visibility = View.GONE
            }
        }
        updateTabBarVisibility()
    }

    /** 顶部暗房胶囊标签轨：仅多标签时显示，紧凑贴顶 */
    private fun refreshTabBar(force: Boolean = false) {
        updateTabBarVisibility()
        val titles = tabs.map { it.pageTitle().ifBlank { "新标签页" } }
        if (!force && titles == lastTabTitles && currentTab == lastActiveTab && tabBar.childCount == titles.size + 1) {
            return
        }
        lastTabTitles = titles
        lastActiveTab = currentTab
        tabBar.removeAllViews()

        titles.forEachIndexed { i, t ->
            val active = (i == currentTab)
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (active) R.drawable.bg_capsule_active else R.drawable.bg_capsule)
                isFocusable = true
                isClickable = true
                setPadding(dp(12), dp(5), dp(8), dp(5))
            }

            if (active) {
                chip.addView(View(this).apply {
                    setBackgroundResource(R.drawable.bg_dot_vermilion)
                    layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(7)
                    }
                })
            }

            val titleTv = TextView(this).apply {
                text = t.take(14)
                textSize = 13f
                setTextColor(getColor(if (active) R.color.ink else R.color.muted))
                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            chip.addView(titleTv)

            val close = TextView(this).apply {
                text = "×"
                textSize = 15f
                setTextColor(getColor(R.color.faint))
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                setPadding(dp(8), dp(1), dp(4), dp(1))
            }
            FocusKit.lift(close, 1.15f) { focused ->
                close.setTextColor(getColor(if (focused) R.color.accent else R.color.faint))
            }
            close.setOnClickListener { closeTab(i) }
            chip.addView(close)

            chip.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(8), 0) }
            FocusKit.lift(chip, 1.04f) { focused ->
                if (!active) {
                    titleTv.setTextColor(getColor(if (focused) R.color.ink else R.color.muted))
                }
            }
            chip.setOnClickListener { switchTab(i) }
            tabBar.addView(chip)
        }

        val add = TextView(this).apply {
            text = "＋"
            textSize = 16f
            setTextColor(getColor(R.color.accent))
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_capsule)
            isFocusable = true
            isClickable = true
            setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        FocusKit.lift(add, 1.06f)
        add.setOnClickListener { newTab("about:blank") }
        tabBar.addView(add)
    }

    @Deprecated("framework back handling")
    override fun onBackPressed() {
        val b = currentBrowser()
        if (b != null) {
            if (b.goBack()) return
            showHome()
            return
        }
        if (videoView?.visibility == View.VISIBLE) {
            showHome()
            return
        }
        super.onBackPressed()
    }

    fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        return if (t.matches(Regex("^[\\w-]+(\\.[\\w-]+)+(:\\d+)?(/.*)?$"))) "https://$t"
        else "https://www.bing.com/search?q=${java.net.URLEncoder.encode(t, "UTF-8")}"
    }

    // ---------- 下载管理 ----------
    fun startDownload(url: String, userAgent: String, contentDisposition: String, mimeType: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = PendingDownload(url, userAgent, contentDisposition, mimeType)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            return
        }
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = PendingDownload(url, userAgent, contentDisposition, mimeType)
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        enqueueDownload(url, userAgent, contentDisposition, mimeType)
    }

    private fun enqueueDownload(url: String, userAgent: String, contentDisposition: String, mimeType: String) {
        try {
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(name)
                setDescription("鸡仔浏览器下载")
                if (mimeType.isNotBlank()) setMimeType(mimeType)
                if (userAgent.isNotBlank()) addRequestHeader("User-Agent", userAgent)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }
            dm.enqueue(req)
            Toast.makeText(this, "开始下载：$name", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "下载失败：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- 语音搜索 ----------
    fun requestVoiceInput(cb: (String) -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceCallback = cb
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
            return
        }
        startVoiceInternal(cb)
    }

    private fun startVoiceInternal(cb: (String) -> Unit) {
        Toast.makeText(this, "请说话…", Toast.LENGTH_SHORT).show()
        VoiceInput.start(
            this,
            onResult = { runOnUiThread { cb(it) } },
            onError = { msg -> runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() } }
        )
    }

    @Deprecated("use ActivityResultLauncher")
    override fun onRequestPermissionsResult(req: Int, perms: Array<String>, res: IntArray) {
        super.onRequestPermissionsResult(req, perms, res)
        val granted = res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED
        when (req) {
            REQ_AUDIO -> {
                val cb = voiceCallback
                voiceCallback = null
                if (granted && cb != null) startVoiceInternal(cb)
                else if (!granted) Toast.makeText(this, "需要麦克风权限才能语音输入", Toast.LENGTH_SHORT).show()
            }
            REQ_NOTIFY, REQ_STORAGE -> {
                val p = pendingDownload
                pendingDownload = null
                if (granted && p != null) enqueueDownload(p.url, p.userAgent, p.contentDisposition, p.mimeType)
                else if (!granted) Toast.makeText(this, "需要权限才能下载", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------- 手机伴侣指令 ----------
    private val keyMap = mapOf(
        "DPAD_UP" to KeyEvent.KEYCODE_DPAD_UP,
        "DPAD_DOWN" to KeyEvent.KEYCODE_DPAD_DOWN,
        "DPAD_LEFT" to KeyEvent.KEYCODE_DPAD_LEFT,
        "DPAD_RIGHT" to KeyEvent.KEYCODE_DPAD_RIGHT,
        "ENTER" to KeyEvent.KEYCODE_DPAD_CENTER,
        "BACK" to KeyEvent.KEYCODE_BACK,
    )

    override fun onRemoteKey(key: String) {
        if (key == "HOME") {
            showHome()
            return
        }
        val code = keyMap[key] ?: return
        val now = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    override fun onRemoteText(text: String) {
        currentBrowser()?.onRemoteText(text) ?: run {
            // 在首页：把文本填进地址栏
            (homeView?.findViewById<android.widget.EditText>(R.id.urlInput))?.let {
                it.setText(text)
                it.setSelection(text.length)
            }
        }
    }

    override fun onRemoteOpen(url: String) {
        openUrl(url)
    }

    /** 投屏：手机发来视频 URL，电视端打开并尝试自动全屏播放 */
    override fun onCast(url: String) {
        if (url.isBlank()) return
        openUrl(url)
        currentBrowser()?.autoPlayVideo()
        Toast.makeText(this, "正在投屏…", Toast.LENGTH_SHORT).show()
    }
}
