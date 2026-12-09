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
 * Uses sampled-stroke classification patterns from MIT-licensed Quick Replay and
 * multi-pointer capture concepts from MIT-licensed SpeedClicker. Maino retains its
 * own portal-specific privacy filtering, storage format and replay policy.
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
    private val pointerPoints = linkedMapOf<Int, MutableList<PortalGesturePoint>>()
    private val pointerOrigins = mutableMapOf<Int, Pair<Float, Float>>()
    private val activePointers = linkedSetOf<Int>()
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
    private var primaryPointerId = -1
    private var primaryX = 0f
    private var primaryY = 0f
    private var maxDistance = 0f
    private var maxPointerCount = 0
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
        resetGesture()
    }

    /** During injection the layer becomes non-touchable so Android delivers the gesture below it. */
    fun setPassThrough(enabled: Boolean) {
        if (!shown || passThrough == enabled) return
        passThrough = enabled
        params.flags = if (enabled) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        try { windowManager.updateViewLayout(this, params) } catch (_: Exception) { }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Accessibility-injected gestures use TOOL_TYPE_UNKNOWN. Ignore them so the service
        // can retry if the overlay's FLAG_NOT_TOUCHABLE transition raced the injection.
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_UNKNOWN) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) swallowedInjectedTouches++
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetGesture()
                displayWidth = resources.displayMetrics.widthPixels.coerceAtLeast(1)
                displayHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1)
                downTime = event.downTime
                primaryPointerId = event.getPointerId(0)
                tracking = true
                addPointer(event, 0)
                updatePrimary(event, 0)
                trail.reset()
                trail.moveTo(primaryX, primaryY)
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!tracking) return true
                val index = event.actionIndex.coerceIn(0, event.pointerCount - 1)
                addPointer(event, index)
                maxPointerCount = maxOf(maxPointerCount, activePointers.size)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return true
                for (index in 0 until event.pointerCount) {
                    val id = event.getPointerId(index)
                    if (id !in activePointers) continue
                    val (x, y) = screenPoint(event, index)
                    addPoint(id, x, y, event.eventTime - downTime)
                    if (id == primaryPointerId) {
                        updatePrimary(event, index)
                        trail.lineTo(primaryX, primaryY)
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (!tracking) return true
                val index = event.actionIndex.coerceIn(0, event.pointerCount - 1)
                val id = event.getPointerId(index)
                val (x, y) = screenPoint(event, index)
                addPoint(id, x, y, event.eventTime - downTime)
                activePointers.remove(id)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!tracking) return true
                val id = event.getPointerId(0)
                val (x, y) = screenPoint(event, 0)
                addPoint(id, x, y, event.eventTime - downTime)
                updatePrimary(event, 0)
                val duration = (event.eventTime - downTime).coerceAtLeast(1L)
                val kind = when {
                    maxPointerCount > 1 -> "MULTI_TOUCH"
                    maxDistance <= touchSlop && duration < longPressMs -> "TAP"
                    maxDistance <= touchSlop -> "LONG_PRESS"
                    else -> "SWIPE"
                }
                val perPointerBudget = (MAX_TOTAL_POINTS / pointerPoints.size.coerceAtLeast(1)).coerceAtLeast(2)
                val flattened = pointerPoints.values.flatMap { downsample(it, perPointerBudget) }
                    .sortedWith(compareBy<PortalGesturePoint> { it.timeMs }.thenBy { it.pointerId })
                val captured = CapturedPortalGesture(
                    actionType = kind,
                    points = flattened,
                    durationMs = duration.coerceAtMost(60_000L),
                    downTimeMs = downTime,
                    upTimeMs = event.eventTime,
                    shouldRecord = shouldRecord
                )
                resetGesture()
                onGesture(captured)
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                resetGesture()
                invalidate()
                return true
            }
        }
        return true
    }

    private fun addPointer(event: MotionEvent, index: Int) {
        val id = event.getPointerId(index)
        val (x, y) = screenPoint(event, index)
        activePointers += id
        pointerPoints.getOrPut(id) { mutableListOf() }
        pointerOrigins[id] = x to y
        addPoint(id, x, y, event.eventTime - downTime)
        val eligible = canRecordAt(x, y)
        shouldRecord = if (pointerPoints.size == 1) eligible else shouldRecord && eligible
        maxPointerCount = maxOf(maxPointerCount, activePointers.size)
    }

    private fun screenPoint(event: MotionEvent, index: Int): Pair<Float, Float> {
        val location = IntArray(2)
        getLocationOnScreen(location)
        return (location[0] + event.getX(index)) to (location[1] + event.getY(index))
    }

    private fun updatePrimary(event: MotionEvent, index: Int) {
        val (x, y) = screenPoint(event, index)
        primaryX = x
        primaryY = y
        val origin = pointerOrigins[primaryPointerId] ?: (x to y)
        maxDistance = maxOf(maxDistance, hypot(x - origin.first, y - origin.second))
    }

    private fun addPoint(pointerId: Int, x: Float, y: Float, timeMs: Long) {
        val list = pointerPoints.getOrPut(pointerId) { mutableListOf() }
        if (list.size >= MAX_POINTS_PER_POINTER) return
        val point = PortalGesturePoint(
            xNorm = (x / displayWidth).coerceIn(0f, 1f),
            yNorm = (y / displayHeight).coerceIn(0f, 1f),
            timeMs = timeMs.coerceIn(0L, 60_000L),
            pointerId = pointerId
        )
        val previous = list.lastOrNull()
        if (previous == null || previous.xNorm != point.xNorm ||
            previous.yNorm != point.yNorm || previous.timeMs != point.timeMs) {
            list += point
        }
    }

    private fun downsample(source: List<PortalGesturePoint>, budget: Int): List<PortalGesturePoint> {
        if (source.size <= budget) return source.toList()
        val stride = (source.size - 1).toFloat() / (budget - 1).coerceAtLeast(1)
        return List(budget) { index -> source[kotlin.math.round(index * stride).toInt()] }
    }

    private fun resetGesture() {
        tracking = false
        shouldRecord = false
        downTime = 0L
        primaryPointerId = -1
        maxDistance = 0f
        maxPointerCount = 0
        pointerPoints.clear()
        pointerOrigins.clear()
        activePointers.clear()
        trail.reset()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(1f, 1f, width - 1f, height - 1f, borderPaint)
        if (tracking) {
            if (maxDistance > touchSlop) canvas.drawPath(trail, trailPaint)
            markerPaint.alpha = 180
            canvas.drawCircle(primaryX, primaryY, 9f * density, markerPaint)
        }
    }

    private companion object {
        const val MAX_POINTS_PER_POINTER = 250
        const val MAX_TOTAL_POINTS = 500
    }
}
