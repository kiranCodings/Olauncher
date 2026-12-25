package app.olauncher.ui.widget

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import app.olauncher.R
import app.olauncher.helper.getColorFromAttr
import kotlin.math.abs

class LauncherAppWidgetHostView(context: Context) : AppWidgetHostView(context), WidgetHostView {

    override val widgetId: Int get() = appWidgetId
    override var onWidgetLongPress: ((View) -> Unit)? = null
    override var isEditMode: Boolean = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val handler = Handler(Looper.getMainLooper())

    private var downX = 0f
    private var downY = 0f
    private var hasPerformedLongPress = false
    private var longPressRunnable: Runnable? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isEditMode) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    hasPerformedLongPress = false
                    downX = ev.rawX
                    downY = ev.rawY
                    cancelLongPressCheck()
                    val runnable = Runnable {
                        if (!isAttachedToWindow || !isShown || !hasWindowFocus()) return@Runnable
                        hasPerformedLongPress = true
                        // Cancel child widget press so lifting the finger doesn't fire a click
                        val now = SystemClock.uptimeMillis()
                        val cancelEvent = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                        super.dispatchTouchEvent(cancelEvent)
                        cancelEvent.recycle()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onWidgetLongPress?.invoke(this)
                    }
                    longPressRunnable = runnable
                    handler.postDelayed(runnable, longPressTimeout)
                }

                MotionEvent.ACTION_MOVE -> {
                    if (abs(ev.rawX - downX) > touchSlop || abs(ev.rawY - downY) > touchSlop) {
                        cancelLongPressCheck()
                    }
                }

                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    cancelLongPressCheck()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (isEditMode) return true

        if (hasPerformedLongPress) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                hasPerformedLongPress = false
            }
            return true
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (hasPerformedLongPress) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                hasPerformedLongPress = false
            }
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        cancelLongPressCheck()
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) cancelLongPressCheck()
        super.onWindowFocusChanged(hasWindowFocus)
    }

    override fun cancelLongPress() {
        cancelLongPressCheck()
        super.cancelLongPress()
    }

    private fun cancelLongPressCheck() {
        longPressRunnable?.let { handler.removeCallbacks(it) }
        longPressRunnable = null
    }

    override fun getErrorView(): View {
        android.util.Log.w("OlauncherWidget", "Widget failed to inflate: id=$appWidgetId provider=${appWidgetInfo?.provider}")
        return TextView(context).apply {
            text = context.getString(R.string.widget_load_failed)
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(android.graphics.Color.argb(210, 255, 255, 255))
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 18f * resources.displayMetrics.density
                setColor(android.graphics.Color.argb(120, 28, 28, 34))
            }
        }
    }
}
