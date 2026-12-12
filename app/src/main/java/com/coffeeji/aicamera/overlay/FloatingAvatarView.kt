package com.coffeeji.aicamera.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import androidx.compose.ui.graphics.toArgb
import com.coffeeji.aicamera.R
import com.coffeeji.aicamera.state.OverlayStatus
import com.coffeeji.aicamera.vision.VisionInitState
import com.coffeeji.aicamera.ui.theme.NeonCyan
import com.coffeeji.aicamera.ui.theme.NeonCyanSoft
import com.coffeeji.aicamera.ui.theme.TechBackground
import com.coffeeji.aicamera.ui.theme.TechSurface
import com.coffeeji.aicamera.ui.theme.TechText
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 悬浮数字人：纯 Canvas 自绘的卡通机器人 + 呼吸/眨眼微动画 + 状态胶囊角标。
 *
 * 由 [FloatingAvatarService] 通过 WindowManager 挂载，不依附任何 Activity，
 * 因此不使用 Compose（避免自行实现 LifecycleOwner / SavedStateRegistryOwner 桥接）。
 */
@Suppress("ClickableViewAccessibility")
class FloatingAvatarView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val cyan = NeonCyan.toArgb()
    private val cyanSoft = NeonCyanSoft.toArgb()
    private val background = TechBackground.toArgb()
    private val surface = TechSurface.toArgb()
    private val textColor = TechText.toArgb()

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyan
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        alpha = 230
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyan
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        maskFilter = BlurMaskFilter(9f * density, BlurMaskFilter.Blur.NORMAL)
        alpha = 150
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, Color.red(surface), Color.green(surface), Color.blue(surface))
        style = Paint.Style.FILL
    }

    private val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, Color.red(background), Color.green(background), Color.blue(background))
        style = Paint.Style.FILL
    }

    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyan
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(3f * density, BlurMaskFilter.Blur.NORMAL)
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyanSoft
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, Color.red(surface), Color.green(surface), Color.blue(surface))
        style = Paint.Style.FILL
    }

    private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyan
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        alpha = 150
    }

    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = 11f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyanSoft
        textSize = 10f * density
        textAlign = Paint.Align.CENTER
    }

    private val errorPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 82, 82)
        textSize = 11f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val progressTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, Color.red(cyan), Color.green(cyan), Color.blue(cyan))
        style = Paint.Style.FILL
    }

    private val progressFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyan
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(3f * density, BlurMaskFilter.Blur.NORMAL)
    }

    private val progressArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyan
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        strokeCap = Paint.Cap.ROUND
    }

    private var animator: ValueAnimator? = null
    private var phase = 0f
    private var currentStatus = OverlayStatus()
    private var initState = VisionInitState()
    private var clickListener: (() -> Unit)? = null

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var dragging = false
    private var maxX = 0
    private var maxY = 0

    init {
        // BlurMaskFilter 在硬件加速下不生效，浮窗尺寸很小，改用软件层
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        isClickable = true
        contentDescription = context.getString(R.string.overlay_avatar_desc)
        setOnTouchListener { _, event -> handleTouch(event) }
    }

    /** 状态变化才重绘；服务可从任意协程上下文调用 */
    fun updateStatus(status: OverlayStatus) {
        val block = {
            if (currentStatus != status) {
                currentStatus = status
                invalidate()
            }
            Unit
        }
        if (Looper.myLooper() == Looper.getMainLooper()) block() else post { block() }
    }

    /** 服务转发的模型初始化进度 */
    fun updateInitState(state: VisionInitState) {
        val block = {
            if (initState != state) {
                initState = state
                invalidate()
            }
            Unit
        }
        if (Looper.myLooper() == Looper.getMainLooper()) block() else post { block() }
    }

    fun setOnAvatarClickListener(listener: () -> Unit) {
        clickListener = listener
    }

    /** 服务销毁时调用，取消动画并释放引用 */
    fun detach() {
        animator?.cancel()
        animator?.removeAllUpdateListeners()
        animator = null
        clickListener = null
        setOnTouchListener(null)
    }

    override fun performClick(): Boolean {
        super.performClick()
        clickListener?.invoke()
        return true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val (w, h) = size(context)
        setMeasuredDimension(
            resolveSize(w, widthMeasureSpec),
            resolveSize(h, heightMeasureSpec)
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = BREATH_PERIOD_MS
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { animation ->
                phase = animation.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator?.removeAllUpdateListeners()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val (w, h) = size(context)
        val cx = w / 2f
        val radius = AVATAR_RADIUS_DP * density
        val headCy = HEAD_CENTER_Y_DP * density
        val pulse = 0.5f + 0.5f * sin(phase.toDouble() * 2.0 * Math.PI).toFloat()
        val breath = 1f + 0.035f * sin(phase.toDouble() * 2.0 * Math.PI).toFloat()
        val eyeOpen = if (phase in 0.46f..0.54f) {
            val t = ((phase - 0.46f) / 0.08f).toDouble()
            abs(cos(t * Math.PI)).toFloat()
        } else {
            1f
        }

        glowPaint.alpha = (90 + 110 * pulse).toInt()

        canvas.save()
        canvas.scale(breath, breath, cx, headCy)

        // 暗色圆形底板 + 双层霓虹光环
        canvas.drawCircle(cx, headCy, radius, backdropPaint)
        canvas.drawCircle(cx, headCy, radius - 2f * density, glowPaint)
        canvas.drawCircle(cx, headCy, radius - 2f * density, ringPaint)
        canvas.drawCircle(cx, headCy, radius - 9f * density, linePaint)

        // 模型初始化期间，用外圈进度弧直观展示加载进度
        if (!initState.done) {
            val arcRadius = radius - 6f * density
            val oval = RectF(
                cx - arcRadius, headCy - arcRadius,
                cx + arcRadius, headCy + arcRadius
            )
            val sweep = 360f * initState.progress.coerceIn(0f, 1f)
            if (sweep > 0f) {
                canvas.drawArc(oval, -90f, sweep, false, progressArcPaint)
            }
        }

        // 天线
        val antennaTop = headCy - radius - 8f * density
        canvas.drawLine(cx, headCy - radius + 2f * density, cx, antennaTop, linePaint)
        canvas.drawCircle(cx, antennaTop, 3f * density, eyePaint)

        // 机器人头部
        val headW = 44f * density
        val headH = 38f * density
        val head = RectF(cx - headW, headCy - headH, cx + headW, headCy + headH)
        canvas.drawRoundRect(head, 12f * density, 12f * density, fillPaint)
        canvas.drawRoundRect(head, 12f * density, 12f * density, ringPaint)

        // 两侧耳机
        val earW = 5f * density
        val earH = 14f * density
        val earY = headCy - earH
        canvas.drawRoundRect(
            cx - headW - earW - 2f * density, earY,
            cx - headW - 2f * density, earY + 2f * earH,
            3f * density, 3f * density, ringPaint
        )
        canvas.drawRoundRect(
            cx + headW + 2f * density, earY,
            cx + headW + earW + 2f * density, earY + 2f * earH,
            3f * density, 3f * density, ringPaint
        )

        // 眼睛：眨眼时高度压缩
        val eyeW = 8f * density
        val eyeH = (5f * density * eyeOpen).coerceAtLeast(0.6f * density)
        val eyeY = headCy - 6f * density
        val eyeDx = 16f * density
        canvas.drawRoundRect(
            cx - eyeDx - eyeW, eyeY - eyeH, cx - eyeDx + eyeW, eyeY + eyeH,
            3f * density, 3f * density, eyePaint
        )
        canvas.drawRoundRect(
            cx + eyeDx - eyeW, eyeY - eyeH, cx + eyeDx + eyeW, eyeY + eyeH,
            3f * density, 3f * density, eyePaint
        )

        // 嘴
        val mouth = RectF(
            cx - 10f * density, headCy + 12f * density,
            cx + 10f * density, headCy + 18f * density
        )
        canvas.drawArc(mouth, 0f, 180f, false, linePaint)
        canvas.restore()

        drawBadge(canvas, cx, w)
    }

    private fun drawBadge(canvas: Canvas, cx: Float, viewWidth: Int) {
        val badgeW = (BADGE_WIDTH_DP * density).coerceAtMost(viewWidth.toFloat())
        val badgeH = BADGE_HEIGHT_DP * density
        val top = BADGE_TOP_DP * density
        val badge = RectF(cx - badgeW / 2f, top, cx + badgeW / 2f, top + badgeH)
        canvas.drawRoundRect(badge, badgeH / 2f, badgeH / 2f, badgePaint)
        canvas.drawRoundRect(badge, badgeH / 2f, badgeH / 2f, badgeStrokePaint)

        val maxTextWidth = badgeW - 16f * density
        if (!initState.done || initState.error != null) {
            // 初始化中 / 初始化异常：阶段 + 百分比 + 详情 + 进度条
            val title = "${initState.phase}  ${initState.percent}%"
            val detail = initState.error ?: initState.detail
            val first = TextUtils.ellipsize(title, titlePaint, maxTextWidth, TextUtils.TruncateAt.END).toString()
            val second = TextUtils.ellipsize(detail, subtitlePaint, maxTextWidth, TextUtils.TruncateAt.END).toString()
            canvas.drawText(first, cx, top + 17f * density, if (initState.error == null) titlePaint else errorPaint)
            canvas.drawText(second, cx, top + 31f * density, subtitlePaint)

            val barLeft = badge.left + 12f * density
            val barRight = badge.right - 12f * density
            val barTop = top + badgeH - 9f * density
            val barBottom = barTop + 4f * density
            val corner = 2f * density
            canvas.drawRoundRect(
                RectF(barLeft, barTop, barRight, barBottom), corner, corner, progressTrackPaint
            )
            val fraction = initState.progress.coerceIn(0f, 1f)
            if (fraction > 0f) {
                val fillRight = barLeft + (barRight - barLeft) * fraction
                canvas.drawRoundRect(
                    RectF(barLeft, barTop, fillRight, barBottom), corner, corner, progressFillPaint
                )
            }
            return
        }

        val (line1, line2) = statusText()
        val first = TextUtils.ellipsize(line1, titlePaint, maxTextWidth, TextUtils.TruncateAt.END).toString()
        val second = TextUtils.ellipsize(line2, subtitlePaint, maxTextWidth, TextUtils.TruncateAt.END).toString()
        canvas.drawText(first, cx, top + 19f * density, titlePaint)
        canvas.drawText(second, cx, top + 35f * density, subtitlePaint)
    }

    private fun statusText(): Pair<String, String> {
        val s = currentStatus
        return when {
            !s.running -> context.getString(R.string.overlay_status_standby) to "Standby"
            !s.modelReady -> context.getString(R.string.overlay_status_no_model) to "Model unavailable"
            else -> {
                val line1 = context.getString(R.string.overlay_status_running, s.faceCount, s.fps)
                val line2 = when {
                    s.summaryZh.isNotBlank() -> s.summaryZh
                    s.summaryEn.isNotBlank() -> s.summaryEn
                    else -> context.getString(R.string.overlay_status_backend, s.backend, s.fps)
                }
                line1 to line2
            }
        }
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val params = layoutParams as? WindowManager.LayoutParams ?: return false
                initialX = params.x
                initialY = params.y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                dragging = false
                refreshBounds()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val params = layoutParams as? WindowManager.LayoutParams ?: return true
                val dx = (event.rawX - initialTouchX).toInt()
                val dy = (event.rawY - initialTouchY).toInt()
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) dragging = true
                if (dragging) {
                    params.x = (initialX + dx).coerceIn(0, maxX)
                    params.y = (initialY + dy).coerceIn(0, maxY)
                    try {
                        windowManager.updateViewLayout(this, params)
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "updateViewLayout failed: ${e.message}")
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    val params = layoutParams as? WindowManager.LayoutParams
                    if (params != null) persistPosition(params.x, params.y)
                } else {
                    performClick()
                }
                dragging = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return true
            }

            else -> return false
        }
    }

    private fun refreshBounds() {
        val (w, h) = size(context)
        val bounds = windowManager.currentWindowMetrics.bounds
        maxX = (bounds.width() - w).coerceAtLeast(0)
        maxY = (bounds.height() - h).coerceAtLeast(0)
    }

    private fun persistPosition(x: Int, y: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_X, x)
            .putInt(KEY_Y, y)
            .apply()
    }

    companion object {
        private const val TAG = "FloatingAvatarView"
        private const val PREF_NAME = "avatar_overlay"
        private const val KEY_X = "x"
        private const val KEY_Y = "y"

        private const val WIDTH_DP = 168
        private const val HEIGHT_DP = 190
        private const val AVATAR_RADIUS_DP = 60f
        private const val HEAD_CENTER_Y_DP = 70f
        private const val BADGE_TOP_DP = 138f
        private const val BADGE_HEIGHT_DP = 46f
        private const val BADGE_WIDTH_DP = 156f
        private const val DEFAULT_X_DP = 24
        private const val DEFAULT_Y_DP = 140
        private const val BREATH_PERIOD_MS = 2600L

        fun size(context: Context): Pair<Int, Int> {
            val d = context.resources.displayMetrics.density
            return (WIDTH_DP * d).toInt() to (HEIGHT_DP * d).toInt()
        }

        /** 读取上次停留位置，并按当前屏幕尺寸钳制，避免旋转后越界 */
        fun savedPosition(context: Context): Pair<Int, Int> {
            val d = context.resources.displayMetrics.density
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val x = prefs.getInt(KEY_X, (DEFAULT_X_DP * d).toInt())
            val y = prefs.getInt(KEY_Y, (DEFAULT_Y_DP * d).toInt())
            return clampPosition(context, x, y)
        }

        fun clampPosition(context: Context, x: Int, y: Int): Pair<Int, Int> {
            val (w, h) = size(context)
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val bounds = wm.currentWindowMetrics.bounds
            val maxX = (bounds.width() - w).coerceAtLeast(0)
            val maxY = (bounds.height() - h).coerceAtLeast(0)
            return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
        }
    }
}
