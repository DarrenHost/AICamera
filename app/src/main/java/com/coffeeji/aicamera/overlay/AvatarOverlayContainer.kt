package com.coffeeji.aicamera.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.coffeeji.aicamera.R
import com.coffeeji.aicamera.avatar.VirtualmanRenderState
import com.coffeeji.aicamera.avatar.VirtualmanStage
import com.coffeeji.aicamera.state.OverlayStatus
import com.coffeeji.aicamera.vision.VisionInitState
import kotlin.math.abs

/**
 * 悬浮窗根容器：承载自绘机器人（未建流/回退态）与腾讯云数智人 View（建流成功态）。
 *
 * 拖拽、点击打开主页、边界钳制与位置持久化都放在容器层，
 * 这样 SDK 的 Virtualman 作为子 View 接入时不会破坏原有浮窗行为。
 */
class AvatarOverlayContainer(context: Context) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val fallbackView = FloatingAvatarView(context)
    private val aiLabel = TextView(context).apply {
        text = context.getString(R.string.ai_generated_label)
        setTextColor(Color.WHITE)
        textSize = 11f
        setPadding(
            (5f * density).toInt(),
            (2f * density).toInt(),
            (5f * density).toInt(),
            (2f * density).toInt()
        )
        background = GradientDrawable().apply {
            setColor(Color.argb(178, 8, 16, 28))
            cornerRadius = 7f * density
        }
        isClickable = false
        isFocusable = false
    }

    private var cloudView: View? = null
    private var clickListener: (() -> Unit)? = null

    private var tracking = false
    private var dragging = false
    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var maxX = 0
    private var maxY = 0

    init {
        isClickable = true
        contentDescription = context.getString(R.string.overlay_avatar_desc)
        addView(
            fallbackView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        addView(
            aiLabel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = (4f * density).toInt()
            }
        )
        aiLabel.visibility = View.GONE
    }

    /** 服务转发的识别状态，始终更新到自绘层，回退时即可直接看到 */
    fun updateStatus(status: OverlayStatus) {
        fallbackView.updateStatus(status)
    }

    fun updateInitState(state: VisionInitState) {
        fallbackView.updateInitState(state)
    }

    fun setOnAvatarClickListener(listener: () -> Unit) {
        clickListener = listener
    }

    /**
     * 根据建流状态切换渲染层：仅 READY 且拿到 SDK View 时显示云渲染，
     * 其余状态一律回退到自绘机器人；SDK 实例仍由 Activity 侧持有和释放。
     */
    fun applyVirtualmanState(state: VirtualmanRenderState) {
        val target = if (state.stage == VirtualmanStage.READY) state.view else null
        if (target === cloudView) {
            val cloudReady = target != null
            fallbackView.visibility = if (cloudReady) View.INVISIBLE else View.VISIBLE
            aiLabel.visibility = if (cloudReady) View.VISIBLE else View.GONE
            return
        }

        cloudView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        cloudView = target
        if (target != null) {
            // 官方 Demo 在切换容器前也会先从旧 parent 移除
            (target.parent as? ViewGroup)?.removeView(target)
            addView(
                target,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            target.bringToFront()
            aiLabel.bringToFront()
            fallbackView.visibility = View.INVISIBLE
            aiLabel.visibility = View.VISIBLE
        } else {
            aiLabel.visibility = View.GONE
            fallbackView.visibility = View.VISIBLE
            fallbackView.bringToFront()
        }
    }

    /** 服务销毁时调用：从容器摘下 SDK View，但绝不在这里 close SDK */
    fun detach() {
        fallbackView.detach()
        cloudView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        cloudView = null
        clickListener = null
        tracking = false
        dragging = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val (width, height) = size(context)
        setMeasuredDimension(
            resolveSize(width, widthMeasureSpec),
            resolveSize(height, heightMeasureSpec)
        )
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val params = layoutParams as? WindowManager.LayoutParams ?: return false
            initialX = params.x
            initialY = params.y
            initialTouchX = event.rawX
            initialTouchY = event.rawY
            dragging = false
            tracking = true
            refreshBounds()
            return true
        }
        return tracking
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!tracking && event.actionMasked != MotionEvent.ACTION_DOWN) {
            return super.onTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true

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
                        android.util.Log.w(TAG, "updateViewLayout failed: ${e.message}")
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    val params = layoutParams as? WindowManager.LayoutParams
                    if (params != null) FloatingAvatarView.savePosition(context, params.x, params.y)
                } else {
                    performClick()
                }
                dragging = false
                tracking = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                tracking = false
                return true
            }

            else -> return super.onTouchEvent(event)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        clickListener?.invoke()
        return true
    }

    private fun refreshBounds() {
        val (width, height) = size(context)
        val bounds = windowManager.currentWindowMetrics.bounds
        maxX = (bounds.width() - width).coerceAtLeast(0)
        maxY = (bounds.height() - height).coerceAtLeast(0)
    }

    companion object {
        private const val TAG = "AvatarOverlayContainer"

        fun size(context: Context): Pair<Int, Int> = FloatingAvatarView.size(context)

        fun savedPosition(context: Context): Pair<Int, Int> = FloatingAvatarView.savedPosition(context)
    }
}
