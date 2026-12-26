package com.jizai.tvbrowser

import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** 首页（暗房聚光）：报头栏 + 中枢搜索光圈 + 策展操作轨 + 书签索引画板 + 历史场记条 */
class HomeScreen(private val act: MainActivity, parent: ViewGroup) {

    private val store = act.store
    private val d = act.resources.displayMetrics.density
    val root: View = LayoutInflater.from(act).inflate(R.layout.view_home, parent, false)
    private val stage: DarkroomStageLayout = root.findViewById(R.id.homeStage)
    private val urlInput: EditText = root.findViewById(R.id.urlInput)
    private val searchBox: View = root.findViewById(R.id.searchBox)
    private val searchIcon: ImageView = root.findViewById(R.id.searchIcon)
    private val bookmarkRow: LinearLayout = root.findViewById(R.id.bookmarkRow)
    private val historyRow: LinearLayout = root.findViewById(R.id.historyRow)
    private val emptyBookmark: View = root.findViewById(R.id.emptyBookmark)
    private val emptyHistory: View = root.findViewById(R.id.emptyHistory)
    private val bookmarkCount: TextView = root.findViewById(R.id.bookmarkCount)
    private val historyCount: TextView = root.findViewById(R.id.historyCount)

    private fun dp(n: Int) = (n * d).toInt()

    init {
        parent.addView(root)

        root.findViewById<TextView>(R.id.verLabel).text =
            "${act.getString(R.string.app_tagline)} · v${versionName()}"
        root.findViewById<TextView>(R.id.lanLabel).text =
            "LAN  ${act.companion.lanIp}"

        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) { go(); true } else false
        }
        urlInput.setOnFocusChangeListener { _, hasFocus ->
            searchBox.setBackgroundResource(
                if (hasFocus) R.drawable.bg_search_focus else R.drawable.bg_search_idle
            )
            searchIcon.setColorFilter(act.getColor(if (hasFocus) R.color.accent else R.color.muted))
            if (hasFocus) stage.focusOn(searchBox)
        }

        val goBtn = root.findViewById<View>(R.id.goBtn)
        FocusKit.lift(goBtn, 1.05f)
        goBtn.setOnClickListener { go() }

        val voiceBtn = root.findViewById<ImageButton>(R.id.voiceBtn)
        FocusKit.lift(voiceBtn, 1.08f) { focused ->
            voiceBtn.setColorFilter(act.getColor(if (focused) R.color.accent else R.color.ink))
        }
        voiceBtn.setOnClickListener { startVoice() }

        bindActionBar(R.id.companionCard, R.id.companionIdx, R.id.companionIcon) { QrDialog.show(act) }
        bindActionBar(R.id.addCard, R.id.addIdx, R.id.addIcon) { showAddDialog() }
        bindActionBar(R.id.clearCard, R.id.clearIdx, R.id.clearIcon) {
            DarkroomDialog.show(
                ctx = act,
                eyebrow = "HISTORY // CLEAR",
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
        bindActionBar(R.id.videoCard, R.id.videoIdx, R.id.videoIcon) { act.showVideoSources() }

        refresh()
    }

    private fun bindActionBar(cardId: Int, idxId: Int, iconId: Int, onClick: () -> Unit) {
        val card = root.findViewById<View>(cardId)
        val idx = root.findViewById<TextView>(idxId)
        val icon = root.findViewById<ImageView>(iconId)
        FocusKit.lift(card, 1.035f) { focused ->
            idx.setTextColor(act.getColor(if (focused) R.color.accent else R.color.faint))
            icon.setColorFilter(act.getColor(if (focused) R.color.accent else R.color.ink))
        }
        card.setOnClickListener { onClick() }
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

    fun refresh() {
        val bms = store.list()
        bookmarkRow.removeAllViews()
        bms.forEachIndexed { idx, b ->
            bookmarkRow.addView(makeBookmarkCard(b, idx))
        }
        emptyBookmark.visibility = if (bms.isEmpty()) View.VISIBLE else View.GONE
        bookmarkCount.text = if (bms.isEmpty()) "" else String.format("%02d 个", bms.size)

        val his = store.history()
        historyRow.removeAllViews()
        his.forEach { h ->
            historyRow.addView(makeHistoryCard(h))
        }
        emptyHistory.visibility = if (his.isEmpty()) View.VISIBLE else View.GONE
        historyCount.text = if (his.isEmpty()) "" else String.format("%02d 条", his.size)
    }

    /** 暗房书签索引画板：抛弃彩虹色块，采用编号 + 宋体感水印字 + 暖白标题 + 等宽域名 */
    private fun makeBookmarkCard(b: Bookmark, index: Int): View {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            isFocusable = true
            isClickable = true
            setPadding(dp(22), dp(18), dp(22), dp(18))
        }
        card.layoutParams = LinearLayout.LayoutParams(dp(284), dp(134)).apply {
            setMargins(0, dp(4), dp(14), dp(4))
        }

        val title = b.title.ifBlank { b.url }
        val domain = domainOf(b.url)
        val letter = title.firstOrNull()?.toString()?.uppercase() ?: "·"

        val topRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val numTv = TextView(act).apply {
            text = String.format("%02d", index + 1)
            textSize = 12f
            setTextColor(act.getColor(R.color.faint))
            FocusKit.applyMonoLabel(this, 0.16f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val monoTv = TextView(act).apply {
            text = letter
            textSize = 24f
            setTextColor(0xFF423D36.toInt())
            FocusKit.applySerifDisplay(this, 0.04f)
        }
        topRow.addView(numTv)
        topRow.addView(monoTv)
        card.addView(topRow)

        // 撑开底部空间
        card.addView(View(act).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        card.addView(TextView(act).apply {
            text = title
            textSize = 20f
            setTextColor(act.getColor(R.color.ink))
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        card.addView(TextView(act).apply {
            text = domain
            textSize = 13f
            setTextColor(act.getColor(R.color.muted))
            FocusKit.applyMonoLabel(this, 0.04f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        })

        FocusKit.lift(card, 1.05f) { focused ->
            numTv.setTextColor(act.getColor(if (focused) R.color.accent else R.color.faint))
            monoTv.setTextColor(if (focused) act.getColor(R.color.accent) else 0xFF423D36.toInt())
        }

        card.setOnClickListener { act.openUrl(b.url) }
        card.setOnLongClickListener {
            DarkroomDialog.show(
                ctx = act,
                eyebrow = "BOOKMARKS // REMOVE",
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
        return card
    }

    /** 暗房历史场记条：低矮修长、左侧刻度条，与书签形成明确视觉层级区分 */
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
            FocusKit.applyMonoLabel(this, 0.04f)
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
            eyebrow = "BOOKMARKS // NEW",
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
