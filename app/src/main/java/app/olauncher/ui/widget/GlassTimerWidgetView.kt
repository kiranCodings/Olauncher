package app.olauncher.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import app.olauncher.R
import app.olauncher.helper.TimerAlertReceiver
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.helper.showToast
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.LiquidGlassView
import app.olauncher.ui.glass.isLiquidGlassEnabled
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Circular infinite-wheel (0 <-> 60) Liquid Glass Quick Timer widget with Apple G2 continuous
 * corners, smooth continuous scale/opacity drum physics, subtle warm coral/amber ambient glow,
 * icon-only controls (Play / Pause / Reset), and a live reverse MM:SS countdown synced with
 * Android's system Clock app via [AlarmClock.ACTION_SET_TIMER].
 */
class GlassTimerWidgetView(
    context: Context,
    override val widgetId: Int,
) : LiquidGlassView(context), WidgetHostView {

    override var isEditMode: Boolean = false
    override var onWidgetLongPress: ((View) -> Unit)? = null

    private enum class TimerState { IDLE, RUNNING, PAUSED }

    private val wheelCount = 61 // 0..60 inclusive, circular wrap
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val handler = Handler(Looper.getMainLooper())
    private val density = resources.displayMetrics.density

    private var downRawX = 0f
    private var downRawY = 0f
    private var downLocalX = 0f
    private var downLocalY = 0f
    private var lastTouchY = 0f
    private var isDraggingWheel = false
    private var hasPerformedLongPress = false
    private var longPressRunnable: Runnable? = null

    private var velocityTracker: VelocityTracker? = null
    private val scroller = OverScroller(context)
    private var flingRunnable: Runnable? = null

    // Unbounded continuous wheel position; displayed value is wrapValue(round(scrollPos))
    private var scrollPos = 5f
    private var lastHapticIndex = 5
    private var selectedMinutes = 5

    // Countdown state (persisted per widgetId)
    private var timerState = TimerState.IDLE
    private var totalDurationMs = 0L
    private var remainingMs = 0L
    private var endWallMs = 0L
    private var tickRunnable: Runnable? = null

    // Button hit rects updated every draw
    private val primaryBtnRect = RectF() // Play (IDLE) or Pause/Resume (RUNNING/PAUSED)
    private val resetBtnRect = RectF()   // Reset (RUNNING/PAUSED)
    private val countdownRect = RectF()  // Tap MM:SS to open system Clock timers

    private val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val currentClockFormat = SimpleDateFormat("h:mm", Locale.getDefault())

    // Colors (subtle coral -> warm amber Liquid Glass accents)
    private val accentCoral = Color.rgb(255, 92, 128)
    private val accentAmber = Color.rgb(255, 168, 88)

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * density
    }
    private val btnFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val btnBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * density
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ringTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringProgressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val iconPath = Path()
    private val arcRect = RectF()
    private var lastGlowW = 0
    private var lastGlowH = 0

    private val prefsName = TimerAlertReceiver.PREFS_NAME

    init {
        cornerRadiusDp = 26f
        continuousCorners = true
        enablePressBulge = false
        sampleForegroundViews = false
        restoreTimerState()
        applyGlassState()
    }

    fun applyGlassState() {
        val glassOn = context.isLiquidGlassEnabled()
        glassEnabled = glassOn
        if (!glassOn) {
            val isDark = context.isDarkThemeOn()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26f * density
                setColor(if (isDark) Color.rgb(30, 31, 38) else Color.rgb(245, 246, 250))
            }
        } else {
            background = null
        }
        invalidate()
    }

    private fun wrapValue(index: Int): Int {
        val m = index % wheelCount
        return if (m < 0) m + wheelCount else m
    }

    private fun primaryColor(): Int =
        if (context.isDarkThemeOn() || context.isLiquidGlassEnabled()) Color.WHITE else LiquidGlassTokens.TEXT_LIGHT

    private fun secondaryColor(alpha: Int = 185): Int {
        val c = primaryColor()
        return Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c))
    }

    private fun itemHeightPx(): Float {
        val h = height.toFloat().coerceAtLeast(130f * density)
        return (h * 0.22f).coerceIn(28f * density, 44f * density)
    }

    private fun ensureShaders(w: Float, h: Float) {
        val wi = w.toInt()
        val hi = h.toInt()
        if (wi == lastGlowW && hi == lastGlowH) return
        lastGlowW = wi
        lastGlowH = hi

        val cx = w / 2f
        val cy = h * 0.44f
        val radius = min(w, h) * 0.62f
        glowPaint.shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            intArrayOf(
                Color.argb(52, 255, 92, 128),
                Color.argb(26, 255, 168, 88),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        ringProgressPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(accentCoral, accentAmber),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        ensureShaders(w, h)

        val cx = w / 2f
        val darkOrGlass = context.isDarkThemeOn() || context.isLiquidGlassEnabled()

        // Subtle warm coral/amber ambient glow behind the dial
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        // Top subtle clock label
        metaPaint.textSize = 10.5f * density
        metaPaint.color = secondaryColor(145)
        canvas.drawText(currentClockFormat.format(Date()), cx, 18f * density, metaPaint)

        if (timerState == TimerState.IDLE) {
            drawWheelMode(canvas, w, h, cx, darkOrGlass)
        } else {
            drawCountdownMode(canvas, w, h, cx, darkOrGlass)
        }
    }

    private fun drawWheelMode(canvas: Canvas, w: Float, h: Float, cx: Float, darkOrGlass: Boolean) {
        val topArea = 26f * density
        val bottomBtnSize = (min(w * 0.28f, 40f * density)).coerceAtLeast(32f * density)
        val bottomBtnCenterY = h - 14f * density - bottomBtnSize / 2f
        val wheelCenterY = (topArea + (bottomBtnCenterY - bottomBtnSize / 2f - 18f * density)) / 2f
        val itemH = itemHeightPx()

        // Soft frosted pill behind the selected center minute
        val pillH = itemH * 1.02f
        val pillW = (w - 30f * density).coerceAtLeast(64f * density)
        val pillRadius = pillH / 2f
        pillPaint.color = if (darkOrGlass) Color.argb(38, 255, 255, 255) else Color.argb(24, 0, 0, 0)
        pillBorderPaint.color = if (selectedMinutes > 0) {
            Color.argb(110, 255, 130, 110)
        } else {
            if (darkOrGlass) Color.argb(58, 255, 255, 255) else Color.argb(36, 0, 0, 0)
        }
        canvas.drawRoundRect(
            cx - pillW / 2f, wheelCenterY - pillH / 2f,
            cx + pillW / 2f, wheelCenterY + pillH / 2f,
            pillRadius, pillRadius, pillPaint
        )
        canvas.drawRoundRect(
            cx - pillW / 2f, wheelCenterY - pillH / 2f,
            cx + pillW / 2f, wheelCenterY + pillH / 2f,
            pillRadius, pillRadius, pillBorderPaint
        )

        // Smooth continuous circular wheel (0 <-> 60 wrap-around with 3D drum scaling)
        val baseIndex = scrollPos.roundToInt()
        val pc = primaryColor()
        for (offset in -3..3) {
            val rawIndex = baseIndex + offset
            val displayVal = wrapValue(rawIndex)
            val delta = rawIndex - scrollPos
            val absDist = abs(delta)
            if (absDist > 2.4f) continue

            // Curved drum Y projection (feels like a rotating physical cylinder)
            val angle = (delta / 2.6f) * (Math.PI / 2.0)
            val y = wheelCenterY + (sin(angle) * itemH * 2.05f).toFloat()
            val perspective = cos(angle).toFloat().coerceIn(0f, 1f)

            // Smooth continuous size & alpha ramp (zero sudden jumps!)
            val focus = (1f - (absDist / 2.15f)).coerceIn(0f, 1f)
            val eased = focus.pow(1.45f)
            val sizeSp = 12f + eased * 21f // smoothly grows from 12sp -> 33sp
            val alpha = (perspective * (0.15f + 0.85f * eased) * 255f).toInt().coerceIn(0, 255)

            numberPaint.textSize = sizeSp * density
            numberPaint.typeface = if (eased > 0.55f) Typeface.create("sans-serif-medium", Typeface.BOLD)
            else Typeface.create("sans-serif", Typeface.NORMAL)
            numberPaint.color = Color.argb(alpha, Color.red(pc), Color.green(pc), Color.blue(pc))

            val fm = numberPaint.fontMetrics
            val baseline = y - (fm.ascent + fm.descent) / 2f
            canvas.drawText(displayVal.toString(), cx, baseline, numberPaint)
        }

        // Subtle live "Ends h:mm a" caption above the Start icon
        val endsY = bottomBtnCenterY - bottomBtnSize / 2f - 7f * density
        metaPaint.textSize = 10.5f * density
        if (selectedMinutes > 0) {
            metaPaint.color = Color.argb(210, 255, 198, 165)
            val endMillis = System.currentTimeMillis() + selectedMinutes * 60_000L
            canvas.drawText(
                context.getString(R.string.timer_ends_format, timeFormat.format(Date(endMillis))),
                cx, endsY, metaPaint
            )
        } else {
            metaPaint.color = secondaryColor(135)
            canvas.drawText("0 – 60 min", cx, endsY, metaPaint)
        }

        // Bottom circular Start (Play) icon button
        val r = bottomBtnSize / 2f
        primaryBtnRect.set(cx - r, bottomBtnCenterY - r, cx + r, bottomBtnCenterY + r)
        resetBtnRect.setEmpty()
        countdownRect.setEmpty()

        val enabled = selectedMinutes > 0
        if (enabled) {
            btnFillPaint.shader = LinearGradient(
                primaryBtnRect.left, primaryBtnRect.top, primaryBtnRect.right, primaryBtnRect.bottom,
                intArrayOf(accentCoral, accentAmber),
                null, Shader.TileMode.CLAMP
            )
        } else {
            btnFillPaint.shader = null
            btnFillPaint.color = Color.argb(38, 255, 255, 255)
        }
        canvas.drawCircle(cx, bottomBtnCenterY, r, btnFillPaint)
        btnFillPaint.shader = null
        btnBorderPaint.color = if (enabled) Color.argb(110, 255, 255, 255) else Color.argb(45, 255, 255, 255)
        canvas.drawCircle(cx, bottomBtnCenterY, r, btnBorderPaint)

        drawPlayIcon(canvas, cx + 1f * density, bottomBtnCenterY, r * 0.42f, if (enabled) Color.WHITE else secondaryColor(110))
    }

    private fun drawCountdownMode(canvas: Canvas, w: Float, h: Float, cx: Float, darkOrGlass: Boolean) {
        val bottomBtnSize = (min(w * 0.25f, 38f * density)).coerceAtLeast(30f * density)
        val bottomBtnCenterY = h - 14f * density - bottomBtnSize / 2f
        val topArea = 26f * density
        val availH = (bottomBtnCenterY - bottomBtnSize / 2f - topArea - 8f * density).coerceAtLeast(60f * density)
        val ringDiameter = min(w - 28f * density, availH).coerceAtLeast(56f * density)
        val ringCy = topArea + availH / 2f
        val ringR = ringDiameter / 2f

        val strokeW = 4.5f * density
        ringTrackPaint.strokeWidth = strokeW
        ringTrackPaint.color = if (darkOrGlass) Color.argb(42, 255, 255, 255) else Color.argb(30, 0, 0, 0)
        ringProgressPaint.strokeWidth = strokeW

        arcRect.set(cx - ringR + strokeW, ringCy - ringR + strokeW, cx + ringR - strokeW, ringCy + ringR - strokeW)
        canvas.drawOval(arcRect, ringTrackPaint)

        val progress = if (totalDurationMs > 0L) (remainingMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f) else 0f
        if (progress > 0f) {
            canvas.drawArc(arcRect, -90f, progress * 360f, false, ringProgressPaint)
        }

        // Reverse MM:SS countdown text inside the ring
        val totalSec = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        val text = String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
        val pc = primaryColor()
        numberPaint.textSize = (ringDiameter * 0.24f).coerceIn(18f * density, 30f * density)
        numberPaint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        numberPaint.color = Color.argb(if (timerState == TimerState.PAUSED) 180 else 255, Color.red(pc), Color.green(pc), Color.blue(pc))
        val fm = numberPaint.fontMetrics
        canvas.drawText(text, cx, ringCy - (fm.ascent + fm.descent) / 2f, numberPaint)
        countdownRect.set(arcRect)

        // Two icon-only buttons at the bottom: Pause/Resume & Reset
        val r = bottomBtnSize / 2f
        val gap = 12f * density
        val leftCx = cx - r - gap / 2f
        val rightCx = cx + r + gap / 2f

        primaryBtnRect.set(leftCx - r, bottomBtnCenterY - r, leftCx + r, bottomBtnCenterY + r)
        resetBtnRect.set(rightCx - r, bottomBtnCenterY - r, rightCx + r, bottomBtnCenterY + r)

        // Pause / Resume button
        btnFillPaint.shader = LinearGradient(
            primaryBtnRect.left, primaryBtnRect.top, primaryBtnRect.right, primaryBtnRect.bottom,
            intArrayOf(accentCoral, accentAmber), null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(leftCx, bottomBtnCenterY, r, btnFillPaint)
        btnFillPaint.shader = null
        btnBorderPaint.color = Color.argb(110, 255, 255, 255)
        canvas.drawCircle(leftCx, bottomBtnCenterY, r, btnBorderPaint)
        if (timerState == TimerState.RUNNING) {
            drawPauseIcon(canvas, leftCx, bottomBtnCenterY, r * 0.42f, Color.WHITE)
        } else {
            drawPlayIcon(canvas, leftCx + 1f * density, bottomBtnCenterY, r * 0.42f, Color.WHITE)
        }

        // Reset button
        btnFillPaint.color = if (darkOrGlass) Color.argb(46, 255, 255, 255) else Color.argb(30, 0, 0, 0)
        canvas.drawCircle(rightCx, bottomBtnCenterY, r, btnFillPaint)
        btnBorderPaint.color = if (darkOrGlass) Color.argb(80, 255, 255, 255) else Color.argb(45, 0, 0, 0)
        canvas.drawCircle(rightCx, bottomBtnCenterY, r, btnBorderPaint)
        drawResetIcon(canvas, rightCx, bottomBtnCenterY, r * 0.42f, primaryColor())
    }

    private fun drawPlayIcon(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        iconPaint.style = Paint.Style.FILL
        iconPaint.color = color
        iconPath.reset()
        iconPath.moveTo(cx - radius * 0.65f, cy - radius * 0.85f)
        iconPath.lineTo(cx + radius * 0.85f, cy)
        iconPath.lineTo(cx - radius * 0.65f, cy + radius * 0.85f)
        iconPath.close()
        canvas.drawPath(iconPath, iconPaint)
    }

    private fun drawPauseIcon(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        iconPaint.style = Paint.Style.FILL
        iconPaint.color = color
        val barW = radius * 0.46f
        val barH = radius * 1.55f
        val gap = radius * 0.36f
        val cr = barW * 0.4f
        canvas.drawRoundRect(cx - gap / 2f - barW, cy - barH / 2f, cx - gap / 2f, cy + barH / 2f, cr, cr, iconPaint)
        canvas.drawRoundRect(cx + gap / 2f, cy - barH / 2f, cx + gap / 2f + barW, cy + barH / 2f, cr, cr, iconPaint)
    }

    private fun drawResetIcon(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        iconPaint.style = Paint.Style.STROKE
        iconPaint.strokeWidth = 2.0f * density
        iconPaint.color = color
        val arm = radius * 0.78f
        canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, iconPaint)
        canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, iconPaint)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isEditMode) return super.dispatchTouchEvent(ev)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                hasPerformedLongPress = false
                isDraggingWheel = false
                downRawX = ev.rawX
                downRawY = ev.rawY
                downLocalX = ev.x
                downLocalY = ev.y
                lastTouchY = ev.rawY
                stopFling()
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                cancelLongPressCheck()
                val runnable = Runnable {
                    if (!isAttachedToWindow || !isShown || !hasWindowFocus() || isDraggingWheel) return@Runnable
                    hasPerformedLongPress = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onWidgetLongPress?.invoke(this)
                }
                longPressRunnable = runnable
                handler.postDelayed(runnable, longPressTimeout)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = abs(ev.rawX - downRawX)
                val dy = abs(ev.rawY - downRawY)
                if (!isDraggingWheel) {
                    if (timerState == TimerState.IDLE && dy > touchSlop && dy >= dx * 0.75f) {
                        isDraggingWheel = true
                        cancelLongPressCheck()
                        parent?.requestDisallowInterceptTouchEvent(true)
                    } else if (dx > touchSlop) {
                        cancelLongPressCheck()
                        return false
                    }
                }
                if (isDraggingWheel && !hasPerformedLongPress) {
                    val deltaY = ev.rawY - lastTouchY
                    lastTouchY = ev.rawY
                    setScrollPos(scrollPos - deltaY / itemHeightPx())
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                cancelLongPressCheck()
                if (hasPerformedLongPress) {
                    hasPerformedLongPress = false
                    cleanupVelocity()
                    return true
                }
                if (isDraggingWheel) {
                    isDraggingWheel = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    velocityTracker?.addMovement(ev)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vy = velocityTracker?.yVelocity ?: 0f
                    cleanupVelocity()
                    startFlingOrSnap(vy)
                    return true
                }
                cleanupVelocity()
                handleTap(ev.x, ev.y)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_CANCEL -> {
                cancelLongPressCheck()
                isDraggingWheel = false
                hasPerformedLongPress = false
                parent?.requestDisallowInterceptTouchEvent(false)
                cleanupVelocity()
                if (timerState == TimerState.IDLE) {
                    snapToNearest()
                }
                return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun handleTap(x: Float, y: Float) {
        if (TimerAlertReceiver.isAlarmRinging) {
            TimerAlertReceiver.stopAlarm(context, widgetId)
            invalidate()
            return
        }
        if (timerState == TimerState.IDLE) {
            if (primaryBtnRect.contains(x, y) && selectedMinutes > 0) {
                startTimer(selectedMinutes)
            }
        } else {
            when {
                primaryBtnRect.contains(x, y) -> togglePauseResume()
                resetBtnRect.contains(x, y) -> resetTimer()
            }
        }
    }

    private fun setScrollPos(value: Float) {
        scrollPos = value
        val rawIndex = scrollPos.roundToInt()
        if (rawIndex != lastHapticIndex) {
            lastHapticIndex = rawIndex
            selectedMinutes = wrapValue(rawIndex)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        invalidate()
    }

    private fun startFlingOrSnap(velocityY: Float) {
        val itemH = itemHeightPx()
        if (abs(velocityY) < 220f) {
            snapToNearest()
            return
        }
        val startY = (scrollPos * itemH).roundToInt()
        scroller.fling(0, startY, 0, (-velocityY).roundToInt(), 0, 0, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2)
        val runner = object : Runnable {
            override fun run() {
                if (scroller.computeScrollOffset()) {
                    setScrollPos(scroller.currY / itemH)
                    handler.postDelayed(this, 16L)
                } else {
                    flingRunnable = null
                    snapToNearest()
                }
            }
        }
        flingRunnable = runner
        handler.post(runner)
    }

    private fun snapToNearest() {
        val target = scrollPos.roundToInt().toFloat()
        val start = scrollPos
        val dist = target - start
        if (abs(dist) < 0.01f) {
            setScrollPos(target)
            return
        }
        val startTime = SystemClock.uptimeMillis()
        val duration = 180L
        val runner = object : Runnable {
            override fun run() {
                val t = ((SystemClock.uptimeMillis() - startTime).toFloat() / duration).coerceIn(0f, 1f)
                val eased = 1f - (1f - t).pow(3)
                setScrollPos(start + dist * eased)
                if (t < 1f) {
                    handler.postDelayed(this, 16L)
                } else {
                    flingRunnable = null
                }
            }
        }
        flingRunnable = runner
        handler.post(runner)
    }

    private fun startTimer(minutes: Int) {
        totalDurationMs = minutes * 60_000L
        remainingMs = totalDurationMs
        endWallMs = System.currentTimeMillis() + totalDurationMs
        timerState = TimerState.RUNNING
        saveTimerState()
        TimerAlertReceiver.schedule(context, widgetId, endWallMs, minutes)
        context.showToast(context.getString(R.string.timer_set_format, minutes))
        startTickLoop()
        invalidate()
    }

    private fun togglePauseResume() {
        if (timerState == TimerState.RUNNING) {
            remainingMs = (endWallMs - System.currentTimeMillis()).coerceAtLeast(0L)
            timerState = TimerState.PAUSED
            TimerAlertReceiver.cancel(context, widgetId)
            stopTickLoop()
        } else if (timerState == TimerState.PAUSED) {
            endWallMs = System.currentTimeMillis() + remainingMs
            timerState = TimerState.RUNNING
            val mins = ((totalDurationMs + 59_999L) / 60_000L).toInt()
            TimerAlertReceiver.schedule(context, widgetId, endWallMs, mins)
            startTickLoop()
        }
        saveTimerState()
        invalidate()
    }

    private fun resetTimer() {
        stopTickLoop()
        TimerAlertReceiver.cancel(context, widgetId)
        timerState = TimerState.IDLE
        totalDurationMs = 0L
        remainingMs = 0L
        endWallMs = 0L
        saveTimerState()
        invalidate()
    }

    private fun startTickLoop() {
        stopTickLoop()
        val runner = object : Runnable {
            override fun run() {
                if (timerState != TimerState.RUNNING) return
                remainingMs = (endWallMs - System.currentTimeMillis()).coerceAtLeast(0L)
                if (remainingMs <= 0L) {
                    val mins = ((totalDurationMs + 59_999L) / 60_000L).toInt()
                    stopTickLoop()
                    timerState = TimerState.IDLE
                    totalDurationMs = 0L
                    remainingMs = 0L
                    endWallMs = 0L
                    saveTimerState()
                    if (!TimerAlertReceiver.isAlarmRinging) {
                        TimerAlertReceiver.startLoopingAlarm(context.applicationContext, widgetId, mins)
                    }
                    invalidate()
                    return
                }
                invalidate()
                handler.postDelayed(this, 250L)
            }
        }
        tickRunnable = runner
        handler.post(runner)
    }

    private fun stopTickLoop() {
        tickRunnable?.let { handler.removeCallbacks(it) }
        tickRunnable = null
    }

    private fun saveTimerState() {
        val sp = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        sp.edit()
            .putString("state_$widgetId", timerState.name)
            .putLong("total_$widgetId", totalDurationMs)
            .putLong("rem_$widgetId", remainingMs)
            .putLong("endWall_$widgetId", endWallMs)
            .putInt("sel_$widgetId", selectedMinutes)
            .apply()
    }

    private fun restoreTimerState() {
        val sp = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        selectedMinutes = sp.getInt("sel_$widgetId", 5).coerceIn(0, 60)
        scrollPos = selectedMinutes.toFloat()
        lastHapticIndex = selectedMinutes
        totalDurationMs = sp.getLong("total_$widgetId", 0L)
        remainingMs = sp.getLong("rem_$widgetId", 0L)
        endWallMs = sp.getLong("endWall_$widgetId", 0L)
        val savedState = runCatching {
            TimerState.valueOf(sp.getString("state_$widgetId", TimerState.IDLE.name) ?: TimerState.IDLE.name)
        }.getOrDefault(TimerState.IDLE)

        if (savedState == TimerState.RUNNING) {
            val left = endWallMs - System.currentTimeMillis()
            if (left > 0L) {
                remainingMs = left
                timerState = TimerState.RUNNING
                startTickLoop()
            } else {
                timerState = TimerState.IDLE
            }
        } else if (savedState == TimerState.PAUSED && remainingMs > 0L) {
            timerState = TimerState.PAUSED
        } else {
            timerState = TimerState.IDLE
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    override fun cancelLongPress() {
        cancelLongPressCheck()
        super.cancelLongPress()
    }

    private fun stopFling() {
        flingRunnable?.let { handler.removeCallbacks(it) }
        flingRunnable = null
        scroller.abortAnimation()
    }

    private fun cleanupVelocity() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun cancelLongPressCheck() {
        longPressRunnable?.let { handler.removeCallbacks(it) }
        longPressRunnable = null
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) cancelLongPressCheck()
        super.onWindowFocusChanged(hasWindowFocus)
    }

    fun release() {
        cancelLongPressCheck()
        stopTickLoop()
        stopFling()
        cleanupVelocity()
    }
}
