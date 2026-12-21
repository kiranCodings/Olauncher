package app.olauncher.ui.glass

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import app.olauncher.data.Prefs
import app.olauncher.helper.dpToPx
import app.olauncher.helper.isDarkThemeOn

fun Context.isLiquidGlassEnabled(): Boolean = Prefs(this).liquidGlassEnabled

/**
 * liquidglass-matched inset group surface (#1C1C1E dark / #FFFFFF light, 14dp corner radius).
 */
fun createGlassCardDrawable(isDark: Boolean, cornerRadiusDp: Float = LiquidGlassTokens.CARD_RADIUS_DP): GradientDrawable {
    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = cornerRadiusDp * android.content.res.Resources.getSystem().displayMetrics.density
        setColor(if (isDark) LiquidGlassTokens.RAISED_DARK else LiquidGlassTokens.RAISED_LIGHT)
    }
}

/**
 * Subtle vertical edge fade for home/widget screen readability (only when Liquid Glass is ON).
 */
fun createEdgeScrimDrawable(isTop: Boolean, isDark: Boolean): GradientDrawable {
    val edgeRgb = if (isDark) Color.BLACK else Color.rgb(245, 246, 250)
    val edgeColor = Color.argb(if (isDark) 110 else 80, Color.red(edgeRgb), Color.green(edgeRgb), Color.blue(edgeRgb))
    val colors = if (isTop) intArrayOf(edgeColor, Color.TRANSPARENT) else intArrayOf(Color.TRANSPARENT, edgeColor)
    return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors)
}

fun View.applyGlassPillFallback(cornerRadiusDp: Float = LiquidGlassTokens.PILL_RADIUS_DP) {
    val isDark = context.isDarkThemeOn()
    background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = cornerRadiusDp * android.content.res.Resources.getSystem().displayMetrics.density
        setColor(if (isDark) LiquidGlassTokens.FROST_FILL_DARK else LiquidGlassTokens.FROST_FILL_LIGHT)
        setStroke(1.dpToPx().coerceAtLeast(1), if (isDark) LiquidGlassTokens.GLASS_EDGE_DARK else LiquidGlassTokens.GLASS_EDGE_LIGHT)
    }
}
