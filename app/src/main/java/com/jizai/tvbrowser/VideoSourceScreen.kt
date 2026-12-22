package com.jizai.tvbrowser

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 视频源页（暗房放映厅）：源管理胶囊轨 + 电影海报画廊 + 暗房详情弹窗。
 * - 源配置 JSON 存在本地；只支持合法视频源。
 * - tmdb 类型走 TMDB 官方 API（Key 用户自己填）；json 类型按 { list:[{title,cover,url,desc}] } 解析；
 *   m3u 类型按分组展示直播频道并进 ExoPlayer 播放。
 */
class VideoSourceScreen(private val act: MainActivity, parent: ViewGroup) {

    private val store = VideoSourceStore(act)
    private val d = act.resources.displayMetrics.density
    val root: View = LayoutInflater.from(act).inflate(R.layout.view_videosource, parent, false)

    private val sourceRow: LinearLayout = root.findViewById(R.id.sourceRow)
    private val contentTitle: TextView = root.findViewById(R.id.contentTitle)
    private val contentGrid: GridLayout = root.findViewById(R.id.contentGrid)
    private val emptyView: TextView = root.findViewById(R.id.emptyView)

    private var currentIndex = -1
    private var currentType = "tmdb"
    private var loading = false

    private data class VideoItem(
        val title: String,
        val cover: String,
        val url: String,
        val desc: String
    )

    private fun dp(n: Int) = (n * d).toInt()

    init {
        parent.addView(root)
        refreshSources()
    }

    // ---------- 源列表 ----------
    private fun refreshSources() {
        sourceRow.removeAllViews()
        val sources = store.list()
        sources.forEachIndexed { i, s ->
            sourceRow.addView(makeSourceChip(s, i))
        }
        // ＋ 添加源：暗房发丝线胶囊 + 朱红加号
        val add = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_capsule)
            isFocusable = true
            isClickable = true
            setPadding(dp(24), dp(14), dp(28), dp(14))
        }
        add.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(4), dp(12), dp(4)) }
        add.addView(ImageView(act).apply {
            setImageResource(R.drawable.ic_add)
            setColorFilter(act.getColor(R.color.accent))
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
        })
        add.addView(TextView(act).apply {
            text = "添加源"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.04f
            setTextColor(act.getColor(R.color.accent))
            setPadding(dp(10), 0, 0, 0)
        })
        FocusKit.lift(add, 1.05f)
        add.setOnClickListener { showEditDialog(-1) }
        sourceRow.addView(add)

        if (currentIndex !in sources.indices) {
            currentIndex = sources.indexOfFirst { it.enabled }.takeIf { it >= 0 } ?: -1
        }
        if (currentIndex in sources.indices) loadSource(currentIndex)
        else showEmpty("还没有可用的视频源\n点「＋ 添加源」添加合法视频源")
    }

    private fun makeSourceChip(s: VideoSource, i: Int): View {
        val active = (i == currentIndex)
        val chip = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(if (active) R.drawable.bg_capsule_active else R.drawable.bg_capsule)
            isFocusable = true
            isClickable = true
            setPadding(dp(24), dp(14), dp(24), dp(14))
        }
        chip.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(4), dp(12), dp(4)) }

        if (active) {
            chip.addView(View(act).apply {
                setBackgroundResource(R.drawable.bg_dot_vermilion)
                layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                    marginEnd = dp(10)
                }
            })
        }

        val labelTv = TextView(act).apply {
            text = (if (s.enabled) "" else "（停用）") + s.name
            textSize = 18f
            setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(
                when {
                    !s.enabled -> act.getColor(R.color.faint)
                    active -> act.getColor(R.color.ink)
                    else -> act.getColor(R.color.muted)
                }
            )
            maxLines = 1
        }
        chip.addView(labelTv)

        FocusKit.lift(chip, 1.05f) { focused ->
            if (s.enabled && !active) {
                labelTv.setTextColor(act.getColor(if (focused) R.color.ink else R.color.muted))
            }
        }
        chip.setOnClickListener {
            if (!s.enabled) {
                Toast.makeText(act, "该源已停用，长按可重新启用", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            currentIndex = i
            refreshSources()
        }
        chip.setOnLongClickListener { showManageMenu(i); true }
        return chip
    }

    private fun showManageMenu(i: Int) {
        val s = store.list().getOrNull(i) ?: return
        val items = listOf(
            "编辑" to "MODIFY CONFIG",
            (if (s.enabled) "停用" else "启用") to (if (s.enabled) "DISABLE SOURCE" else "ENABLE SOURCE"),
            "删除" to "REMOVE SOURCE"
        )
        DarkroomDialog.showList(
            ctx = act,
            eyebrow = "SOURCES // MANAGE",
            title = s.name,
            items = items,
            onSelect = { which ->
                when (which) {
                    0 -> showEditDialog(i)
                    1 -> {
                        store.setEnabled(i, !s.enabled)
                        if (!s.enabled) currentIndex = i
                        refreshSources()
                    }
                    2 -> DarkroomDialog.show(
                        ctx = act,
                        eyebrow = "SOURCES // REMOVE",
                        title = "删除视频源？",
                        message = "「${s.name}」",
                        positiveText = "删除",
                        onPositive = { dlg ->
                            store.remove(i)
                            if (currentIndex == i) currentIndex = -1
                            refreshSources()
                            dlg.dismiss()
                        },
                        negativeText = "取消"
                    )
                }
            },
            negativeText = "关闭"
        )
    }

    // ---------- 添加 / 编辑源 ----------
    private fun showEditDialog(index: Int) {
        val existing = store.list().getOrNull(index)
        var type = existing?.type?.takeIf { it in setOf("tmdb", "json", "m3u") } ?: "tmdb"
        val layout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val nameEt = DarkroomDialog.styledInput(act, "源名称（比如：TMDB 热门电影）", existing?.name ?: "")
        val typeBtn = TextView(act).apply {
            textSize = 18f
            setTextColor(act.getColor(R.color.ink))
            setBackgroundResource(R.drawable.bg_capsule)
            isFocusable = true
            isClickable = true
            setPadding(dp(22), dp(14), dp(22), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10), 0, dp(10)) }
            FocusKit.lift(this, 1.04f)
        }
        val urlEt = DarkroomDialog.styledInput(
            act, "接口地址", existing?.apiUrl ?: "https://api.themoviedb.org/3"
        )
        val keyEt = DarkroomDialog.styledInput(act, "API Key（TMDB 在 themoviedb.org 申请）", existing?.apiKey ?: "")
        fun refreshType() {
            typeBtn.text = "类型：${
                when (type) {
                    "tmdb" -> "TMDB"
                    "json" -> "通用 JSON"
                    else -> "M3U 直播"
                }
            }（按确定切换）"
            urlEt.hint = when (type) {
                "tmdb" -> "接口地址"
                "json" -> "JSON 地址（返回 {\"list\":[…]}）"
                else -> "M3U 播放列表地址（https://…/live.m3u）"
            }
            // M3U 不需要 API Key
            keyEt.visibility = if (type == "m3u") View.GONE else View.VISIBLE
        }
        refreshType()
        typeBtn.setOnClickListener {
            type = when (type) {
                "tmdb" -> "json"
                "json" -> "m3u"
                else -> "tmdb"
            }
            refreshType()
        }
        layout.addView(nameEt)
        layout.addView(typeBtn)
        layout.addView(urlEt)
        layout.addView(keyEt)
        layout.addView(TextView(act).apply {
            text = "请只添加合法视频源"
            textSize = 13f
            FocusKit.applyMonoLabel(this, 0.08f)
            setTextColor(act.getColor(R.color.faint))
            setPadding(dp(4), dp(12), 0, 0)
        })

        DarkroomDialog.show(
            ctx = act,
            eyebrow = if (index < 0) "SOURCES // NEW" else "SOURCES // EDIT",
            title = if (index < 0) "添加视频源" else "编辑视频源",
            content = layout,
            widthDp = 620,
            positiveText = "保存",
            onPositive = { dlg ->
                val name = nameEt.text.toString().trim()
                val apiUrl = urlEt.text.toString().trim()
                if (name.isEmpty() || apiUrl.isEmpty()) {
                    Toast.makeText(act, "名称和接口地址不能为空", Toast.LENGTH_SHORT).show()
                    return@show
                }
                val s = VideoSource(name, type, apiUrl, keyEt.text.toString().trim(), true)
                if (index < 0) {
                    store.add(s)
                    currentIndex = store.list().lastIndex
                } else store.update(index, s)
                refreshSources()
                dlg.dismiss()
            },
            negativeText = "取消",
            focusView = nameEt
        )
    }

    // ---------- 内容加载 ----------
    private fun loadSource(i: Int) {
        val s = store.list().getOrNull(i) ?: return
        if (s.type == "tmdb" && s.apiKey.isBlank()) {
            promptTmdbKey(i, s)
            return
        }
        currentType = s.type
        contentTitle.text = s.name
        showEmpty("加载中…")
        loading = true
        val fetcher = when (s.type) {
            "tmdb" -> ::fetchTmdb
            "m3u" -> ::fetchM3u
            else -> ::fetchJson
        }
        fetcher(s) { items ->
            loading = false
            if (items.isEmpty()) showEmpty("没有内容\n检查接口地址和 Key 是否正确")
            else if (s.type == "m3u") renderGroupedGrid(items)
            else renderGrid(items)
        }
    }

    private fun promptTmdbKey(i: Int, s: VideoSource) {
        contentTitle.text = s.name
        showEmpty("该源需要 TMDB API Key")
        val et = DarkroomDialog.styledInput(act, "粘贴你的 TMDB API Key")
        DarkroomDialog.show(
            ctx = act,
            eyebrow = "TMDB // API KEY",
            title = "填写 API Key",
            message = "在 themoviedb.org 注册后免费获取",
            content = et,
            widthDp = 580,
            positiveText = "保存",
            onPositive = { dlg ->
                val key = et.text.toString().trim()
                if (key.isNotEmpty()) {
                    store.update(i, s.copy(apiKey = key))
                    refreshSources()
                }
                dlg.dismiss()
            },
            negativeText = "取消",
            focusView = et
        )
    }

    private fun showEmpty(msg: String) {
        contentGrid.removeAllViews()
        emptyView.visibility = View.VISIBLE
        emptyView.text = msg
    }

    private fun renderGrid(items: List<VideoItem>) {
        emptyView.visibility = View.GONE
        contentGrid.removeAllViews()
        items.forEachIndexed { i, item ->
            contentGrid.addView(makeVideoCard(item, items, i))
        }
    }

    /** M3U 频道：按 group-title 分组显示，暗房放映目录标题样式 */
    private fun renderGroupedGrid(items: List<VideoItem>) {
        emptyView.visibility = View.GONE
        contentGrid.removeAllViews()
        val groups = items.groupBy { it.desc.ifBlank { "全部" } }
        groups.forEach { (group, list) ->
            val header = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(20), 0, dp(12))
            }
            header.addView(View(act).apply {
                setBackgroundColor(act.getColor(R.color.accent))
                layoutParams = LinearLayout.LayoutParams(dp(3), dp(18)).apply {
                    marginEnd = dp(12)
                }
            })
            header.addView(TextView(act).apply {
                text = group
                textSize = 20f
                setTextColor(act.getColor(R.color.ink))
                FocusKit.applySerifDisplay(this, 0.05f)
            })
            header.addView(TextView(act).apply {
                text = String.format("%02d", list.size)
                textSize = 13f
                setTextColor(act.getColor(R.color.faint))
                FocusKit.applyMonoLabel(this, 0.14f)
                setPadding(dp(14), 0, dp(16), 0)
            })
            header.addView(View(act).apply {
                setBackgroundColor(act.getColor(R.color.hairline))
                layoutParams = LinearLayout.LayoutParams(0, dp(1).coerceAtLeast(1), 1f)
            })
            header.layoutParams = GridLayout.LayoutParams().apply {
                columnSpec = GridLayout.spec(0, 4)
                width = GridLayout.LayoutParams.MATCH_PARENT
                height = GridLayout.LayoutParams.WRAP_CONTENT
            }
            contentGrid.addView(header)
            list.forEachIndexed { i, item ->
                contentGrid.addView(makeVideoCard(item, list, i))
            }
        }
    }

    private fun makeVideoCard(item: VideoItem, siblings: List<VideoItem>, pos: Int): View {
        val cols = 4
        val gap = dp(20)
        // 左右 56dp 安全边距，合计 112dp
        val cardW = (act.resources.displayMetrics.widthPixels - dp(112) - gap * (cols - 1)) / cols
        val imgH = cardW * 3 / 2
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_poster_frame)
            isFocusable = true
            isClickable = true
            setPadding(dp(10), dp(10), dp(10), dp(14))
        }
        val lp = GridLayout.LayoutParams().apply {
            width = cardW
            height = GridLayout.LayoutParams.WRAP_CONTENT
            setMargins(0, 0, gap, dp(22))
        }
        card.layoutParams = lp

        val iv = ImageView(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, imgH
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(act.getColor(R.color.surface))
            }
            clipToOutline = true
        }
        card.addView(iv)
        VideoImageLoader.load(item.cover, iv)

        val titleTv = TextView(act).apply {
            text = item.title
            textSize = 18f
            setTextColor(act.getColor(R.color.ink))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(12), dp(4), 0)
        }
        card.addView(titleTv)

        FocusKit.lift(card, 1.045f) { focused ->
            titleTv.setTypeface(titleTv.typeface, if (focused) Typeface.BOLD else Typeface.NORMAL)
        }
        card.setOnClickListener {
            // 直播频道：直接进播放器；普通视频源：走详情弹窗
            if (currentType == "m3u") playChannel(siblings, pos)
            else showDetail(item)
        }
        return card
    }

    /** 直播频道：ExoPlayer 全屏播放，列表用于上下换台 */
    private fun playChannel(items: List<VideoItem>, pos: Int) {
        val intent = android.content.Intent(act, PlayerActivity::class.java).apply {
            putStringArrayListExtra("titles", ArrayList(items.map { it.title }))
            putStringArrayListExtra("urls", ArrayList(items.map { it.url }))
            putStringArrayListExtra("logos", ArrayList(items.map { it.cover }))
            putExtra("index", pos)
        }
        act.startActivity(intent)
    }

    // ---------- 详情弹窗 ----------
    private fun showDetail(item: VideoItem) {
        DarkroomDialog.show(
            ctx = act,
            eyebrow = "SCREENING // DETAIL",
            title = item.title,
            message = item.desc.ifBlank { "暂无简介" },
            widthDp = 620,
            positiveText = "在浏览器中打开",
            onPositive = { dlg ->
                if (item.url.isNotBlank()) act.openUrl(item.url)
                dlg.dismiss()
            },
            negativeText = "取消"
        )
    }

    // ---------- 网络 ----------
    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("User-Agent", "Mozilla/5.0")
            setRequestProperty("Accept", "application/json")
        }
        return conn.inputStream.bufferedReader().readText().also { conn.disconnect() }
    }

    private fun fetchTmdb(s: VideoSource, cb: (List<VideoItem>) -> Unit) {
        Thread {
            try {
                val url = "${s.apiUrl.trimEnd('/')}/movie/popular" +
                        "?api_key=${s.apiKey}&language=zh-CN&page=1"
                val arr = JSONObject(httpGet(url)).optJSONArray("results") ?: JSONArray()
                val items = mutableListOf<VideoItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val poster = o.optString("poster_path")
                    items += VideoItem(
                        title = o.optString("title"),
                        cover = if (poster.isNotBlank() && poster != "null")
                            "https://image.tmdb.org/t/p/w342$poster" else "",
                        url = "https://www.themoviedb.org/movie/${o.optInt("id")}",
                        desc = "评分 ${o.optDouble("vote_average")} · ${o.optString("overview")}"
                    )
                }
                act.runOnUiThread { cb(items) }
            } catch (_: Exception) {
                act.runOnUiThread { cb(emptyList()) }
            }
        }.start()
    }

    private fun fetchJson(s: VideoSource, cb: (List<VideoItem>) -> Unit) {
        Thread {
            try {
                var url = s.apiUrl
                if (s.apiKey.isNotBlank()) {
                    url += (if (url.contains("?")) "&" else "?") + "api_key=${s.apiKey}"
                }
                val arr = JSONObject(httpGet(url)).optJSONArray("list") ?: JSONArray()
                val items = mutableListOf<VideoItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    items += VideoItem(
                        title = o.optString("title"),
                        cover = o.optString("cover"),
                        url = o.optString("url"),
                        desc = o.optString("desc")
                    )
                }
                act.runOnUiThread { cb(items) }
            } catch (_: Exception) {
                act.runOnUiThread { cb(emptyList()) }
            }
        }.start()
    }

    // ---------- M3U 直播源 ----------
    private fun fetchM3u(s: VideoSource, cb: (List<VideoItem>) -> Unit) {
        Thread {
            try {
                val items = parseM3u(httpGet(s.apiUrl))
                act.runOnUiThread { cb(items) }
            } catch (_: Exception) {
                act.runOnUiThread { cb(emptyList()) }
            }
        }.start()
    }

    /**
     * 解析 M3U 播放列表：
     * #EXTINF:-1 tvg-name="CCTV1" tvg-logo="http://…" group-title="央视",CCTV-1 综合
     * http://example.com/cctv1.m3u8
     * → VideoItem(title=频道名, cover=台标, url=流地址, desc=分组名)
     */
    private fun parseM3u(text: String): List<VideoItem> {
        val items = mutableListOf<VideoItem>()
        var pendingName = ""
        var pendingLogo = ""
        var pendingGroup = ""
        // 逗号分割时跳过引号内的逗号
        val commaOutsideQuotes = Regex(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)")
        fun attr(line: String, key: String): String =
            Regex("$key=\"([^\"]*)\"").find(line)?.groupValues?.get(1) ?: ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXTINF")) {
                val display = line.split(commaOutsideQuotes).lastOrNull()?.trim() ?: ""
                val tvgName = attr(line, "tvg-name")
                pendingName = display.ifBlank { tvgName }
                pendingLogo = attr(line, "tvg-logo")
                pendingGroup = attr(line, "group-title")
            } else if (line.isNotBlank() && !line.startsWith("#")) {
                // 流地址行
                val title = pendingName.ifBlank { line.substringAfterLast("/").substringBefore("?") }
                if (title.isNotBlank()) {
                    items += VideoItem(
                        title = title,
                        cover = pendingLogo,
                        url = line,
                        desc = pendingGroup
                    )
                }
                pendingName = ""
                pendingLogo = ""
                pendingGroup = ""
            }
        }
        return items
    }
}
