package app.olauncher.ui.glass

import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter

/**
 * Exact visual tokens from ImmersiveTheme.kt & ImmersiveGlass.kt,
 * tuned for launcher transparency over live wallpapers so surfaces read as bright, refractive
 * Liquid Glass rather than opaque dark cards.
 */
object LiquidGlassTokens {
    /** Third-resolution backdrop recording (9x fewer pixels through matrix + blur + lens). */
    const val RESOLUTION_SCALE = 0.33f

    const val THIN_DP = 56f
    const val LARGE_DP = 200f

    // Neutral charcoal glass tint matching Liquid Glass ImmersiveGlass.kt (0x1C1C22) with zero milky wash.
    // Slightly clearer on thin pills so refracted edges and chromatic dispersion pop vividly.
    const val GLASS_TINT_DARK_THIN_ALPHA = 0.24f
    const val GLASS_TINT_DARK_LARGE_ALPHA = 0.44f

    const val GLASS_TINT_LIGHT_THIN_ALPHA = 0.30f
    const val GLASS_TINT_LIGHT_LARGE_ALPHA = 0.50f

    // Fallback frost surface when RenderEffect is unavailable (API < 31 / e-ink)
    const val FROST_FILL_DARK = 0xB82C2C36.toInt()
    const val FROST_FILL_LIGHT = 0xC8F4F5F9.toInt()
    const val GLASS_EDGE_DARK = 0x2EFFFFFF
    const val GLASS_EDGE_LIGHT = 0x2E000000

    // Inset surfaces & semantic tokens (ImmersiveTheme.kt)
    const val PAGE_DARK = Color.BLACK
    const val PAGE_LIGHT = 0xFFF2F2F7.toInt()
    const val RAISED_DARK = 0xFF1C1C1E.toInt()
    const val RAISED_LIGHT = Color.WHITE
    const val SEPARATOR_DARK = 0x4DFFFFFF // white @ 30% — stays crisp over bright refracted glass
    const val SEPARATOR_LIGHT = 0x33000000 // black @ 20%
    const val TEXT_DARK = Color.WHITE
    const val TEXT_SECONDARY_DARK = 0xB3FFFFFF.toInt() // white @ 70%
    const val TEXT_TERTIARY_DARK = 0x73FFFFFF // white @ 45%
    const val TEXT_LIGHT = 0xFF111114.toInt()
    const val TEXT_SECONDARY_LIGHT = 0xA6111114.toInt()

    const val ACCENT = 0xFFFF4F7B.toInt()
    const val DESTRUCTIVE = 0xFFFF453A.toInt()

    const val RIM_WIDTH_DP = 0.75f
    const val RIM_ALPHA = 0.90f

    const val CARD_RADIUS_DP = 20f
    const val MENU_RADIUS_DP = 22f
    const val DIALOG_RADIUS_DP = 28f
    const val PILL_RADIUS_DP = 100f

    const val GUTTER_DP = 20f
    const val SEPARATOR_INSET_DP = 16f

    /** Color matrix matching Liquid Glass exact vibrancy (`brightness = -0.03f, saturation = 1.6f`). */
    fun createVibrancyFilter(brightness: Float = -0.03f, saturation: Float = 1.6f): ColorMatrixColorFilter {
        val invSat = 1f - saturation
        val r = 0.213f * invSat
        val g = 0.715f * invSat
        val b = 0.072f * invSat
        val t = brightness * 255f
        val matrix = ColorMatrix(
            floatArrayOf(
                r + saturation, g, b, 0f, t,
                r, g + saturation, b, 0f, t,
                r, g, b + saturation, 0f, t,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        return ColorMatrixColorFilter(matrix)
    }

    fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun tintForDepth(isDark: Boolean, minDimensionDp: Float): Int {
        val depth = ((minDimensionDp - THIN_DP) / (LARGE_DP - THIN_DP)).coerceIn(0f, 1f)
        return if (isDark) {
            val alpha = (mix(GLASS_TINT_DARK_THIN_ALPHA, GLASS_TINT_DARK_LARGE_ALPHA, depth) * 255f).toInt()
            Color.argb(alpha, 0x1C, 0x1C, 0x22)
        } else {
            val alpha = (mix(GLASS_TINT_LIGHT_THIN_ALPHA, GLASS_TINT_LIGHT_LARGE_ALPHA, depth) * 255f).toInt()
            Color.argb(alpha, 0xF5, 0xF7, 0xFC)
        }
    }
}
