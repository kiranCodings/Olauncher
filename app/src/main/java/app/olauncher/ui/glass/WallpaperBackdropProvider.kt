package app.olauncher.ui.glass

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import app.olauncher.helper.isDarkThemeOn
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Provides a screen-aligned, 0.33x-resolution cached bitmap of the user's live wallpaper so
 * [LiquidGlassView] can run real vibrancy, blur, and AGSL lens refraction over the launcher
 * wallpaper (which lives in a separate SurfaceFlinger window behind android.R.id.content).
 *
 * If Android 13+ blocks direct WallpaperManager drawable reads (SecurityException without
 * storage permission), falls back seamlessly to a smooth mesh gradient built from the real
 * permission-free [android.app.WallpaperColors] palette.
 */
object WallpaperBackdropProvider {

    @Volatile
    private var cachedBitmap: Bitmap? = null

    @Volatile
    private var cachedWallpaperId: Int = Int.MIN_VALUE

    @Volatile
    private var cachedScreenW: Int = 0

    @Volatile
    private var cachedScreenH: Int = 0

    @Volatile
    private var cachedIsDark: Boolean = true

    @Volatile
    private var isRealWallpaperBitmap: Boolean = false

    private val lock = Any()

    /** True when the cached bitmap contains actual decoded wallpaper pixels. */
    fun hasRealWallpaperPixels(): Boolean = isRealWallpaperBitmap

    /** Invalidates the cached wallpaper bitmap (call on ACTION_WALLPAPER_CHANGED). */
    fun invalidate() {
        synchronized(lock) {
            cachedWallpaperId = Int.MIN_VALUE
            cachedBitmap = null
            isRealWallpaperBitmap = false
        }
    }

    /**
     * Returns the cached 0.33x-scaled screen-aligned wallpaper bitmap, refreshing only when
     * the wallpaper ID, screen dimensions, or theme mode change.
     */
    fun getBackdropBitmap(context: Context): Bitmap? {
        val appContext = context.applicationContext
        val wm = WallpaperManager.getInstance(appContext)
        val (screenW, screenH) = getScreenSize(appContext)
        if (screenW <= 0 || screenH <= 0) return null

        val wallpaperId = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
            } else {
                0
            }
        } catch (_: Exception) {
            -1
        }
        val isDark = context.isDarkThemeOn()

        val existing = cachedBitmap
        if (existing != null &&
            !existing.isRecycled &&
            wallpaperId == cachedWallpaperId &&
            screenW == cachedScreenW &&
            screenH == cachedScreenH &&
            isDark == cachedIsDark
        ) {
            return existing
        }

        synchronized(lock) {
            val recheck = cachedBitmap
            if (recheck != null &&
                !recheck.isRecycled &&
                wallpaperId == cachedWallpaperId &&
                screenW == cachedScreenW &&
                screenH == cachedScreenH &&
                isDark == cachedIsDark
            ) {
                return recheck
            }

            val k = LiquidGlassTokens.RESOLUTION_SCALE
            val targetW = (screenW * k).roundToInt().coerceAtLeast(1)
            val targetH = (screenH * k).roundToInt().coerceAtLeast(1)

            val bitmap = tryDecodeWallpaper(wm, targetW, targetH)
            if (bitmap != null) {
                cachedBitmap = bitmap
                isRealWallpaperBitmap = true
            } else {
                // Never draw a fake opaque 3-color gradient over the real wallpaper.
                cachedBitmap = null
                isRealWallpaperBitmap = false
            }
            cachedWallpaperId = wallpaperId
            cachedScreenW = screenW
            cachedScreenH = screenH
            cachedIsDark = isDark
            return cachedBitmap
        }
    }

    private fun tryDecodeWallpaper(wm: WallpaperManager, targetW: Int, targetH: Int): Bitmap? {
        val drawable: Drawable = try {
            wm.drawable ?: wm.peekDrawable() ?: run {
                android.util.Log.w("LiquidGlass", "WallpaperManager drawable/peekDrawable returned null")
                return null
            }
        } catch (e: SecurityException) {
            android.util.Log.w("LiquidGlass", "WallpaperManager SecurityException: ${e.message}")
            return null
        } catch (e: Exception) {
            android.util.Log.w("LiquidGlass", "WallpaperManager error: ${e.message}")
            return null
        }

        return try {
            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
                val src = drawable.bitmap
                val srcRect = centerCropRect(src.width, src.height, targetW, targetH)
                val dstRect = Rect(0, 0, targetW, targetH)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(src, srcRect, dstRect, paint)
            } else {
                val dw = drawable.intrinsicWidth.takeIf { it > 0 } ?: targetW
                val dh = drawable.intrinsicHeight.takeIf { it > 0 } ?: targetH
                val scale = max(targetW.toFloat() / dw, targetH.toFloat() / dh)
                val sw = (dw * scale).roundToInt()
                val sh = (dh * scale).roundToInt()
                val left = (targetW - sw) / 2
                val top = (targetH - sh) / 2
                drawable.setBounds(left, top, left + sw, top + sh)
                drawable.draw(canvas)
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Zero-permission fallback: builds a soft ambient gradient matching the live system
     * wallpaper's reported [android.app.WallpaperColors] so glass still reflects wallpaper hues.
     */
    private fun buildPaletteFallback(
        wm: WallpaperManager,
        targetW: Int,
        targetH: Int,
        isDark: Boolean,
    ): Bitmap {
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val defaultBase = if (isDark) Color.rgb(18, 24, 38) else Color.rgb(225, 232, 246)
        var c1 = defaultBase
        var c2 = if (isDark) Color.rgb(72, 92, 138) else Color.rgb(180, 200, 235)
        var c3 = if (isDark) Color.rgb(42, 34, 72) else Color.rgb(210, 198, 232)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.let { wc ->
                    c1 = wc.primaryColor.toArgb()
                    c2 = wc.secondaryColor?.toArgb() ?: blend(c1, Color.WHITE, 0.25f)
                    c3 = wc.tertiaryColor?.toArgb() ?: blend(c1, if (isDark) Color.BLACK else Color.WHITE, 0.35f)
                }
            } catch (_: Exception) {
            }
        }

        val w = targetW.toFloat()
        val h = targetH.toFloat()
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h, c2, c1, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.25f, h * 0.28f, max(w, h) * 0.72f,
                intArrayOf(withAlpha(c3, 180), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        val glow2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.85f, h * 0.72f, max(w, h) * 0.65f,
                intArrayOf(withAlpha(c2, 140), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, glow2)
        return out
    }

    private fun centerCropRect(srcW: Int, srcH: Int, dstW: Int, dstH: Int): Rect {
        val srcRatio = srcW.toFloat() / srcH.coerceAtLeast(1)
        val dstRatio = dstW.toFloat() / dstH.coerceAtLeast(1)
        return if (srcRatio > dstRatio) {
            val cropW = (srcH * dstRatio).roundToInt().coerceAtMost(srcW)
            val left = (srcW - cropW) / 2
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / dstRatio).roundToInt().coerceAtMost(srcH)
            val top = (srcH - cropH) / 2
            Rect(0, top, srcW, top + cropH)
        }
    }

    private fun getScreenSize(context: Context): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val inv = 1f - t
        return Color.rgb(
            (Color.red(a) * inv + Color.red(b) * t).roundToInt(),
            (Color.green(a) * inv + Color.green(b) * t).roundToInt(),
            (Color.blue(a) * inv + Color.blue(b) * t).roundToInt(),
        )
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
