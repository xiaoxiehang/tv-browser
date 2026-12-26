package com.jizai.tvbrowser

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 融合版首页（航拍极简首屏 + 暗房沉浸历史区）：
 * - 第一屏：暗调暮色雪峰壁纸（微幅呼吸动效）+ 左上实时时钟 + 右上网络与手机遥控 + 居中暗磨砂搜索 + 底部 Dock
 * - 第二屏（按 ↓ 展开）：暗房历史记录场记条 + 清空历史
 */
class HomeScreen(private val act: MainActivity, parent: ViewGroup) {

    private val store = act.store
    private val d = act.resources.displayMetrics.density
    val root: View = LayoutInflater.from(act).inflate(R.layout.view_home, parent, false)

    private val aerialBg: ImageView = root.findViewById(R.id.aerialBg)
    private val heroStage: View = root.findViewById(R.id.heroStage)
    private val clockTime: TextView = root.findViewById(R.id.clockTime)
    private val clockDate: TextView = root.findViewById(R.id.clockDate)
    private val urlInput: EditText = root.findViewById(R.id.urlInput)
    private val searchBox: View = root.findViewById(R.id.searchBox)
    private val searchIcon: ImageView = root.findViewById(R.id.searchIcon)
    private val dockActiveLabel: TextView = root.findViewById(R.id.dockActiveLabel)
    private val bookmarkRow: LinearLayout = root.findViewById(R.id.bookmarkRow)
    private val historyRow: LinearLayout = root.findViewById(R.id.historyRow)
    private val emptyHistory: View = root.findViewById(R.id.emptyHistory)
    private val historyCount: TextView = root.findViewById(R.id.historyCount)
    private val scrollCue: TextView = root.findViewById(R.id.scrollCue)

    private val clockHandler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.CHINA)
    private val dateFmt = SimpleDateFormat("M月d日 EEEE", Locale.CHINA)
    private var bgAnim: ObjectAnimator? = null

    /** 克制的暗调低饱和品牌色微光（用于 Dock 书签字母圆标，避免高饱和色块） */
    private val dockAccentTints = intArrayOf(
        0xFFE86A82.toInt(), // 柔玫粉
        0xFF6BA6FF.toInt(), // 雾海蓝
        0xFF62C894.toInt(), // 松林绿
        0xFFF2AA5A.toInt(), // 暖琥珀
        0xFFB58EFF.toInt(), // 暮色紫
        0xFF5FCAC0.toInt()  // 青岚色
    )

    private val clockTicker = object : Runnable {
        override fun run() {
            updateClock()
            clockHandler.postDelayed(this, 15_000L)
        }
    }

    private fun dp(n: Int) = (n * d).toInt()

    init {
        parent.addView(root)

        val ver = versionName()
        root.findViewById<TextView>(R.id.verLabel).text =
            if (ver.isNotBlank()) "鸡仔浏览器 v$ver · 暮色雪峰" else "鸡仔浏览器 · 暮色雪峰"
        val ip = act.companion.lanIp
        root.findViewById<TextView>(R.id.lanLabel).text =
            if (ip.isNotBlank()) "Wi-Fi · $ip" else "Wi-Fi 已连接"

        // 按电视实际视口高度锁定第一屏最小高度，并按比例居中搜索胶囊宽度（兼顾 xhdpi 960dp 与 mdpi 1920dp）
        root.post {
            if (root.height > 0) {
                heroStage.minimumHeight = root.height
            }
            if (root.width > 0) {
                val targetW = (root.width * 0.50f).toInt()
                    .coerceIn(dp(600), dp(900))
                    .coerceAtMost(root.width - dp(112))
                val lp = searchBox.layoutParams
                if (lp.width != targetW) {
                    lp.width = targetW
                    searchBox.layoutParams = lp
                }
            }
        }

        // 时钟与微幅呼吸动效随挂载生命周期启停
        updateClock()
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                clockHandler.removeCallbacks(clockTicker)
                clockHandler.post(clockTicker)
                startBackdropDrift()
            }

            override fun onViewDetachedFromWindow(v: View) {
                clockHandler.removeCallbacks(clockTicker)
                bgAnim?.cancel()
                bgAnim = null
            }
        })
        if (root.isAttachedToWindow) {
            clockHandler.post(clockTicker)
            startBackdropDrift()
        }

        // 搜索框与按钮
        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) { go(); true } else false
        }
        urlInput.setOnFocusChangeListener { _, hasFocus ->
            searchBox.setBackgroundResource(
                if (hasFocus) R.drawable.bg_search_focus else R.drawable.bg_search_glass_idle
            )
            searchIcon.setColorFilter(
                if (hasFocus) act.getColor(R.color.accent) else 0xC2EFE9DD.toInt()
            )
        }

        val goBtn = root.findViewById<View>(R.id.goBtn)
        FocusKit.lift(goBtn, 1.05f)
        goBtn.setOnClickListener { go() }

        val voiceBtn = root.findViewById<ImageButton>(R.id.voiceBtn)
        FocusKit.lift(voiceBtn, 1.08f) { focused ->
            voiceBtn.setColorFilter(act.getColor(if (focused) R.color.accent else R.color.ink))
        }
        voiceBtn.setOnClickListener { startVoice() }

        // 右上「手机遥控」高频入口
        val companionCard = root.findViewById<View>(R.id.companionCard)
        val companionIcon = root.findViewById<ImageView>(R.id.companionIcon)
        FocusKit.lift(companionCard, 1.05f) { focused ->
            companionIcon.setColorFilter(act.getColor(if (focused) R.color.accent else R.color.ink))
        }
        companionCard.setOnClickListener { QrDialog.show(act) }

        // 第二屏「清空历史」胶囊
        val clearCard = root.findViewById<View>(R.id.clearCard)
        val clearIcon = root.findViewById<ImageView>(R.id.clearIcon)
        val clearText = root.findViewById<TextView>(R.id.clearText)
        FocusKit.lift(clearCard, 1.05f) { focused ->
            val c = act.getColor(if (focused) R.color.accent else R.color.muted)
            clearIcon.setColorFilter(c)
            clearText.setTextColor(c)
        }
        clearCard.setOnClickListener {
            DarkroomDialog.show(
                ctx = act,
                eyebrow = "HISTORY · CLEAR",
                title = "清空历史记录？",
                message = "将删除全部浏览记录，书签不受影响。",
                positiveText = "清空",
                onPositive = { dlg ->
                    store.clearHistory()
                    refresh()
                    dlg.dismiss()
                },
                negativeText = "取消"
            )
        }

        refresh()
    }

    private fun updateClock() {
        val now = Date()
        clockTime.text = timeFmt.format(now)
        clockDate.text = dateFmt.format(now)
    }

    /** 极慢微幅呼吸缩放（1.0 → 1.055 / 26 秒），硬件合成层零卡顿 */
    private fun startBackdropDrift() {
        if (bgAnim != null) return
        aerialBg.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        bgAnim = ObjectAnimator.ofPropertyValuesHolder(
            aerialBg,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.055f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.055f)
        ).apply {
            duration = 26_000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun versionName(): String = try {
        act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: ""
    } catch (_: Exception) { "" }

    private fun go() {
        val t = urlInput.text.toString().trim()
        if (t.isNotEmpty()) act.openUrl(t)
    }

    /** 语音搜索：识别结果填入搜索框，不自动提交 */
    private fun startVoice() {
        act.requestVoiceInput { text ->
            urlInput.setText(text)
            urlInput.setSelection(text.length)
        }
    }

    private fun setDockLabel(text: String) {
        if (dockActiveLabel.text == text) return
        dockActiveLabel.animate().cancel()
        dockActiveLabel.alpha = 0.45f
        dockActiveLabel.text = text
        dockActiveLabel.animate().alpha(1f).setDuration(140L).start()
    }

    fun refresh() {
        val bms = store.list()
        bookmarkRow.removeAllViews()

        bms.forEach { b ->
            bookmarkRow.addView(makeBookmarkDockTile(b))
        }

        if (bms.isNotEmpty()) {
            // 书签与功能入口间的极淡竖分隔线
            bookmarkRow.addView(View(act).apply {
                setBackgroundColor(0x24EFE9DD)
                layoutParams = LinearLayout.LayoutParams(dp(1).coerceAtLeast(1), dp(46)).apply {
                    setMargins(dp(10), 0, dp(10), 0)
                }
            })
        }

        // Dock 常驻入口：视频源 + 添加书签
        bookmarkRow.addView(
            makeUtilityDockTile(
                iconRes = R.drawable.ic_video,
                label = act.getString(R.string.action_video),
                activeText = "${act.getString(R.string.action_video)}  ·  ${act.getString(R.string.action_video_desc)}",
                tintColor = act.getColor(R.color.accent)
            ) { act.showVideoSources() }
        )
        bookmarkRow.addView(
            makeUtilityDockTile(
                iconRes = R.drawable.ic_add,
                label = "添加",
                activeText = "${act.getString(R.string.action_add)}  ·  ${act.getString(R.string.action_add_desc)}",
                tintColor = act.getColor(R.color.ink)
            ) { showAddDialog() }
        )

        dockActiveLabel.text = if (bms.isNotEmpty()) {
            val first = bms.first()
            "${first.title.ifBlank { first.url }}  ·  ${domainOf(first.url)}"
        } else {
            "点「添加」收藏常用网站，或直接搜索"
        }

        val his = store.history()
        historyRow.removeAllViews()
        his.forEach { h ->
            historyRow.addView(makeHistoryCard(h))
        }
        emptyHistory.visibility = if (his.isEmpty()) View.VISIBLE else View.GONE
        historyCount.text = if (his.isEmpty()) "" else String.format("%02d 条", his.size)
        scrollCue.text = if (his.isEmpty()) "↓ 历史记录与管理" else "↓ 历史记录（${his.size}）"
    }

    /** Dock 书签方砖：深色半透明磨砂底 + 低饱和微光圆标字母 + 底部微标签 */
    private fun makeBookmarkDockTile(b: Bookmark): View {
        val title = b.title.ifBlank { b.url }
        val domain = domainOf(b.url)
        val letter = title.firstOrNull()?.toString()?.uppercase() ?: "·"
        val tint = dockAccentTints[(domain.hashCode() and Int.MAX_VALUE) % dockAccentTints.size]
        val softBg = (tint and 0x00FFFFFF) or 0x26000000

        val tile = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_dock_tile)
            isFocusable = true
            isClickable = true
            setPadding(dp(8), dp(12), dp(8), dp(10))
        }
        tile.layoutParams = LinearLayout.LayoutParams(dp(98), dp(98)).apply {
            setMargins(dp(7), dp(4), dp(7), dp(4))
        }

        val badge = TextView(act).apply {
            text = letter
            textSize = 24f
            setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD), Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(tint)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(softBg)
            }
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        tile.addView(badge)

        val nameTv = TextView(act).apply {
            text = title
            textSize = 12f
            setTextColor(0xC8EFE9DD.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(dp(2), dp(7), dp(2), 0)
        }
        tile.addView(nameTv)

        FocusKit.lift(tile, 1.10f) { focused ->
            nameTv.setTextColor(if (focused) act.getColor(R.color.ink) else 0xC8EFE9DD.toInt())
            if (focused) setDockLabel("$title  ·  $domain")
        }

        tile.setOnClickListener { act.openUrl(b.url) }
        tile.setOnLongClickListener {
            DarkroomDialog.show(
                ctx = act,
                eyebrow = "BOOKMARKS · REMOVE",
                title = "删除书签？",
                message = "「${title}」\n${b.url}",
                positiveText = "删除",
                onPositive = { dlg ->
                    store.remove(b.url)
                    refresh()
                    dlg.dismiss()
                },
                negativeText = "取消"
            )
            true
        }
        return tile
    }

    /** Dock 功能方砖（视频源 / 添加书签） */
    private fun makeUtilityDockTile(
        iconRes: Int,
        label: String,
        activeText: String,
        tintColor: Int,
        onClick: () -> Unit
    ): View {
        val softBg = (tintColor and 0x00FFFFFF) or 0x22000000
        val tile = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_dock_tile)
            isFocusable = true
            isClickable = true
            setPadding(dp(8), dp(12), dp(8), dp(10))
        }
        tile.layoutParams = LinearLayout.LayoutParams(dp(98), dp(98)).apply {
            setMargins(dp(7), dp(4), dp(7), dp(4))
        }

        val iconWrap = LinearLayout(act).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(softBg)
            }
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        val iv = ImageView(act).apply {
            setImageResource(iconRes)
            setColorFilter(tintColor)
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
        }
        iconWrap.addView(iv)
        tile.addView(iconWrap)

        val nameTv = TextView(act).apply {
            text = label
            textSize = 12f
            setTextColor(0xC8EFE9DD.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(dp(2), dp(7), dp(2), 0)
        }
        tile.addView(nameTv)

        FocusKit.lift(tile, 1.10f) { focused ->
            nameTv.setTextColor(if (focused) act.getColor(R.color.ink) else 0xC8EFE9DD.toInt())
            if (focused) {
                iv.setColorFilter(act.getColor(R.color.accent))
                setDockLabel(activeText)
            } else {
                iv.setColorFilter(tintColor)
            }
        }
        tile.setOnClickListener { onClick() }
        return tile
    }

    /** 第二屏暗房历史场记条（无框暖墨卡片 + 左侧刻度条） */
    private fun makeHistoryCard(h: Bookmark): View {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.bg_card)
            isFocusable = true
            isClickable = true
            setPadding(dp(18), dp(16), dp(22), dp(16))
            gravity = Gravity.CENTER_VERTICAL
        }
        card.layoutParams = LinearLayout.LayoutParams(dp(316), dp(82)).apply {
            setMargins(0, dp(4), dp(14), dp(4))
        }

        val tick = View(act).apply {
            setBackgroundColor(act.getColor(R.color.hairline_strong))
            layoutParams = LinearLayout.LayoutParams(dp(3), dp(34)).apply {
                marginEnd = dp(16)
            }
        }
        card.addView(tick)

        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = h.title.ifBlank { h.url }
        col.addView(TextView(act).apply {
            text = title
            textSize = 18f
            setTextColor(act.getColor(R.color.ink))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(TextView(act).apply {
            text = domainOf(h.url)
            textSize = 13f
            setTextColor(act.getColor(R.color.faint))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        })
        card.addView(col)

        FocusKit.lift(card, 1.04f) { focused ->
            tick.setBackgroundColor(act.getColor(if (focused) R.color.accent else R.color.hairline_strong))
        }
        card.setOnClickListener { act.openUrl(h.url) }
        return card
    }

    private fun domainOf(url: String): String = try {
        var host = java.net.URI(url).host ?: url
        if (host.startsWith("www.")) host = host.substring(4)
        host
    } catch (_: Exception) { url }

    private fun showAddDialog() {
        val layout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val titleEt = DarkroomDialog.styledInput(act, "名称（比如：B站）")
        val urlEt = DarkroomDialog.styledInput(act, "网址（比如：bilibili.com）")
        layout.addView(titleEt)
        layout.addView(urlEt)

        DarkroomDialog.show(
            ctx = act,
            eyebrow = "BOOKMARKS · NEW",
            title = "添加书签",
            content = layout,
            positiveText = "保存",
            onPositive = { dlg ->
                val url = urlEt.text.toString().trim()
                if (url.isNotEmpty()) {
                    store.add(titleEt.text.toString().trim(), url)
                    refresh()
                }
                dlg.dismiss()
            },
            negativeText = "取消",
            focusView = titleEt
        )
    }
}
