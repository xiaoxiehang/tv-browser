package com.jizai.tvbrowser

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * 浏览器页（纯 View，无 Fragment）：
 * - 虚拟光标：方向键移动光标，OK 在光标处点击
 * - 视频全屏：WebView customView 机制
 * - 悬浮暗房胶囊工具栏：无操作 4 秒自动隐藏，任意按键唤回
 * - 菜单与嗅探弹窗：统一暗房聚光弹窗体系
 */
class BrowserScreen(private val act: MainActivity, parent: ViewGroup, startUrl: String) {

    companion object {
        private const val STEP = 64f
        private const val HIDE_DELAY = 4000L
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        private const val FOCUS_CSS =
            "(function(){var s=document.getElementById('jizai-focus');" +
                    "if(!s){s=document.createElement('style');s.id='jizai-focus';" +
                    "s.textContent='*:focus{outline:3px solid #FF5A1F!important;outline-offset:2px!important;box-shadow:0 0 12px rgba(255,90,31,0.35)!important}';" +
                    "document.head.appendChild(s);}})()"
        // 视频嗅探：URL 后缀匹配
        private val VIDEO_EXTS =
            listOf(".mp4", ".m3u8", ".flv", ".webm", ".mov", ".mkv", ".avi", ".ts")
        // 视频嗅探：JS 收集页面内 <video> 标签地址
        private const val VIDEO_PROBE_JS =
            "(function(){var r=[];" +
                    "document.querySelectorAll('video').forEach(function(v){" +
                    "if(v.currentSrc)r.push(v.currentSrc);" +
                    "if(v.src)r.push(v.src);" +
                    "v.querySelectorAll('source').forEach(function(s){if(s.src)r.push(s.src);});});" +
                    "return JSON.stringify(r);})()"

        fun isVideoUrl(url: String): Boolean {
            val u = url.lowercase().substringBefore("?").substringBefore("#")
            return VIDEO_EXTS.any { u.endsWith(it) }
        }
    }

    val root: View = LayoutInflater.from(act).inflate(R.layout.view_browser, parent, false)
    private val webView: WebView = root.findViewById(R.id.webView)
    private val cursor: View = root.findViewById(R.id.cursor)
    private val urlBar: TextView = root.findViewById(R.id.urlBar)
    private val progress: ProgressBar = root.findViewById(R.id.progress)
    private val topBar: View = root.findViewById(R.id.topBar)
    private val sniffBtn: ImageButton = root.findViewById(R.id.sniffBtn)
    private val d = act.resources.displayMetrics.density
    private val barInterp = DecelerateInterpolator(2.0f)
    private var mobileUa: String = ""
    private var desktopMode = true
    private var cursorX = 0f
    private var cursorY = 0f
    private var cursorShown = false
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var destroyed = false
    private var castArmed = false
    // 视频嗅探：本页发现的视频地址（去重保序），每次新页面清空
    private val detectedVideos = LinkedHashSet<String>()
    // 嗅探视频的后台播放：加载完成后转后台
    private var bgArmed = false

    /** 标签页标题变化时通知 MainActivity 刷新标签栏 */
    var onTabUpdate: (() -> Unit)? = null

    fun pageTitle(): String = try {
        webView.title ?: ""
    } catch (_: Exception) {
        ""
    }

    fun load(url: String) {
        if (!destroyed) webView.loadUrl(url)
    }

    /** 投屏：页面加载后自动找第一个 video 播放并尝试全屏 */
    fun autoPlayVideo() {
        castArmed = true
        tryCastPlay()
        webView.postDelayed({ if (castArmed) tryCastPlay() }, 4000)
    }

    private fun tryCastPlay() {
        if (destroyed) return
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(!v)return 'no-video';" +
                    "try{v.play()}catch(e){};" +
                    "var r=v.requestFullscreen||v.webkitRequestFullscreen;" +
                    "if(r){try{r.call(v)}catch(e){}}return 'ok'})()",
            null
        )
    }

    private val hideHandler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideTopBar() }

    init {
        parent.addView(root)
        initWebView()

        val homeBtn = root.findViewById<View>(R.id.homeBtn)
        val menuBtn = root.findViewById<View>(R.id.menuBtn)
        FocusKit.lift(homeBtn, 1.07f)
        FocusKit.lift(urlBar, 1.015f)
        FocusKit.lift(menuBtn, 1.07f)
        FocusKit.lift(sniffBtn, 1.08f)
        homeBtn.setOnClickListener { pokeTopBar(); act.showHome() }
        urlBar.setOnClickListener { pokeTopBar(); showUrlDialog() }
        menuBtn.setOnClickListener { showMenu() }
        sniffBtn.setOnClickListener { pokeTopBar(); showSniffDialog() }

        root.isFocusableInTouchMode = true
        root.requestFocus()
        root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                pokeTopBar()
                handleKey(keyCode)
            } else false
        }
        webView.loadUrl(startUrl)
        root.post { showCursor(); scheduleHide() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initWebView() {
        webView.settings.let { ws ->
            ws.javaScriptEnabled = true
            ws.domStorageEnabled = true
            ws.mediaPlaybackRequiresUserGesture = false
            ws.setSupportZoom(true)
            ws.builtInZoomControls = true
            ws.displayZoomControls = false
            ws.loadWithOverviewMode = true
            ws.useWideViewPort = true
            mobileUa = ws.userAgentString
            ws.userAgentString = DESKTOP_UA
        }
        webView.isFocusable = false
        webView.isFocusableInTouchMode = false

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                urlBar.text = prettyUrl(url)
                progress.visibility = View.VISIBLE
                // 新页面：清空上页嗅探到的视频（bgArmed 不清，随 castArmed 模式在 finish 时消费）
                synchronized(detectedVideos) { detectedVideos.clear() }
                updateSniffBtn()
                pokeTopBar()
                onTabUpdate?.invoke()
            }

            override fun onPageFinished(view: WebView, url: String) {
                progress.visibility = View.GONE
                view.evaluateJavascript(FOCUS_CSS, null)
                // 视频嗅探：JS 收集页面内 <video> 地址
                probePageVideos()
                val t = view.title
                val u = view.url
                if (!t.isNullOrBlank() && !u.isNullOrBlank()) act.store.addHistory(t, u)
                if (castArmed) {
                    castArmed = false
                    tryCastPlay()
                }
                if (bgArmed) {
                    bgArmed = false
                    startBackgroundAudio()
                }
                onTabUpdate?.invoke()
            }

            /**
             * 去广告 + 视频嗅探：
             * 子资源 URL 命中广告规则直接返回空响应；
             * 命中视频后缀的记入 detectedVideos（后台线程，UI 更新 post 回主线程）。
             */
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                if (!request.isForMainFrame) {
                    val url = request.url.toString()
                    if (AdBlocker.shouldBlock(url)) {
                        return AdBlocker.emptyResponse()
                    }
                    if (isVideoUrl(url)) {
                        val added = synchronized(detectedVideos) { detectedVideos.add(url) }
                        if (added) webView.post { updateSniffBtn() }
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }
        }
        // 下载：接到系统 DownloadManager，通知栏显示进度
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            act.startDownload(url, userAgent, contentDisposition, mimeType)
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) {
                progress.progress = p
                if (p >= 100) progress.visibility = View.GONE
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = view
                customCallback = callback
                (act.window.decorView as ViewGroup).addView(
                    view,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                topBar.visibility = View.GONE
                hideCursor()
            }

            override fun onHideCustomView() {
                customView?.let { (act.window.decorView as ViewGroup).removeView(it) }
                customView = null
                customCallback?.onCustomViewHidden()
                customCallback = null
                if (!destroyed) {
                    showTopBar()
                    showCursor()
                }
            }
        }
    }

    private fun prettyUrl(url: String): String = url

    fun destroy() {
        if (destroyed) return
        destroyed = true
        hideHandler.removeCallbacks(hideRunnable)
        customView?.let { (act.window.decorView as ViewGroup).removeView(it) }
        customView = null
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    /** 返回键：视频全屏先退全屏；网页能后退就后退；否则返回 false 让 Activity 回首页 */
    fun goBack(): Boolean {
        if (customView != null) {
            webView.webChromeClient?.onHideCustomView()
            return true
        }
        if (webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    // ---------- 悬浮工具栏自动隐藏 ----------
    private fun pokeTopBar() {
        if (destroyed || customView != null) return
        showTopBar()
        scheduleHide()
    }

    private fun showTopBar() {
        if (topBar.visibility != View.VISIBLE) {
            topBar.animate().cancel()
            topBar.visibility = View.VISIBLE
            topBar.alpha = 0f
            topBar.translationY = -28f
            topBar.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(barInterp)
                .start()
        }
    }

    private fun hideTopBar() {
        if (destroyed || customView != null || topBar.visibility != View.VISIBLE) return
        topBar.animate().cancel()
        topBar.animate()
            .alpha(0f)
            .translationY(-28f)
            .setDuration(240L)
            .setInterpolator(barInterp)
            .withEndAction { topBar.visibility = View.GONE }
            .start()
    }

    private fun scheduleHide() {
        hideHandler.removeCallbacks(hideRunnable)
        hideHandler.postDelayed(hideRunnable, HIDE_DELAY)
    }

    // ---------- 虚拟光标 ----------
    private fun showCursor() {
        if (destroyed) return
        cursorShown = true
        cursor.visibility = View.VISIBLE
        if (cursorX == 0f && cursorY == 0f) {
            cursorX = webView.width / 2f
            cursorY = webView.height / 2f
        }
        placeCursor()
    }

    private fun hideCursor() {
        cursorShown = false
        cursor.visibility = View.GONE
    }

    private fun placeCursor() {
        val half = 28 * d
        cursor.x = cursorX - half
        cursor.y = cursorY - half
    }

    private fun moveCursor(dx: Float, dy: Float) {
        if (!cursorShown) { showCursor(); return }
        var nx = cursorX + dx
        var ny = cursorY + dy
        val w = webView.width.toFloat()
        val h = webView.height.toFloat()
        var sx = 0
        var sy = 0
        if (nx < 0) { sx = nx.toInt(); nx = 0f }
        if (nx > w) { sx = (nx - w).toInt(); nx = w }
        if (ny < 0) { sy = ny.toInt(); ny = 0f }
        if (ny > h) { sy = (ny - h).toInt(); ny = h }
        if (sx != 0 || sy != 0) webView.scrollBy(sx, sy)
        cursorX = nx
        cursorY = ny
        placeCursor()
    }

    private fun tapCursor() {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, cursorX, cursorY, 0)
        val up = MotionEvent.obtain(now, now + 80, MotionEvent.ACTION_UP, cursorX, cursorY, 0)
        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        FocusKit.pulse(cursor)
    }

    private fun handleKey(keyCode: Int): Boolean {
        if (customView != null) return false
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> moveCursor(0f, -STEP)
            KeyEvent.KEYCODE_DPAD_DOWN -> moveCursor(0f, STEP)
            KeyEvent.KEYCODE_DPAD_LEFT -> moveCursor(-STEP, 0f)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveCursor(STEP, 0f)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> tapCursor()
            KeyEvent.KEYCODE_MENU -> showMenu()
            else -> return false
        }
        return true
    }

    // ---------- 暗房对话框 ----------
    private fun showUrlDialog() {
        val et = DarkroomDialog.styledInput(act, "输入网址或关键词", webView.url ?: "").apply {
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelection(text.length)
        }
        lateinit var dlg: android.app.Dialog
        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                act.openUrl(et.text.toString())
                dlg.dismiss()
                true
            } else false
        }
        dlg = DarkroomDialog.show(
            ctx = act,
            eyebrow = "NAVIGATION // URL",
            title = "打开网址",
            content = et,
            widthDp = 620,
            positiveText = "前往",
            onPositive = { d ->
                act.openUrl(et.text.toString())
                d.dismiss()
            },
            negativeText = "取消",
            focusView = et
        )
    }

    /** 暗房大按钮菜单（完整保留 11 项功能） */
    private fun showMenu() {
        pokeTopBar()
        val uaItem = if (desktopMode) "切换 UA：手机版" else "切换 UA：桌面版"
        val uaSub = if (desktopMode) "CURRENT: DESKTOP" else "CURRENT: MOBILE"
        val defs = listOf(
            Triple("刷新", "", { webView.reload() }),
            Triple("前进", "", { if (webView.canGoForward()) webView.goForward() }),
            Triple(uaItem, uaSub, {
                desktopMode = !desktopMode
                webView.settings.userAgentString = if (desktopMode) DESKTOP_UA else mobileUa
                webView.reload()
            }),
            Triple("放大", "", { webView.zoomIn() }),
            Triple("缩小", "", { webView.zoomOut() }),
            Triple("加入书签", "", {
                val u = webView.url
                if (!u.isNullOrBlank()) {
                    act.store.add(webView.title ?: u, u)
                    Toast.makeText(act, "已加入书签", Toast.LENGTH_SHORT).show()
                }
            }),
            Triple("手机遥控", "COMPANION", { QrDialog.show(act) }),
            Triple("后台播放", "BACKGROUND AUDIO", { startBackgroundAudio() }),
            Triple("新标签页", "", { act.newTab("about:blank") }),
            Triple("关闭标签页", "", { act.closeCurrentTab() }),
            Triple("返回主页", "", { act.showHome() }),
        )

        DarkroomDialog.showList(
            ctx = act,
            eyebrow = "BROWSER // MENU",
            title = "菜单",
            items = defs.map { it.first to it.second },
            onSelect = { idx -> defs[idx].third.invoke() },
            negativeText = "关闭",
            widthDp = 520
        )
    }

    // ---------- 视频嗅探 ----------
    /** JS 探测页面内 <video> 标签地址，合并进 detectedVideos */
    private fun probePageVideos() {
        if (destroyed) return
        webView.evaluateJavascript(VIDEO_PROBE_JS) { result ->
            if (destroyed) return@evaluateJavascript
            try {
                val arr = JSONArray(result)
                var added = false
                for (i in 0 until arr.length()) {
                    val u = arr.optString(i)
                    if (u.isNotBlank() && synchronized(detectedVideos) { detectedVideos.add(u) }) added = true
                }
                if (added) updateSniffBtn()
            } catch (_: Exception) {
            }
        }
    }

    /** 顶部栏嗅探按钮：有视频时显示 */
    private fun updateSniffBtn() {
        if (destroyed) return
        val (empty, count) = synchronized(detectedVideos) { Pair(detectedVideos.isEmpty(), detectedVideos.size) }
        if (empty) {
            sniffBtn.visibility = View.GONE
        } else {
            sniffBtn.contentDescription = "发现 $count 个可播放视频"
            sniffBtn.visibility = View.VISIBLE
        }
    }

    /** 地址拆分为文件名 + 域名 */
    private fun videoParts(url: String): Pair<String, String> {
        return try {
            val uri = Uri.parse(url)
            val seg = uri.lastPathSegment?.substringBefore("?")?.trim().orEmpty()
            val host = uri.host.orEmpty()
            val name = when {
                seg.isBlank() -> host.ifBlank { url.take(48) }
                seg.length > 30 -> "…${seg.takeLast(28)}"
                else -> seg
            }
            name to host
        } catch (_: Exception) {
            url.take(48) to ""
        }
    }

    private fun videoLabel(url: String): String {
        val (name, host) = videoParts(url)
        return if (host.isNotBlank() && name != host) "$name · $host" else name
    }

    /** 嗅探列表暗房弹窗 */
    private fun showSniffDialog() {
        val videos = synchronized(detectedVideos) { detectedVideos.toList() }
        if (videos.isEmpty()) {
            Toast.makeText(act, "本页暂未发现视频", Toast.LENGTH_SHORT).show()
            return
        }
        DarkroomDialog.showList(
            ctx = act,
            eyebrow = "MEDIA // DETECTED",
            title = "发现 ${videos.size} 个视频",
            items = videos.map { videoParts(it) },
            onSelect = { which -> showVideoActions(videos[which]) },
            negativeText = "关闭",
            widthDp = 620
        )
    }

    /** 单个视频的操作：播放 / 下载 / 后台播放 */
    private fun showVideoActions(url: String) {
        val actions = listOf(
            "播放" to "PLAYER / WEBVIEW",
            "下载" to "SYSTEM DOWNLOAD",
            "后台播放" to "BACKGROUND AUDIO"
        )
        DarkroomDialog.showList(
            ctx = act,
            eyebrow = "MEDIA // ACTION",
            title = videoLabel(url),
            items = actions,
            onSelect = { which ->
                when (which) {
                    0 -> playSniffed(url)
                    1 -> act.startDownload(url, DESKTOP_UA, "", "")
                    2 -> {
                        bgArmed = true
                        webView.loadUrl(url)
                    }
                }
            },
            negativeText = "取消",
            widthDp = 560
        )
    }

    /** 播放嗅探到的视频：HLS 走播放器，其他走 WebView */
    private fun playSniffed(url: String) {
        if (url.lowercase().substringBefore("?").substringBefore("#").endsWith(".m3u8")) {
            val intent = Intent(act, PlayerActivity::class.java).apply {
                putStringArrayListExtra("titles", arrayListOf(videoLabel(url)))
                putStringArrayListExtra("urls", arrayListOf(url))
                putStringArrayListExtra("logos", arrayListOf(""))
                putExtra("index", 0)
            }
            act.startActivity(intent)
        } else {
            act.openUrl(url)
        }
    }

    /** 后台音频：把当前 WebView 交给前台 Service 保活，通知栏可暂停/关闭 */
    private fun startBackgroundAudio() {
        AudioService.target = webView
        val intent = Intent(act, AudioService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 26) act.startForegroundService(intent)
            else act.startService(intent)
            Toast.makeText(act, "已转入后台播放，按主页键可切出", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(act, "后台播放启动失败", Toast.LENGTH_SHORT).show()
        }
    }

    /** 手机伴侣发来的文本：注入到网页输入框 */
    fun onRemoteText(text: String) {
        val q = JSONObject.quote(text)
        webView.evaluateJavascript(
            "(function(){var T=$q;var el=document.activeElement;" +
                    "if(el&&(el.tagName==='INPUT'||el.tagName==='TEXTAREA')){" +
                    "el.focus();var s=el.selectionStart||el.value.length,e=el.selectionEnd||s;" +
                    "el.value=el.value.slice(0,s)+T+el.value.slice(e);" +
                    "el.dispatchEvent(new Event('input',{bubbles:true}));}" +
                    "else if(el&&el.isContentEditable){el.focus();document.execCommand('insertText',false,T);}" +
                    "})()", null,
        )
    }
}
