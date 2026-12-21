package app.olauncher.ui.glass

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.olauncher.data.Prefs
import app.olauncher.helper.dpToPx
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled
import java.lang.ref.WeakReference

/**
 * Floating Liquid Glass notification pill using [LiquidGlassView]
 * (live 0.33x backdrop + vibrancy + blur + AGSL lens refraction + specular rim).
 * Falls back to native [Toast] when Liquid Glass is OFF or no Activity window is available.
 */
object GlassToast {

    private val handler = Handler(Looper.getMainLooper())
    private var activeToastRef: WeakReference<ViewGroup>? = null
    private var dismissRunnable: Runnable? = null

    fun show(context: Context, message: String, duration: Int = Toast.LENGTH_SHORT) {
        val activity = context.findActivity()
        if (!Prefs(context).liquidGlassEnabled || activity == null || activity.isFinishing || activity.isDestroyed) {
            Toast.makeText(context, message, duration).show()
            return
        }

        val showOnMain = Runnable {
            dismissCurrent(immediate = true)
            val decor = activity.window?.decorView as? ViewGroup ?: run {
                Toast.makeText(context, message, duration).show()
                return@Runnable
            }
            val contentRoot = activity.findViewById<View>(android.R.id.content) ?: decor
            val isDark = activity.isDarkThemeOn()

            val glass = LiquidGlassView(activity).apply {
                cornerRadiusDp = LiquidGlassTokens.PILL_RADIUS_DP
                setBackdropSource(contentRoot)
                elevation = 12.dpToPx().toFloat()
            }

            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(20.dpToPx(), 13.dpToPx(), 20.dpToPx(), 13.dpToPx())
            }

            val dot = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(LiquidGlassTokens.ACCENT)
                }
            }
            row.addView(dot, LinearLayout.LayoutParams(8.dpToPx(), 8.dpToPx()).apply {
                marginEnd = 10.dpToPx()
            })

            val tv = TextView(activity).apply {
                text = message
                textSize = 14.5f
                maxLines = 2
                setTextColor(if (isDark) LiquidGlassTokens.TEXT_DARK else LiquidGlassTokens.TEXT_LIGHT)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            row.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            glass.addView(row)

            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = 96.dpToPx()
                marginStart = 24.dpToPx()
                marginEnd = 24.dpToPx()
            }

            val reducedMotion = activity.isEinkDisplay() || activity.isSystemAnimationsDisabled()
            decor.addView(glass, lp)
            activeToastRef = WeakReference(glass)

            if (!reducedMotion) {
                glass.alpha = 0f
                glass.scaleX = 0.90f
                glass.scaleY = 0.90f
                glass.translationY = 14.dpToPx().toFloat()
                glass.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(210L)
                    .setInterpolator(OvershootInterpolator(1.08f))
                    .start()
            }

            val delayMs = if (duration == Toast.LENGTH_LONG) 3200L else 2000L
            val dismiss = Runnable { dismissCurrent(immediate = reducedMotion) }
            dismissRunnable = dismiss
            handler.postDelayed(dismiss, delayMs)
        }

        if (Looper.myLooper() == Looper.getMainLooper()) showOnMain.run()
        else handler.post(showOnMain)
    }

    private fun dismissCurrent(immediate: Boolean) {
        dismissRunnable?.let { handler.removeCallbacks(it) }
        dismissRunnable = null
        val view = activeToastRef?.get() ?: return
        activeToastRef = null
        val parent = view.parent as? ViewGroup ?: return
        if (immediate) {
            parent.removeView(view)
        } else {
            view.animate()
                .alpha(0f)
                .scaleX(0.94f)
                .scaleY(0.94f)
                .setDuration(150L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { parent.removeView(view) }
                .start()
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
