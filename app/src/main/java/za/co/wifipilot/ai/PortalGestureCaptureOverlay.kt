package za.co.wifipilot.ai

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.hypot

/**
 * Full-screen pass-through gesture capture layer.
 *
 * Recording classification and sampled-stroke approach are adapted from the MIT-licensed
 * Quick Replay project by DevSamurai:
 * https://github.com/IAmHassasin/quick-replay
 *
 * Maino keeps its own portal-specific privacy filtering, workflow format and replay policy.
 */
internal data class CapturedPortalGesture(
    val actionType: String,
    val points: List<PortalGesturePoint>,
    val durationMs: Long,
    val downTimeMs: Long,
    val upTimeMs: Long,
    val shouldRecord: Boolean
)

@SuppressLint("ViewConstructor")
internal class PortalGestureCaptureOverlay(
    context: Context,
    private val windowManager: WindowManager,
    private val canRecordAt: (Float, Float) -> Boolean,
    private val onGesture: (CapturedPortalGesture) -> Unit
) : View(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val density = resources.displayMetrics.density
    private val points = ArrayList<PortalGesturePoint>()
    private val trail = Path()
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(69, 211, 235)
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(69, 211, 235) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 69, 211, 235)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private var shown = false
    private var passThrough = false
    var swallowedInjectedTouches: Int = 0
        private set
    private var tracking = false
    private var shouldRecord = false
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var fingerX = 0f
    private var fingerY = 0f
    private var maxDistance = 0f
    private var lastSampleAt = 0L
    private var displayWidth = resources.displayMetrics.widthPixels.coerceAtLeast(1)
    private var displayHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1)

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    fun show() {
        if (shown) return
        windowManager.addView(this, params)
        shown = true
    }

    fun hide() {
        if (shown) {
            try { windowManager.removeViewImmediate(this) } catch (_: Exception) { }
        }
        shown = false
        tracking = false
        points.clear()
    }

    /** During injection the layer becomes non-touchable so Android delivers the gesture below it. */
    fun setPassThrough(enabled: Boolean) {
        if (!shown || passThrough == enabled) return
        passThrough = enabled
        val flags = if (enabled) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        params.flags = flags
        try { windowManager.updateViewLayout(this, params) } catch (_: Exception) { }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // AccessibilityService-injected gestures use TOOL_TYPE_UNKNOWN. If a window flag
        // update is late, count and ignore them so the service can safely retry forwarding.
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_UNKNOWN) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) swallowedInjectedTouches++
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                displayWidth = resources.displayMetrics.widthPixels.coerceAtLeast(1)
                displayHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1)
                downTime = event.eventTime
                downX = event.rawX
                downY = event.rawY
                fingerX = downX
                fingerY = downY
                maxDistance = 0f
                lastSampleAt = downTime
                shouldRecord = canRecordAt(downX, downY)
                tracking = true
                points.clear()
                addPoint(downX, downY, 0L)
                trail.reset()
                trail.moveTo(downX, downY)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return true
                for (index in 0 until event.pointerCount.coerceAtMost(1)) {
                    val x = event.rawX
                    val y = event.rawY
                    fingerX = x
                    fingerY = y
                    maxDistance = maxOf(maxDistance, hypot(x - downX, y - downY))
                    if (event.eventTime - lastSampleAt >= SAMPLE_INTERVAL_MS) {
                        addPoint(x, y, event.eventTime - downTime)
                        lastSampleAt = event.eventTime
                        trail.lineTo(x, y)
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!tracking) return true
                val x = event.rawX
                val y = event.rawY
                fingerX = x
                fingerY = y
                maxDistance = maxOf(maxDistance, hypot(x - downX, y - downY))
                val duration = (event.eventTime - downTime).coerceAtLeast(1L)
                addPoint(x, y, duration)
                val kind = when {
                    maxDistance <= touchSlop && duration < longPressMs -> "TAP"
                    maxDistance <= touchSlop -> "LONG_PRESS"
                    else -> "SWIPE"
                }
                val captured = CapturedPortalGesture(
                    actionType = kind,
                    points = downsample(points).toList(),
                    durationMs = duration.coerceAtMost(60_000L),
                    downTimeMs = downTime,
                    upTimeMs = event.eventTime,
                    shouldRecord = shouldRecord
                )
                tracking = false
                points.clear()
                trail.reset()
                invalidate()
                onGesture(captured)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                tracking = false
                points.clear()
                trail.reset()
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // v1 deliberately records one finger. Do not turn a pinch into misleading single-finger data.
                tracking = false
                points.clear()
                trail.reset()
                invalidate()
                return true
            }
        }
        return true
    }

    private fun addPoint(x: Float, y: Float, timeMs: Long) {
        if (points.size >= MAX_POINTS) return
        val point = PortalGesturePoint(
            xNorm = (x / displayWidth).coerceIn(0f, 1f),
            yNorm = (y / displayHeight).coerceIn(0f, 1f),
            timeMs = timeMs.coerceIn(0L, 60_000L)
        )
        if (points.isEmpty() || points.last().xNorm != point.xNorm ||
            points.last().yNorm != point.yNorm || points.last().timeMs != point.timeMs) {
            points += point
        }
    }

    private fun downsample(source: List<PortalGesturePoint>): List<PortalGesturePoint> {
        if (source.size <= MAX_POINTS) return source
        val stride = (source.size - 1).toFloat() / (MAX_POINTS - 1)
        return List(MAX_POINTS) { index -> source[kotlin.math.round(index * stride).toInt()] }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(1f, 1f, width - 1f, height - 1f, borderPaint)
        if (tracking) {
            if (maxDistance > touchSlop) canvas.drawPath(trail, trailPaint)
            markerPaint.alpha = 180
            canvas.drawCircle(fingerX, fingerY, 9f * density, markerPaint)
        }
    }

    private companion object {
        const val SAMPLE_INTERVAL_MS = 8L
        const val MAX_POINTS = 250
    }
}
