package app.olauncher.ui.glass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.min

/**
 * Native Android View implementation of Liquid Glass Liquid Glass surface:
 * - Samples the live system wallpaper via [WallpaperBackdropProvider] (aligned pixel-for-pixel
 *   by screen coordinates) PLUS the host Activity's view tree (widgets, clock, text) at 0.33x.
 * - Android 13+ (API 33+): vibrancy ColorMatrix -> size-adaptive RenderEffect blur ->
 *   AGSL RoundedRectRefractionWithDispersion lens -> adaptive translucent tint ->
 *   subtle inner glass sheen -> AGSL AmbientHighlight specular rim (BlendMode.PLUS).
 * - Android 12/12L (API 31-32): live 0.33x RenderEffect blur + vibrancy + directional rim.
 * - API < 31 / e-ink / reduce animations: frosted fallback.
 */
open class LiquidGlassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var glassEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                clipToOutline = value
                invalidateOutline()
                invalidateEffects()
            }
        }

    var cornerRadiusDp: Float = LiquidGlassTokens.MENU_RADIUS_DP
        set(value) {
            if (field != value) {
                field = value
                invalidateOutline()
                invalidateEffects()
            }
        }

    var enableLens: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidateEffects()
            }
        }

    var enablePressBulge: Boolean = false
        set(value) {
            field = value
            if (!value) pressProgress = 0f
        }

    /** If true, also samples [backdropSourceRef] views on top of the wallpaper. */
    var sampleForegroundViews: Boolean = true

    /** Optional tint override; null uses Liquid Glass adaptive size-aware translucent tint. */
    var customTintColor: Int? = null
        set(value) {
            field = value
            invalidate()
        }

    private var backdropSourceRef: WeakReference<View>? = null

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val rimRect = RectF()

    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val wpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private var backdropNode: RenderNode? = null
    private var lensShader: RuntimeShader? = null
    private var highlightShader: RuntimeShader? = null
    private var lastEffectWidth = 0
    private var lastEffectHeight = 0
    private var lastEffectPad = -1
    private var lastEffectPress = -1f
    private var pressProgress = 0f

    init {
        setWillNotDraw(false)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width > 0 && view.height > 0) {
                    outline.setRoundRect(0, 0, view.width, view.height, effectiveRadiusPx())
                }
            }
        }
        clipToOutline = glassEnabled
        clipChildren = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            backdropNode = RenderNode("LiquidGlassBackdrop")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                lensShader = RuntimeShader(LiquidGlassShaders.REFRACTION_WITH_DISPERSION)
                highlightShader = RuntimeShader(LiquidGlassShaders.DEFAULT_HIGHLIGHT)
            }
        }
    }

    fun setBackdropSource(view: View?) {
        backdropSourceRef = view?.let { WeakReference(it) }
        invalidate()
    }

    private fun invalidateEffects() {
        lastEffectWidth = 0
        lastEffectHeight = 0
        invalidate()
    }

    private fun isLiveGlassSupported(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return !context.isEinkDisplay() && !context.isSystemAnimationsDisabled()
    }

    private fun effectiveRadiusPx(): Float {
        val maxR = min(width, height) / 2f
        return (cornerRadiusDp * density).coerceAtMost(maxR).coerceAtLeast(0f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        invalidateOutline()

        // Smooth GPU anti-aliased specular rim inset strictly inside the outline (no jagged clipPath)
        val rimWidthPx = (LiquidGlassTokens.RIM_WIDTH_DP * density).coerceAtLeast(1f)
        val half = rimWidthPx / 2f
        rimRect.set(half, half, w - half, h - half)
        rimPaint.strokeWidth = rimWidthPx
        edgePaint.strokeWidth = (1f * density).coerceAtLeast(1f)
        invalidateEffects()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (!glassEnabled || w <= 0 || h <= 0) {
            super.dispatchDraw(canvas)
            return
        }

        val r = effectiveRadiusPx()
        val isDark = context.isDarkThemeOn()
        val minDp = min(w, h) / density

        // 1. Live 0.33x wallpaper + foreground backdrop sampling + vibrancy + blur + AGSL lens
        val sampled = if (isLiveGlassSupported() && canvas.isHardwareAccelerated) {
            drawLiveBackdrop(canvas, w, h, r, minDp)
        } else {
            false
        }

        // 2. Neutral translucent glass body tint (exact Liquid Glass ImmersiveGlass.kt — zero milky sheen)
        tintPaint.color = customTintColor ?: LiquidGlassTokens.tintForDepth(isDark, minDp)
        canvas.drawRoundRect(rect, r, r, tintPaint)

        // 3. Children draw inside the GPU-anti-aliased rounded glass surface
        super.dispatchDraw(canvas)

        // 4. Specular rim highlight (AGSL DefaultHighlight + BlendMode.PLUS on API 33+)
        drawSpecularRim(canvas, w, h, r, isDark, sampled)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun drawLiveBackdrop(
        canvas: Canvas,
        w: Int,
        h: Int,
        radiusPx: Float,
        minDp: Float,
    ): Boolean {
        if (!isAttachedToWindow || isSamplingBackdrop) return false
        val node = backdropNode ?: return false

        val k = LiquidGlassTokens.RESOLUTION_SCALE
        val depth = ((minDp - LiquidGlassTokens.THIN_DP) / (LiquidGlassTokens.LARGE_DP - LiquidGlassTokens.THIN_DP))
            .coerceIn(0f, 1f)
        val blurPx = (LiquidGlassTokens.mix(3.5f, 14f, depth) * density * k).coerceAtLeast(1f)
        val pad = ceil(blurPx).toInt()
        val scaledW = (w * k).toInt().coerceAtLeast(1)
        val scaledH = (h * k).toInt().coerceAtLeast(1)
        val nodeW = scaledW + pad * 2
        val nodeH = scaledH + pad * 2

        val myLoc = IntArray(2)
        getLocationOnScreen(myLoc)

        val wpBitmap = WallpaperBackdropProvider.getBackdropBitmap(context)
        val source = if (sampleForegroundViews) backdropSourceRef?.get() else null
        val canSampleSource = source != null && source !== this && source.isAttachedToWindow
        if (wpBitmap == null && !canSampleSource) return false

        isSamplingBackdrop = true
        try {
            node.setPosition(0, 0, nodeW, nodeH)
            val rec = node.beginRecording(nodeW, nodeH)

            // Draw real screen-aligned wallpaper with padding so blur & lens sample true neighbors
            if (wpBitmap != null && !wpBitmap.isRecycled) {
                rec.drawBitmap(wpBitmap, pad - (myLoc[0] * k), pad - (myLoc[1] * k), wpPaint)
            }

            // Composite any live foreground views (widgets, clock, apps) directly on top
            if (canSampleSource && source != null) {
                val srcLoc = IntArray(2)
                source.getLocationOnScreen(srcLoc)
                val dx = (srcLoc[0] - myLoc[0]).toFloat()
                val dy = (srcLoc[1] - myLoc[1]).toFloat()
                val fgSave = rec.save()
                rec.translate(pad.toFloat(), pad.toFloat())
                rec.scale(k, k)
                rec.translate(dx, dy)
                val wasVis = visibility
                val isInside = isDescendantOf(source)
                if (isInside) visibility = View.INVISIBLE
                try {
                    source.draw(rec)
                } finally {
                    if (isInside) visibility = wasVis
                }
                rec.restoreToCount(fgSave)
            }

            node.endRecording()

            if (w != lastEffectWidth || h != lastEffectHeight || pad != lastEffectPad || pressProgress != lastEffectPress) {
                lastEffectWidth = w
                lastEffectHeight = h
                lastEffectPad = pad
                lastEffectPress = pressProgress
                node.setRenderEffect(buildEffectChain(scaledW, scaledH, pad, blurPx, radiusPx, minDp))
            }

            val save = canvas.save()
            canvas.scale(1f / k, 1f / k)
            canvas.translate(-pad.toFloat(), -pad.toFloat())
            canvas.drawRenderNode(node)
            canvas.restoreToCount(save)
            return true
        } catch (_: Exception) {
            return false
        } finally {
            isSamplingBackdrop = false
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun buildEffectChain(
        scaledW: Int,
        scaledH: Int,
        pad: Int,
        blurPx: Float,
        radiusPx: Float,
        minDp: Float,
    ): RenderEffect {
        val k = LiquidGlassTokens.RESOLUTION_SCALE
        val depth = ((minDp - LiquidGlassTokens.THIN_DP) / (LiquidGlassTokens.LARGE_DP - LiquidGlassTokens.THIN_DP))
            .coerceIn(0f, 1f)

        // Exact Liquid Glass chain: colorControls(brightness = -0.03, saturation = 1.6) -> blur -> lens
        val vibrancy = RenderEffect.createColorFilterEffect(LiquidGlassTokens.createVibrancyFilter())
        val blurred = RenderEffect.createBlurEffect(blurPx, blurPx, vibrancy, Shader.TileMode.CLAMP)

        val shader = lensShader
        if (enableLens && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
            val bulge = 1f + 0.35f * pressProgress
            val heightDp = LiquidGlassTokens.mix(min(minDp * 0.42f, 22f), 30f, depth)
            val amountDp = heightDp * LiquidGlassTokens.mix(1.7f, 1.2f, depth) * bulge
            val rScaled = (radiusPx * k).coerceAtMost(min(scaledW, scaledH) / 2f)

            shader.setFloatUniform("size", scaledW.toFloat(), scaledH.toFloat())
            shader.setFloatUniform("offset", -pad.toFloat(), -pad.toFloat())
            shader.setFloatUniform("cornerRadii", rScaled, rScaled, rScaled, rScaled)
            shader.setFloatUniform("refractionHeight", heightDp * density * k)
            shader.setFloatUniform("refractionAmount", -(amountDp * density * k))
            shader.setFloatUniform("depthEffect", 1f)
            shader.setFloatUniform("chromaticAberration", 1f)

            return RenderEffect.createChainEffect(
                RenderEffect.createRuntimeShaderEffect(shader, "content"),
                blurred
            )
        }
        return blurred
    }

    private fun drawSpecularRim(
        canvas: Canvas,
        w: Int,
        h: Int,
        radiusPx: Float,
        isDark: Boolean,
        liveGlass: Boolean,
    ) {
        val rimShader = highlightShader
        if (liveGlass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && rimShader != null) {
            // Exact Liquid Glass HighlightStyle.Default: symmetrical 45° catch-light (white @ 0.50f, alpha 0.90f, BlendMode.PLUS)
            rimShader.setFloatUniform("size", w.toFloat(), h.toFloat())
            rimShader.setFloatUniform("cornerRadii", radiusPx, radiusPx, radiusPx, radiusPx)
            rimShader.setColorUniform("color", Color.WHITE)
            rimShader.setFloatUniform("angle", (45f * (PI / 180f)).toFloat())
            rimShader.setFloatUniform("falloff", 1f)
            rimPaint.shader = rimShader
            rimPaint.alpha = (0.5f * LiquidGlassTokens.RIM_ALPHA * 255f).toInt()
            rimPaint.blendMode = BlendMode.PLUS
            canvas.drawRoundRect(rimRect, radiusPx, radiusPx, rimPaint)
            return
        }

        edgePaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(
                if (isDark) Color.argb(115, 255, 255, 255) else Color.argb(180, 255, 255, 255),
                if (isDark) LiquidGlassTokens.GLASS_EDGE_DARK else LiquidGlassTokens.GLASS_EDGE_LIGHT,
                if (isDark) Color.argb(100, 255, 255, 255) else Color.argb(75, 0, 0, 0),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rimRect, radiusPx, radiusPx, edgePaint)
    }

    private fun isDescendantOf(ancestor: View): Boolean {
        var p = parent
        while (p is View) {
            if (p === ancestor) return true
            p = p.parent
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (enablePressBulge && glassEnabled && !context.isEinkDisplay() && !context.isSystemAnimationsDisabled()) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressProgress = 1f
                    animate().cancel()
                    animate().scaleX(0.96f).scaleY(0.96f).setDuration(90L)
                        .setInterpolator(DecelerateInterpolator()).start()
                    invalidateEffects()
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pressProgress = 0f
                    animate().cancel()
                    animate().scaleX(1f).scaleY(1f).setDuration(200L)
                        .setInterpolator(OvershootInterpolator(1.25f)).start()
                    invalidateEffects()
                }
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        @Volatile
        private var isSamplingBackdrop = false
    }
}
