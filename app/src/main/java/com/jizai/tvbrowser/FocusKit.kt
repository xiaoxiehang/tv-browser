package com.jizai.tvbrowser

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 暗房聚光（Darkroom Spotlight）TV 焦点动效与排印/弹窗核心工具：
 * - 获焦：微缩放惯性（Overshoot）+ Z 轴抬升 + 朱红光学投影 + 舞台聚光灯追踪
 * - 失焦：干脆回落（Decelerate），无残留迟滞
 * - 排印：系统 Serif 加粗+字距营造宋体感大标题，Monospace+宽字距营造胶片微标
 */
object FocusKit {
    private const val DUR_IN = 210L
    private const val DUR_OUT = 150L
    private val INTERP_IN = OvershootInterpolator(1.08f)
    private val INTERP_OUT = DecelerateInterpolator(2.0f)

    private const val COLOR_VERMILION = 0xFFFF5A1F.toInt()
    private const val COLOR_VERMILION_AMBIENT = 0x66FF5A1F
    private const val COLOR_SHADOW_IDLE = 0xFF000000.toInt()

    fun lift(v: View, scale: Float = 1.045f, onFocus: ((Boolean) -> Unit)? = null) {
        val dz = 12f * v.resources.displayMetrics.density
        v.setOnFocusChangeListener { view, hasFocus ->
            view.animate().cancel()
            view.animate()
                .scaleX(if (hasFocus) scale else 1f)
                .scaleY(if (hasFocus) scale else 1f)
                .translationZ(if (hasFocus) dz else 0f)
                .setDuration(if (hasFocus) DUR_IN else DUR_OUT)
                .setInterpolator(if (hasFocus) INTERP_IN else INTERP_OUT)
                .start()

            if (Build.VERSION.SDK_INT >= 28) {
                view.outlineSpotShadowColor = if (hasFocus) COLOR_VERMILION else COLOR_SHADOW_IDLE
                view.outlineAmbientShadowColor = if (hasFocus) COLOR_VERMILION_AMBIENT else COLOR_SHADOW_IDLE
            }
            if (hasFocus) {
                findStage(view)?.focusOn(view)
            }
            onFocus?.invoke(hasFocus)
        }
    }

    /** 轻触/点击时的短促光学脉冲反馈（用于虚拟光标点击等） */
    fun pulse(v: View) {
        v.animate().cancel()
        v.scaleX = 0.84f
        v.scaleY = 0.84f
        v.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(130L)
            .setInterpolator(OvershootInterpolator(1.6f))
            .start()
    }

    /** 现代无衬线大标题排印（清晰利落的 TV 无衬线粗体 + 克制字距） */
    fun applySerifDisplay(tv: TextView, tracking: Float = 0.01f) {
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD), Typeface.BOLD)
        tv.letterSpacing = tracking.coerceAtMost(0.02f)
    }

    /** 辅助信息与技术标签排印（无衬线清晰字形 + 适度字距） */
    fun applyMonoLabel(tv: TextView, tracking: Float = 0.02f) {
        tv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        tv.letterSpacing = tracking.coerceAtMost(0.08f)
    }

    private fun findStage(v: View): DarkroomStageLayout? {
        var p: android.view.ViewParent? = v.parent
        while (p != null) {
            if (p is DarkroomStageLayout) return p
            p = p.parent
        }
        return null
    }
}

/**
 * 暗房聚光舞台容器：
 * 底层墨黑 #06070A，顶部微弱暖炭环境光，并随 D-pad 焦点平滑移动一道克制的径向聚光光晕，
 * 营造「光线汇聚焦点、空间纵深」的暗房放映厅氛围。
 */
class DarkroomStageLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var spotX = -1f
    private var spotY = -1f
    private var targetX = -1f
    private var targetY = -1f
    private var anim: ValueAnimator? = null
    private val locStage = IntArray(2)
    private val locChild = IntArray(2)
    private val interp = DecelerateInterpolator(2.2f)

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        bgPaint.color = 0xFF06070A.toInt()
    }

    fun focusOn(target: View) {
        if (width <= 0 || height <= 0) return
        getLocationInWindow(locStage)
        target.getLocationInWindow(locChild)
        val nx = (locChild[0] - locStage[0]) + target.width * 0.5f
        val ny = (locChild[1] - locStage[1]) + target.height * 0.5f
        if (spotX < 0f || spotY < 0f) {
            spotX = nx
            spotY = ny
            targetX = nx
            targetY = ny
            invalidate()
            return
        }
        val sx = spotX
        val sy = spotY
        targetX = nx
        targetY = ny
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 340L
            interpolator = interp
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                spotX = sx + (targetX - sx) * f
                spotY = sy + (targetY - sy) * f
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            ambientPaint.shader = RadialGradient(
                w * 0.24f,
                h * 0.14f,
                maxOf(w, h) * 0.72f,
                intArrayOf(0xFF12100E.toInt(), 0xFF0B0A09.toInt(), 0xFF06070A.toInt()),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            if (spotX < 0f) {
                spotX = w * 0.30f
                spotY = h * 0.26f
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        if (ambientPaint.shader != null) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), ambientPaint)
        }
        if (width > 0 && height > 0 && spotX >= 0f && spotY >= 0f) {
            val radius = maxOf(width, height) * 0.38f
            spotPaint.shader = RadialGradient(
                spotX,
                spotY,
                radius,
                intArrayOf(0x1DFF5A1F, 0x0CEFE9DD, Color.TRANSPARENT),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(spotX, spotY, radius, spotPaint)
        }
        super.onDraw(canvas)
    }
}

/**
 * 暗房弹窗系统：统一全站弹窗视觉（发丝线墨黑面板 + 宋体感标题 + 等宽眉标 + 胶囊按钮）
 */
object DarkroomDialog {

    private fun dp(ctx: Context, n: Int) = (n * ctx.resources.displayMetrics.density).toInt()

    fun styledInput(ctx: Context, hint: String, value: String = ""): EditText {
        return EditText(ctx).apply {
            this.hint = hint
            setText(value)
            textSize = 20f
            setTextColor(ctx.getColor(R.color.ink))
            setHintTextColor(ctx.getColor(R.color.faint))
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(ctx, 22), dp(ctx, 18), dp(ctx, 22), dp(ctx, 18))
            setSingleLine()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(ctx, 8), 0, dp(ctx, 8)) }
            FocusKit.lift(this, 1.015f)
        }
    }

    fun capsuleButton(ctx: Context, label: String, primary: Boolean = false): TextView {
        return TextView(ctx).apply {
            text = label
            textSize = 19f
            gravity = Gravity.CENTER
            setBackgroundResource(if (primary) R.drawable.bg_btn_primary else R.drawable.bg_capsule)
            setTextColor(ctx.getColor(if (primary) R.color.ink_on_accent else R.color.ink))
            setTypeface(typeface, if (primary) Typeface.BOLD else Typeface.NORMAL)
            letterSpacing = 0.04f
            isFocusable = true
            isClickable = true
            minWidth = dp(ctx, 136)
            setPadding(dp(ctx, 30), dp(ctx, 14), dp(ctx, 30), dp(ctx, 14))
            FocusKit.lift(this, 1.05f)
        }
    }

    fun actionRow(
        ctx: Context,
        indexLabel: String,
        title: String,
        subtitle: String = ""
    ): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            isFocusable = true
            isClickable = true
            setPadding(dp(ctx, 22), dp(ctx, 16), dp(ctx, 22), dp(ctx, 16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(ctx, 5), 0, dp(ctx, 5)) }
        }
        val idxView = TextView(ctx).apply {
            text = indexLabel
            textSize = 13f
            setTextColor(ctx.getColor(R.color.faint))
            FocusKit.applyMonoLabel(this, 0.14f)
            minWidth = dp(ctx, 42)
        }
        row.addView(idxView)

        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(ctx).apply {
            text = title
            textSize = 20f
            setTextColor(ctx.getColor(R.color.ink))
            maxLines = 1
        })
        if (subtitle.isNotBlank()) {
            col.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 13f
                setTextColor(ctx.getColor(R.color.muted))
                FocusKit.applyMonoLabel(this, 0.06f)
                maxLines = 1
                setPadding(0, dp(ctx, 4), 0, 0)
            })
        }
        row.addView(col)

        FocusKit.lift(row, 1.02f) { focused ->
            idxView.setTextColor(ctx.getColor(if (focused) R.color.accent else R.color.faint))
        }
        return row
    }

    fun show(
        ctx: Context,
        eyebrow: String = "",
        title: String,
        message: String? = null,
        content: View? = null,
        widthDp: Int = 560,
        scrollableContent: Boolean = false,
        positiveText: String? = null,
        onPositive: ((Dialog) -> Unit)? = null,
        negativeText: String? = null,
        onNegative: ((Dialog) -> Unit)? = null,
        focusView: View? = null
    ): Dialog {
        val dlg = Dialog(ctx, R.style.Theme_JizaiTvBrowser_Dialog)

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_dialog)
            setPadding(dp(ctx, 36), dp(ctx, 30), dp(ctx, 36), dp(ctx, 28))
            clipChildren = false
            clipToPadding = false
        }

        if (eyebrow.isNotBlank()) {
            panel.addView(TextView(ctx).apply {
                text = eyebrow
                textSize = 12f
                setTextColor(ctx.getColor(R.color.accent))
                FocusKit.applyMonoLabel(this, 0.20f)
                setPadding(0, 0, 0, dp(ctx, 6))
            })
        }

        panel.addView(TextView(ctx).apply {
            text = title
            textSize = 26f
            setTextColor(ctx.getColor(R.color.ink))
            FocusKit.applySerifDisplay(this, 0.06f)
        })

        // 发丝线分隔
        panel.addView(View(ctx).apply {
            setBackgroundColor(ctx.getColor(R.color.hairline))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ctx, 1).coerceAtLeast(1)
            ).apply {
                topMargin = dp(ctx, 16)
                bottomMargin = dp(ctx, 18)
            }
        })

        if (!message.isNullOrBlank()) {
            panel.addView(TextView(ctx).apply {
                text = message
                textSize = 18f
                setTextColor(ctx.getColor(R.color.muted))
                setLineSpacing(dp(ctx, 6).toFloat(), 1f)
                setPadding(0, 0, 0, dp(ctx, 16))
            })
        }

        if (content != null) {
            if (scrollableContent) {
                val sv = ScrollView(ctx).apply {
                    isVerticalScrollBarEnabled = false
                    clipChildren = false
                    clipToPadding = false
                    val maxH = (ctx.resources.displayMetrics.heightPixels * 0.56f).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(ctx, 12) }
                    addView(content)
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        if (v.height > maxH) {
                            v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply {
                                height = maxH
                            }
                        }
                    }
                }
                panel.addView(sv)
            } else {
                panel.addView(content)
            }
        }

        var defaultFocus: View? = focusView
        if (negativeText != null || positiveText != null) {
            val bar = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
                setPadding(0, dp(ctx, 18), 0, 0)
            }
            if (negativeText != null) {
                val neg = capsuleButton(ctx, negativeText, primary = false).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(ctx, 14) }
                    setOnClickListener {
                        if (onNegative != null) onNegative(dlg) else dlg.dismiss()
                    }
                }
                bar.addView(neg)
                if (defaultFocus == null) defaultFocus = neg
            }
            if (positiveText != null) {
                val pos = capsuleButton(ctx, positiveText, primary = true).apply {
                    setOnClickListener {
                        if (onPositive != null) onPositive(dlg) else dlg.dismiss()
                    }
                }
                bar.addView(pos)
                if (defaultFocus == null) defaultFocus = pos
            }
            panel.addView(bar)
        }

        dlg.setContentView(panel)
        dlg.window?.let { w ->
            val maxW = (ctx.resources.displayMetrics.widthPixels * 0.86f).toInt()
            val targetW = minOf(dp(ctx, widthDp), maxW)
            w.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
        }
        dlg.show()
        defaultFocus?.post { defaultFocus.requestFocus() }
        return dlg
    }

    /** 统一暗房列表选择弹窗（用于菜单、嗅探列表、源管理等） */
    fun showList(
        ctx: Context,
        eyebrow: String,
        title: String,
        items: List<Pair<String, String>>,
        onSelect: (Int) -> Unit,
        negativeText: String = "关闭",
        widthDp: Int = 540
    ): Dialog {
        val list = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4))
        }
        lateinit var dlg: Dialog
        var firstRow: View? = null
        items.forEachIndexed { idx, (label, sub) ->
            val num = String.format("%02d", idx + 1)
            val row = actionRow(ctx, num, label, sub)
            if (idx == 0) firstRow = row
            row.setOnClickListener {
                dlg.dismiss()
                onSelect(idx)
            }
            list.addView(row)
        }
        dlg = show(
            ctx = ctx,
            eyebrow = eyebrow,
            title = title,
            content = list,
            widthDp = widthDp,
            scrollableContent = items.size > 5,
            negativeText = negativeText,
            focusView = firstRow
        )
        return dlg
    }
}
