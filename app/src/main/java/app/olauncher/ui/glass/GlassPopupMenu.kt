package app.olauncher.ui.glass

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import app.olauncher.R
import app.olauncher.data.Prefs
import app.olauncher.helper.dpToPx
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled

data class GlassMenuItem(
    val id: Int,
    val title: String,
    val destructive: Boolean = false,
    val iconRes: Int = 0,
)

/**
 * Floating Liquid Glass popup menu replacing legacy Android [android.widget.PopupMenu]
 * (eliminates the opaque black OlPopupMenu rectangle on widget actions, widget page menus, and Settings).
 *
 * Uses [LiquidGlassView] (0.33x RenderNode backdrop + vibrancy + blur + AGSL lens refraction +
 * specular rim) AND Window-level background blur on API 31+ so the live system wallpaper blurs behind it.
 */
object GlassPopupMenu {

    fun show(
        context: Context,
        anchor: View,
        items: List<GlassMenuItem>,
        backdropSource: View? = anchor.rootView,
        preferStart: Boolean = true,
        screenX: Float? = null,
        screenY: Float? = null,
        onItemClick: (Int) -> Unit,
    ): PopupWindow? {
        if (items.isEmpty()) return null
        if (!Prefs(context).liquidGlassEnabled) {
            // Fallback to Olauncher's original PopupMenu when Liquid Glass is OFF
            val gravity = if (preferStart) Gravity.START else Gravity.END
            android.widget.PopupMenu(context, anchor, gravity).apply {
                items.forEachIndexed { idx, item ->
                    menu.add(0, item.id, idx, item.title)
                }
                setOnMenuItemClickListener { mi ->
                    onItemClick(mi.itemId)
                    true
                }
                show()
            }
            return null
        }

        val isDark = context.isDarkThemeOn()
        val glassView = LiquidGlassView(context).apply {
            cornerRadiusDp = LiquidGlassTokens.MENU_RADIUS_DP
            setBackdropSource(backdropSource)
            elevation = 16.dpToPx().toFloat()
        }

        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 6.dpToPx(), 0, 6.dpToPx())
        }

        val popupWidth = 196.dpToPx()
        lateinit var popup: PopupWindow

        items.forEachIndexed { index, item ->
            val contentColor = when {
                item.destructive -> LiquidGlassTokens.DESTRUCTIVE
                isDark -> LiquidGlassTokens.TEXT_DARK
                else -> LiquidGlassTokens.TEXT_LIGHT
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(18.dpToPx(), 13.dpToPx(), 18.dpToPx(), 13.dpToPx())
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    popup.dismiss()
                    onItemClick(item.id)
                }
            }
            if (item.iconRes != 0) {
                val icon = android.widget.ImageView(context).apply {
                    setImageResource(item.iconRes)
                    imageTintList = android.content.res.ColorStateList.valueOf(contentColor)
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                row.addView(icon, LinearLayout.LayoutParams(18.dpToPx(), 18.dpToPx()).apply {
                    marginEnd = 12.dpToPx()
                })
            }
            val label = TextView(context).apply {
                text = item.title
                textSize = 15.5f
                setTextColor(contentColor)
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            list.addView(
                row,
                LinearLayout.LayoutParams(popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            if (index < items.lastIndex) {
                val divider = View(context).apply {
                    setBackgroundColor(
                        if (isDark) LiquidGlassTokens.SEPARATOR_DARK else LiquidGlassTokens.SEPARATOR_LIGHT
                    )
                }
                list.addView(
                    divider,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (1f * context.resources.displayMetrics.density).toInt().coerceAtLeast(2)
                    ).apply {
                        marginStart = LiquidGlassTokens.SEPARATOR_INSET_DP.toInt().dpToPx()
                        marginEnd = LiquidGlassTokens.SEPARATOR_INSET_DP.toInt().dpToPx()
                    }
                )
            }
        }

        glassView.addView(
            list,
            ViewGroup.LayoutParams(popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        popup = PopupWindow(
            glassView,
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = 0f
            animationStyle = 0
        }

        // Measure to place cleanly inside screen bounds
        glassView.measure(
            View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val menuH = glassView.measuredHeight
        val dm = context.resources.displayMetrics
        val margin = 14.dpToPx()

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val rawX = (screenX ?: loc[0].toFloat()).toInt()
        val rawY = (screenY ?: (loc[1] + anchor.height).toFloat()).toInt()

        val targetX = (if (preferStart) rawX else rawX - popupWidth)
            .coerceIn(margin, (dm.widthPixels - popupWidth - margin).coerceAtLeast(margin))
        val targetY = rawY.coerceIn(margin * 3, (dm.heightPixels - menuH - margin * 3).coerceAtLeast(margin))

        popup.showAtLocation(anchor.rootView, Gravity.TOP or Gravity.START, targetX, targetY)

        // Note: Do NOT apply full-screen Window FLAG_BLUR_BEHIND on small context menus —
        // LiquidGlassView already samples, blurs, and refracts ONLY the pixels inside the 22dp menu bounds
        // while keeping the widgets and wallpaper behind it razor-sharp.

        // Crisp Liquid Glass spring entrance
        if (!context.isEinkDisplay() && !context.isSystemAnimationsDisabled()) {
            glassView.alpha = 0f
            glassView.scaleX = 0.88f
            glassView.scaleY = 0.88f
            glassView.pivotX = if (preferStart) 0f else popupWidth.toFloat()
            glassView.pivotY = 0f
            glassView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .setInterpolator(OvershootInterpolator(1.08f))
                .start()
        }

        return popup
    }
}
