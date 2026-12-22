package com.jizai.tvbrowser

import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jizai.tvbrowser.companion.QrUtil

/** 手机遥控配对弹窗（暗房聚光横向双栏取景框，首页 / 浏览器页共用） */
object QrDialog {

    fun show(act: MainActivity) {
        val d = act.resources.displayMetrics.density
        fun dp(n: Int) = (n * d).toInt()

        val dlg = Dialog(act, R.style.Theme_JizaiTvBrowser_Dialog)

        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_dialog)
            setPadding(dp(40), dp(36), dp(40), dp(36))
            clipChildren = false
            clipToPadding = false
        }

        // 左栏：暗房取景框 + 暖白画纸衬底二维码
        val qrFrame = FrameLayout(act).apply {
            val size = dp(276)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(40)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(act.getColor(R.color.qr_paper))
            }
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        qrFrame.addView(ImageView(act).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setImageBitmap(QrUtil.make(act.companion.pairUrl(), 900))
        })

        // 四角朱红极细取景角标
        val accent = act.getColor(R.color.accent)
        val tickLen = dp(14)
        val tickThick = dp(2).coerceAtLeast(2)
        val tickInset = dp(6)
        fun addCorner(g: Int) {
            qrFrame.addView(View(act).apply {
                setBackgroundColor(accent)
                layoutParams = FrameLayout.LayoutParams(tickLen, tickThick, g).apply {
                    setMargins(tickInset, tickInset, tickInset, tickInset)
                }
            })
            qrFrame.addView(View(act).apply {
                setBackgroundColor(accent)
                layoutParams = FrameLayout.LayoutParams(tickThick, tickLen, g).apply {
                    setMargins(tickInset, tickInset, tickInset, tickInset)
                }
            })
        }
        addCorner(Gravity.TOP or Gravity.START)
        addCorner(Gravity.TOP or Gravity.END)
        addCorner(Gravity.BOTTOM or Gravity.START)
        addCorner(Gravity.BOTTOM or Gravity.END)
        panel.addView(qrFrame)

        // 右栏：配对码与说明
        val right = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        right.addView(TextView(act).apply {
            text = "COMPANION // PAIRING"
            textSize = 12f
            setTextColor(accent)
            FocusKit.applyMonoLabel(this, 0.20f)
        })

        right.addView(TextView(act).apply {
            text = "手机遥控"
            textSize = 30f
            setTextColor(act.getColor(R.color.ink))
            FocusKit.applySerifDisplay(this, 0.08f)
            setPadding(0, dp(6), 0, 0)
        })

        right.addView(View(act).apply {
            setBackgroundColor(act.getColor(R.color.hairline))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            ).apply {
                topMargin = dp(16)
                bottomMargin = dp(18)
            }
        })

        right.addView(TextView(act).apply {
            text = "配对码  ·  6-DIGIT"
            textSize = 13f
            setTextColor(act.getColor(R.color.faint))
            FocusKit.applyMonoLabel(this, 0.16f)
        })

        right.addView(TextView(act).apply {
            text = act.companion.code.chunked(3).joinToString(" ")
            textSize = 46f
            setTextColor(accent)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.14f
            setPadding(0, dp(6), 0, 0)
        })

        right.addView(TextView(act).apply {
            text = "手机和电视连上同一个 Wi-Fi\n用手机浏览器扫码，输入配对码即可连接"
            textSize = 16f
            setTextColor(act.getColor(R.color.muted))
            setLineSpacing(dp(6).toFloat(), 1f)
            setPadding(0, dp(14), 0, 0)
        })

        right.addView(TextView(act).apply {
            text = "http://${act.companion.lanIp}:${act.companion.httpPort}"
            textSize = 13f
            setTextColor(act.getColor(R.color.faint))
            FocusKit.applyMonoLabel(this, 0.08f)
            setPadding(0, dp(10), 0, 0)
        })

        val doneBtn = DarkroomDialog.capsuleButton(act, "完成", primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(24)
                gravity = Gravity.END
            }
            setOnClickListener { dlg.dismiss() }
        }
        right.addView(doneBtn)

        panel.addView(right)

        dlg.setContentView(panel)
        dlg.window?.let { w ->
            val maxW = (act.resources.displayMetrics.widthPixels * 0.84f).toInt()
            w.setLayout(minOf(dp(760), maxW), WindowManager.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
        }
        dlg.show()
        doneBtn.post { doneBtn.requestFocus() }
    }
}
