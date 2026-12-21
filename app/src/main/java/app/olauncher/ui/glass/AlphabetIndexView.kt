package app.olauncher.ui.glass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Minimalist right-side dynamic alphabet index scroller matching the frosted Liquid Glass mockup:
 * - Shows only starting letters actually present in the filtered app list, separated by dots.
 * - Includes a small vertical pill thumb tracking the active scroll/scrub position.
 * - Fires subtle CLOCK_TICK haptic feedback on letter changes while scrubbing.
 */
class AlphabetIndexView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onLetterSelected: ((Char) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    private var letters: List<Char> = emptyList()
    private var activeIndex: Int = 0
    private var isDark: Boolean = true
    private var isScrubbing: Boolean = false

    init {
        isClickable = true
        isFocusable = true
    }

    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 11f * sp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val handleRect = RectF()
    private val handleHeight = 20f * density
    private val handleWidth = 5f * density
    private val handleGap = 10f * density

    fun setTheme(dark: Boolean) {
        isDark = dark
        letterPaint.color = if (dark) Color.argb(178, 255, 255, 255) else Color.argb(178, 20, 20, 24)
        dotPaint.color = if (dark) Color.argb(120, 255, 255, 255) else Color.argb(110, 20, 20, 24)
        invalidate()
    }

    fun setLetters(newLetters: List<Char>) {
        if (letters == newLetters) return
        letters = newLetters
        activeIndex = activeIndex.coerceIn(0, (letters.size - 1).coerceAtLeast(0))
        invalidate()
    }

    fun setActiveLetter(letter: Char) {
        val idx = letters.indexOf(letter)
        if (idx >= 0 && idx != activeIndex) {
            activeIndex = idx
            invalidate()
        }
    }

    private fun trackTop(): Float = paddingTop + handleHeight + handleGap
    private fun trackBottom(): Float = (height - paddingBottom).toFloat()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (letters.isEmpty() || width <= 0 || height <= 0) return

        val cx = width / 2f
        val top = trackTop()
        val bottom = trackBottom()
        val availableH = (bottom - top).coerceAtLeast(1f)
        val count = letters.size
        val step = if (count > 1) availableH / (count - 1).toFloat() else 0f

        // Subtle translucent active pill behind the current letter so every letter stays 100% legible
        val frac = if (count > 1) activeIndex.toFloat() / (count - 1) else 0f
        val hy = if (count > 1) {
            (top + frac * availableH - handleHeight / 2f).coerceIn(paddingTop.toFloat(), bottom - handleHeight)
        } else {
            paddingTop.toFloat()
        }
        val pillW = 18f * density
        handleRect.set(cx - pillW / 2f, hy, cx + pillW / 2f, hy + handleHeight)
        val topColor = if (isDark) Color.argb(if (isScrubbing) 115 else 72, 255, 255, 255)
        else Color.argb(if (isScrubbing) 85 else 48, 20, 20, 28)
        val bottomColor = if (isDark) Color.argb(if (isScrubbing) 75 else 42, 220, 225, 240)
        else Color.argb(if (isScrubbing) 55 else 30, 40, 40, 56)
        handlePaint.shader = LinearGradient(
            0f, handleRect.top, 0f, handleRect.bottom,
            topColor, bottomColor, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(handleRect, pillW / 2f, pillW / 2f, handlePaint)

        val fm = letterPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) / 2f
        val dotRadius = 1.6f * density

        for (i in letters.indices) {
            val y = if (count > 1) top + i * step else top + availableH / 2f
            val isActive = i == activeIndex
            letterPaint.alpha = when {
                isActive && isScrubbing -> 255
                isActive -> 230
                else -> 165
            }
            canvas.drawText(letters[i].toString(), cx, y + baselineOffset, letterPaint)

            if (i < count - 1 && step >= 18f * density) {
                canvas.drawCircle(cx, y + step / 2f, dotRadius, dotPaint)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                isScrubbing = true
                parent?.requestDisallowInterceptTouchEvent(true)
                val top = trackTop()
                val availableH = (trackBottom() - top).coerceAtLeast(1f)
                val frac = ((event.y - top) / availableH).coerceIn(0f, 1f)
                val idx = (frac * (letters.size - 1)).roundToInt().coerceIn(0, letters.lastIndex)
                if (idx != activeIndex || event.actionMasked == MotionEvent.ACTION_DOWN) {
                    activeIndex = idx
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onLetterSelected?.invoke(letters[idx])
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isScrubbing = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return true
    }
}
