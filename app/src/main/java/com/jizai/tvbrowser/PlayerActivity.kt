package com.jizai.tvbrowser

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * 直播播放器（暗房放映厅控制层）：ExoPlayer 全屏播放。
 * - D-pad 上/下：上一个/下一个频道（控制条隐藏时）
 * - D-pad 中键：调出暗房播放控制条（暂停/进度等）
 * - 返回键：先收控制条，再按退出
 * - 支持 HLS(.m3u8) 与 MP4 等直链
 * - 播放失败只 Toast 提示，不自动切源
 */
class PlayerActivity : Activity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var channelHud: View
    private lateinit var channelIndex: TextView
    private lateinit var channelTitle: TextView
    private lateinit var channelHint: TextView
    private var titles: List<String> = emptyList()
    private var urls: List<String> = emptyList()
    private var index = 0

    private val hudHandler = Handler(Looper.getMainLooper())
    private val hudInterp = DecelerateInterpolator(2.0f)
    private val hideHudRunnable = Runnable {
        if (!playerView.isControllerFullyVisible) setHudVisible(false)
    }

    override fun onCreate(st: Bundle?) {
        super.onCreate(st)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        titles = intent.getStringArrayListExtra("titles") ?: emptyList()
        urls = intent.getStringArrayListExtra("urls") ?: emptyList()
        index = intent.getIntExtra("index", 0)
        if (urls.isEmpty()) {
            Toast.makeText(this, "没有可播放的地址", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        index = index.coerceIn(urls.indices)

        setContentView(R.layout.activity_player)
        enableImmersiveFullscreen()
        playerView = findViewById(R.id.playerView)
        channelHud = findViewById(R.id.channelHud)
        channelIndex = findViewById(R.id.channelIndex)
        channelTitle = findViewById(R.id.channelTitle)
        channelHint = findViewById(R.id.channelHint)

        channelHint.text = if (urls.size > 1) "▲▼ 换台 · OK 控制" else "OK 控制 · 返回退出"

        // 绑定暗房焦点动效至自定义控制按钮
        listOf(
            androidx.media3.ui.R.id.exo_rew,
            androidx.media3.ui.R.id.exo_play_pause,
            androidx.media3.ui.R.id.exo_ffwd
        ).forEach { id ->
            playerView.findViewById<View>(id)?.let { btn ->
                FocusKit.lift(btn, 1.09f)
            }
        }

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            if (visibility == View.VISIBLE) {
                hudHandler.removeCallbacks(hideHudRunnable)
                setHudVisible(true)
            } else {
                setHudVisible(false)
            }
        })

        val p = ExoPlayer.Builder(this).build()
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(
                    this@PlayerActivity,
                    "播放失败：${titles.getOrNull(index) ?: ""}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        })
        player = p
        playerView.player = p
        playerView.requestFocus()
        playAt(index)
    }

    private fun setHudVisible(show: Boolean) {
        if (show) {
            if (channelHud.visibility != View.VISIBLE) {
                channelHud.animate().cancel()
                channelHud.visibility = View.VISIBLE
                channelHud.alpha = 0f
                channelHud.translationY = -18f
                channelHud.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(200L)
                    .setInterpolator(hudInterp)
                    .start()
            }
        } else if (channelHud.visibility == View.VISIBLE) {
            channelHud.animate().cancel()
            channelHud.animate()
                .alpha(0f)
                .translationY(-18f)
                .setDuration(220L)
                .setInterpolator(hudInterp)
                .withEndAction { channelHud.visibility = View.GONE }
                .start()
        }
    }

    private fun showChannelBanner() {
        val name = titles.getOrNull(index).orEmpty().ifBlank { "视频播放" }
        channelIndex.text = if (urls.size > 1) {
            String.format("CHANNEL  %02d / %02d", index + 1, urls.size)
        } else {
            "PLAYING // STREAM"
        }
        channelTitle.text = name
        setHudVisible(true)
        hudHandler.removeCallbacks(hideHudRunnable)
        hudHandler.postDelayed(hideHudRunnable, 3200L)
    }

    /** 切换频道（循环） */
    private fun playAt(i: Int) {
        if (urls.isEmpty()) return
        index = ((i % urls.size) + urls.size) % urls.size
        val url = urls[index]
        val lower = url.lowercase().substringBefore("?").substringBefore("#")
        val mime = if (lower.endsWith(".m3u8")) MimeTypes.APPLICATION_M3U8 else null
        val item = MediaItem.Builder()
            .setUri(Uri.parse(url))
            .apply { if (mime != null) setMimeType(mime) }
            .build()
        player?.setMediaItem(item)
        player?.prepare()
        player?.play()
        showChannelBanner()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // 控制条显示时，方向键先给控制条用；隐藏时上下键换台
        if (playerView.isControllerFullyVisible) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { playAt(index - 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { playAt(index + 1); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        player?.play()
    }

    override fun onPause() {
        super.onPause()
        player?.pause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveFullscreen()
    }

    @Suppress("DEPRECATION")
    private fun enableImmersiveFullscreen() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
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

    override fun onDestroy() {
        hudHandler.removeCallbacks(hideHudRunnable)
        if (::playerView.isInitialized) playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }
}
