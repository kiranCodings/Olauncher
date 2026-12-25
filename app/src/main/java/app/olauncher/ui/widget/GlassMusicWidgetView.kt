package app.olauncher.ui.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import app.olauncher.R
import app.olauncher.helper.MediaNotificationListenerService
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.LiquidGlassView
import app.olauncher.ui.glass.isLiquidGlassEnabled
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Dynamic, universal Liquid Glass Music Player widget.
 * Tracks whichever media app is currently active (Spotify, YouTube Music, Apple Music, local players, etc.)
 * via [MediaSessionManager.getActiveSessions], renders edge-faded album artwork that dissolves
 * seamlessly into the live wallpaper refraction, extracts a subtle ambient mood tint from the cover,
 * and adapts gracefully across compact strips, medium cards, and large hero sizes.
 */
class GlassMusicWidgetView(
    context: Context,
    override val widgetId: Int,
) : LiquidGlassView(context), WidgetHostView {

    override var isEditMode: Boolean = false
    override var onWidgetLongPress: ((View) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val handler = Handler(Looper.getMainLooper())

    private var downRawX = 0f
    private var downRawY = 0f
    private var hasPerformedLongPress = false
    private var longPressRunnable: Runnable? = null

    private val sessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private var activeController: MediaController? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var isListenerRegistered = false

    private var trackTitle: String = ""
    private var trackArtist: String = ""
    private var trackAlbum: String = ""
    private var albumArt: Bitmap? = null
    private var artAccentColor: Int = Color.rgb(120, 140, 255)
    private var isPlaying: Boolean = false
    private var durationMs: Long = 0L
    private var positionMs: Long = 0L
    private var positionUpdateTimeMs: Long = 0L
    private var playbackSpeed: Float = 1f
    private var progressTickRunnable: Runnable? = null

    // Touch hit rects
    private val prevRect = RectF()
    private val playPauseRect = RectF()
    private val nextRect = RectF()
    private val allowBtnRect = RectF()
    private val openAppRect = RectF()

    // Paints
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val moodPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
    private val trackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val trackFgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconPath = Path()
    private val srcRect = Rect()
    private val dstRect = RectF()

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            updateFromController(activeController)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            updateFromController(activeController)
        }

        override fun onSessionDestroyed() {
            refreshMediaSession()
        }
    }

    init {
        cornerRadiusDp = 26f
        continuousCorners = true
        enablePressBulge = false
        sampleForegroundViews = false
        applyGlassState()
        refreshMediaSession()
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

    fun refreshMediaSession() {
        if (!MediaNotificationListenerService.hasAccess(context)) {
            detachController()
            unregisterSessionsListener()
            invalidate()
            return
        }
        registerSessionsListener()
        try {
            val cn = MediaNotificationListenerService.componentName(context)
            val controllers = sessionManager?.getActiveSessions(cn).orEmpty()
            pickBestController(controllers)
        } catch (_: SecurityException) {
            detachController()
        }
        invalidate()
    }

    private fun registerSessionsListener() {
        if (isListenerRegistered || sessionManager == null) return
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
            handler.post { pickBestController(list.orEmpty()) }
        }
        sessionsListener = listener
        try {
            sessionManager.addOnActiveSessionsChangedListener(
                listener,
                MediaNotificationListenerService.componentName(context),
                handler
            )
            isListenerRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterSessionsListener() {
        if (!isListenerRegistered || sessionManager == null) return
        sessionsListener?.let {
            try {
                sessionManager.removeOnActiveSessionsChangedListener(it)
            } catch (_: Exception) {
            }
        }
        sessionsListener = null
        isListenerRegistered = false
    }

    private fun pickBestController(controllers: List<MediaController>) {
        val playing = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        }
        val paused = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PAUSED ||
                it.playbackState?.state == PlaybackState.STATE_BUFFERING
        }
        val next = playing ?: paused ?: controllers.firstOrNull()
        if (next?.sessionToken != activeController?.sessionToken) {
            detachController()
            activeController = next
            next?.registerCallback(controllerCallback, handler)
        }
        updateFromController(activeController)
    }

    private fun detachController() {
        activeController?.let {
            try {
                it.unregisterCallback(controllerCallback)
            } catch (_: Exception) {
            }
        }
        activeController = null
        stopProgressTick()
    }

    private fun updateFromController(controller: MediaController?) {
        if (controller == null) {
            trackTitle = ""
            trackArtist = ""
            trackAlbum = ""
            albumArt = null
            isPlaying = false
            durationMs = 0L
            positionMs = 0L
            stopProgressTick()
            invalidate()
            return
        }

        val meta = controller.metadata
        trackTitle = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        trackArtist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
        trackAlbum = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L

        val newArt = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (newArt != null) {
            if (newArt !== albumArt) {
                albumArt = newArt
                artAccentColor = extractMoodColor(newArt)
            }
        } else {
            albumArt = null
        }

        val pb = controller.playbackState
        isPlaying = pb?.state == PlaybackState.STATE_PLAYING
        positionMs = pb?.position?.coerceAtLeast(0L) ?: 0L
        positionUpdateTimeMs = pb?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime()
        playbackSpeed = pb?.playbackSpeed ?: 1f

        if (isPlaying) startProgressTick() else stopProgressTick()
        invalidate()
    }

    private fun currentPositionMs(): Long {
        if (!isPlaying) return positionMs.coerceIn(0L, if (durationMs > 0) durationMs else Long.MAX_VALUE)
        val elapsed = ((SystemClock.elapsedRealtime() - positionUpdateTimeMs) * playbackSpeed).toLong().coerceAtLeast(0L)
        val est = positionMs + elapsed
        return if (durationMs > 0) est.coerceIn(0L, durationMs) else est
    }

    private fun startProgressTick() {
        stopProgressTick()
        val r = object : Runnable {
            override fun run() {
                if (!isPlaying) return
                invalidate()
                handler.postDelayed(this, 500L)
            }
        }
        progressTickRunnable = r
        handler.post(r)
    }

    private fun stopProgressTick() {
        progressTickRunnable?.let { handler.removeCallbacks(it) }
        progressTickRunnable = null
    }

    private fun extractMoodColor(bitmap: Bitmap): Int {
        return try {
            val scaled = Bitmap.createScaledBitmap(bitmap, 16, 16, true)
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0
            for (y in 2 until 14) {
                for (x in 2 until 14) {
                    val p = scaled.getPixel(x, y)
                    rSum += Color.red(p)
                    gSum += Color.green(p)
                    bSum += Color.blue(p)
                    count++
                }
            }
            if (scaled !== bitmap) scaled.recycle()
            if (count == 0) return Color.rgb(120, 140, 255)
            val hsv = FloatArray(3)
            Color.RGBToHSV((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt(), hsv)
            hsv[1] = (hsv[1] * 1.35f).coerceIn(0.35f, 0.85f)
            hsv[2] = hsv[2].coerceIn(0.55f, 0.92f)
            Color.HSVToColor(hsv)
        } catch (_: Exception) {
            Color.rgb(120, 140, 255)
        }
    }

    private fun primaryColor(): Int =
        if (context.isDarkThemeOn() || context.isLiquidGlassEnabled()) Color.WHITE else LiquidGlassTokens.TEXT_LIGHT

    private fun secondaryColor(alpha: Int = 185): Int {
        val c = primaryColor()
        return Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c))
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Reset hit targets
        prevRect.setEmpty()
        playPauseRect.setEmpty()
        nextRect.setEmpty()
        allowBtnRect.setEmpty()
        openAppRect.setEmpty()

        if (!MediaNotificationListenerService.hasAccess(context)) {
            drawPermissionPrompt(canvas, w, h)
            return
        }

        if (trackTitle.isBlank() && albumArt == null) {
            drawIdleState(canvas, w, h)
            return
        }

        // Only add a gentle ambient wash when there is no album art (keeps real cover art crisp & unblended)
        if (albumArt == null) {
            val ar = Color.red(artAccentColor)
            val ag = Color.green(artAccentColor)
            val ab = Color.blue(artAccentColor)
            moodPaint.shader = RadialGradient(
                w * 0.78f, h * 0.3f, max(w, h) * 0.85f,
                intArrayOf(Color.argb(42, ar, ag, ab), Color.argb(12, ar, ag, ab), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, moodPaint)
        }

        val hDp = h / density
        if (hDp < 155f) {
            drawCompactHorizontal(canvas, w, h)
        } else {
            drawHeroVertical(canvas, w, h)
        }
    }

    private fun drawPermissionPrompt(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        drawMusicNoteIcon(canvas, cx, cy - 28f * density, 14f * density, secondaryColor(190))

        titlePaint.textSize = 13f * density
        titlePaint.color = primaryColor()
        titlePaint.textAlign = Paint.Align.CENTER
        canvas.drawText("Allow media access", cx, cy + 2f * density, titlePaint)

        val btnW = min(w - 36f * density, 132f * density)
        val btnH = 30f * density
        allowBtnRect.set(cx - btnW / 2f, cy + 14f * density, cx + btnW / 2f, cy + 14f * density + btnH)
        btnFillPaint.color = Color.argb(215, 168, 199, 250)
        canvas.drawRoundRect(allowBtnRect, btnH / 2f, btnH / 2f, btnFillPaint)
        titlePaint.textSize = 12f * density
        titlePaint.color = Color.rgb(16, 24, 48)
        val fm = titlePaint.fontMetrics
        canvas.drawText(
            context.getString(R.string.allow_media_access),
            cx, allowBtnRect.centerY() - (fm.ascent + fm.descent) / 2f, titlePaint
        )
        titlePaint.textAlign = Paint.Align.LEFT
    }

    private fun drawIdleState(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        drawMusicNoteIcon(canvas, cx, cy - 12f * density, 16f * density, secondaryColor(140))
        subtitlePaint.textSize = 13f * density
        subtitlePaint.color = secondaryColor(165)
        subtitlePaint.textAlign = Paint.Align.CENTER
        canvas.drawText(context.getString(R.string.nothing_playing), cx, cy + 20f * density, subtitlePaint)
        subtitlePaint.textAlign = Paint.Align.LEFT
        openAppRect.set(0f, 0f, w, h)
    }

    /** Wide / compact pill layout: crisp album art on the right, gentle fade only at its inner edge. */
    private fun drawCompactHorizontal(canvas: Canvas, w: Float, h: Float) {
        // 1. Crisp album art occupying right ~48% of widget, fading ONLY at the left seam
        albumArt?.let { bmp ->
            val artLeft = w * 0.48f
            drawFadedArt(canvas, bmp, artLeft, 0f, w, h, fadeLeft = true, fadeBottom = false)
            // Subtle dark scrim only along the inner text transition edge for readability
            scrimPaint.shader = LinearGradient(
                0f, 0f, artLeft + (w - artLeft) * 0.25f, 0f,
                intArrayOf(Color.argb(115, 10, 10, 16), Color.argb(85, 10, 10, 16), Color.TRANSPARENT),
                floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, artLeft + (w - artLeft) * 0.25f, h, scrimPaint)
        }

        val padH = 16f * density
        val maxTextW = (w * 0.52f).coerceAtLeast(80f * density)

        // 2. Cleanly spaced bottom progress bar with breathing room from widget edge
        val barH = 2.5f * density
        val barY = h - 12f * density
        drawProgressBar(canvas, padH, barY, w - padH * 2f, barH, showLabels = false)

        // 3. Controls row clearly separated above progress bar (never cramped/touching edge)
        val btnSize = min(28f * density, (h * 0.24f)).coerceAtLeast(24f * density)
        val btnCy = barY - 12f * density - (btnSize * 1.12f) / 2f
        val gap = 10f * density
        drawTransportRow(canvas, padH + btnSize / 2f, btnCy, btnSize, gap, alignedLeft = true)

        // 4. Song title + artist anchored cleanly in the upper zone with clear gap above buttons
        val titleSize = (15f * density).coerceAtMost(h * 0.14f).coerceAtLeast(12.5f * density)
        titlePaint.textSize = titleSize
        titlePaint.color = primaryColor()
        titlePaint.textAlign = Paint.Align.LEFT
        val titleY = (18f * density + titleSize * 0.72f).coerceAtMost(btnCy - btnSize * 0.75f - 18f * density)
        val titleEllipsized = TextUtils.ellipsize(trackTitle.ifBlank { "Playing" }, titlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(titleEllipsized, padH, titleY, titlePaint)

        if (trackArtist.isNotBlank()) {
            subtitlePaint.textSize = 11.5f * density
            subtitlePaint.color = secondaryColor(200)
            subtitlePaint.textAlign = Paint.Align.LEFT
            val artistY = titleY + 15.5f * density
            if (artistY < btnCy - btnSize * 0.6f - 4f * density) {
                val artistEllipsized = TextUtils.ellipsize(trackArtist, subtitlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
                canvas.drawText(artistEllipsized, padH, artistY, subtitlePaint)
            }
        }

        openAppRect.set(0f, 0f, w, h)
    }

    /** Medium / Square / Large hero layout: vivid album art on top, gentle fade ONLY at its bottom edge. */
    private fun drawHeroVertical(canvas: Canvas, w: Float, h: Float) {
        val padH = 16f * density
        val textW = (w - padH * 2f).coerceAtLeast(60f * density)

        val btnSize = min(38f * density, (w - 44f * density) / 3.8f).coerceAtLeast(30f * density)
        val btnCy = h - 18f * density - btnSize / 2f
        val barY = btnCy - btnSize / 2f - 20f * density
        val artistY = barY - 14f * density
        val titleY = artistY - 21f * density

        // 1. Vivid album art on top; fades gently ONLY at the very bottom seam into the controls area
        albumArt?.let { bmp ->
            val artBottom = (titleY + 6f * density).coerceIn(h * 0.45f, h * 0.72f)
            drawFadedArt(canvas, bmp, 0f, 0f, w, artBottom, fadeLeft = false, fadeBottom = true)
            // Soft dark glass backing ONLY behind the bottom controls zone so text/icons stay crisp
            scrimPaint.shader = LinearGradient(
                0f, artBottom - 32f * density, 0f, h,
                intArrayOf(Color.TRANSPARENT, Color.argb(135, 10, 10, 16), Color.argb(175, 10, 10, 16)),
                floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, artBottom - 32f * density, w, h, scrimPaint)
        } ?: run {
            drawMusicNoteIcon(canvas, w / 2f, h * 0.30f, 22f * density, secondaryColor(125))
        }

        // 2. Progress bar + timestamps
        drawProgressBar(canvas, padH, barY, textW, 3f * density, showLabels = true)

        // 3. Track title + artist + album right above progress bar
        if (trackArtist.isNotBlank()) {
            subtitlePaint.textSize = 12.5f * density
            subtitlePaint.color = secondaryColor(210)
            subtitlePaint.textAlign = Paint.Align.LEFT
            val line = if (trackAlbum.isNotBlank() && h / density > 220f) "$trackArtist • $trackAlbum" else trackArtist
            val artistEllipsized = TextUtils.ellipsize(line, subtitlePaint, textW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(artistEllipsized, padH, artistY, subtitlePaint)
        }

        titlePaint.textSize = if (h / density > 210f) 18f * density else 16f * density
        titlePaint.color = primaryColor()
        titlePaint.textAlign = Paint.Align.LEFT
        val titleEllipsized = TextUtils.ellipsize(trackTitle.ifBlank { "Playing" }, titlePaint, textW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(titleEllipsized, padH, titleY, titlePaint)

        // 4. Centered frosted transport buttons (Prev / Play-Pause / Next)
        drawTransportRow(canvas, w / 2f, btnCy, btnSize, 16f * density, alignedLeft = false)
        openAppRect.set(0f, 0f, w, h)
    }

    private fun drawFadedArt(
        canvas: Canvas,
        bmp: Bitmap,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        fadeLeft: Boolean,
        fadeBottom: Boolean,
    ) {
        val targetW = (right - left).coerceAtLeast(1f)
        val targetH = (bottom - top).coerceAtLeast(1f)
        val layerSave = canvas.saveLayer(left, top, right, bottom, null)

        // Center-crop source bitmap
        val bmpRatio = bmp.width.toFloat() / bmp.height.toFloat().coerceAtLeast(1f)
        val dstRatio = targetW / targetH
        if (bmpRatio > dstRatio) {
            val cropW = (bmp.height * dstRatio).toInt()
            val xOff = (bmp.width - cropW) / 2
            srcRect.set(xOff, 0, xOff + cropW, bmp.height)
        } else {
            val cropH = (bmp.width / dstRatio).toInt()
            val yOff = (bmp.height - cropH) / 2
            srcRect.set(0, yOff, bmp.width, yOff + cropH)
        }
        dstRect.set(left, top, right, bottom)
        artPaint.alpha = 255
        canvas.drawBitmap(bmp, srcRect, dstRect, artPaint)

        // Keep album art crisp & unblended; apply a soft fade ONLY along the inner/bottom edge
        maskPaint.shader = if (fadeLeft) {
            LinearGradient(
                left, top, right, top,
                intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK),
                floatArrayOf(0f, 0.28f, 1f),
                Shader.TileMode.CLAMP
            )
        } else if (fadeBottom) {
            LinearGradient(
                left, top, left, bottom,
                intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        } else null
        if (maskPaint.shader != null) {
            canvas.drawRect(left, top, right, bottom, maskPaint)
        }
        canvas.restoreToCount(layerSave)
    }

    private fun drawProgressBar(
        canvas: Canvas,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        showLabels: Boolean,
    ) {
        val pos = currentPositionMs()
        val frac = if (durationMs > 0L) (pos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
        trackBgPaint.color = Color.argb(55, 255, 255, 255)
        canvas.drawRoundRect(x, y, x + width, y + height, height / 2f, height / 2f, trackBgPaint)

        if (frac > 0f) {
            trackFgPaint.color = Color.argb(235, 255, 255, 255)
            canvas.drawRoundRect(x, y, x + width * frac, y + height, height / 2f, height / 2f, trackFgPaint)
        }
        if (showLabels && durationMs > 0L) {
            timePaint.textSize = 9.5f * density
            timePaint.color = secondaryColor(175)
            timePaint.textAlign = Paint.Align.LEFT
            canvas.drawText(formatDuration(pos), x, y + height + 10f * density, timePaint)
            timePaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(formatDuration(durationMs), x + width, y + height + 10f * density, timePaint)
        }
    }

    private fun drawTransportRow(
        canvas: Canvas,
        anchorCx: Float,
        cy: Float,
        size: Float,
        gap: Float,
        alignedLeft: Boolean,
    ) {
        val r = size / 2f
        val playSize = size * 1.12f
        val playR = playSize / 2f

        val prevCx: Float
        val playCx: Float
        val nextCx: Float
        if (alignedLeft) {
            prevCx = anchorCx
            playCx = prevCx + r + gap + playR
            nextCx = playCx + playR + gap + r
        } else {
            playCx = anchorCx
            prevCx = playCx - playR - gap - r
            nextCx = playCx + playR + gap + r
        }

        prevRect.set(prevCx - r, cy - r, prevCx + r, cy + r)
        playPauseRect.set(playCx - playR, cy - playR, playCx + playR, cy + playR)
        nextRect.set(nextCx - r, cy - r, nextCx + r, cy + r)

        // Subtle frosted Prev & Next circles
        btnFillPaint.color = Color.argb(42, 255, 255, 255)
        btnBorderPaint.color = Color.argb(72, 255, 255, 255)
        canvas.drawCircle(prevCx, cy, r, btnFillPaint)
        canvas.drawCircle(prevCx, cy, r, btnBorderPaint)
        canvas.drawCircle(nextCx, cy, r, btnFillPaint)
        canvas.drawCircle(nextCx, cy, r, btnBorderPaint)

        // Highlighted Play / Pause circle tinted softly with album mood color
        btnFillPaint.color = Color.argb(190, Color.red(artAccentColor), Color.green(artAccentColor), Color.blue(artAccentColor))
        btnBorderPaint.color = Color.argb(115, 255, 255, 255)
        canvas.drawCircle(playCx, cy, playR, btnFillPaint)
        canvas.drawCircle(playCx, cy, playR, btnBorderPaint)

        drawSkipIcon(canvas, prevCx, cy, r * 0.44f, isNext = false, Color.WHITE)
        drawSkipIcon(canvas, nextCx, cy, r * 0.44f, isNext = true, Color.WHITE)
        if (isPlaying) {
            drawPauseIcon(canvas, playCx, cy, playR * 0.40f, Color.WHITE)
        } else {
            drawPlayIcon(canvas, playCx + 1.2f * density, cy, playR * 0.42f, Color.WHITE)
        }
    }

    private fun drawPlayIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        iconPaint.style = Paint.Style.FILL
        iconPaint.color = color
        iconPath.reset()
        iconPath.moveTo(cx - r * 0.65f, cy - r * 0.85f)
        iconPath.lineTo(cx + r * 0.85f, cy)
        iconPath.lineTo(cx - r * 0.65f, cy + r * 0.85f)
        iconPath.close()
        canvas.drawPath(iconPath, iconPaint)
    }

    private fun drawPauseIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        iconPaint.style = Paint.Style.FILL
        iconPaint.color = color
        val barW = r * 0.46f
        val barH = r * 1.5f
        val gap = r * 0.36f
        canvas.drawRoundRect(cx - gap / 2f - barW, cy - barH / 2f, cx - gap / 2f, cy + barH / 2f, barW * 0.4f, barW * 0.4f, iconPaint)
        canvas.drawRoundRect(cx + gap / 2f, cy - barH / 2f, cx + gap / 2f + barW, cy + barH / 2f, barW * 0.4f, barW * 0.4f, iconPaint)
    }

    private fun drawSkipIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, isNext: Boolean, color: Int) {
        iconPaint.style = Paint.Style.FILL
        iconPaint.color = color
        val barW = r * 0.28f
        iconPath.reset()
        if (isNext) {
            iconPath.moveTo(cx - r * 0.72f, cy - r * 0.72f)
            iconPath.lineTo(cx + r * 0.35f, cy)
            iconPath.lineTo(cx - r * 0.72f, cy + r * 0.72f)
            iconPath.close()
            canvas.drawPath(iconPath, iconPaint)
            canvas.drawRoundRect(cx + r * 0.40f, cy - r * 0.72f, cx + r * 0.40f + barW, cy + r * 0.72f, barW / 2f, barW / 2f, iconPaint)
        } else {
            iconPath.moveTo(cx + r * 0.72f, cy - r * 0.72f)
            iconPath.lineTo(cx - r * 0.35f, cy)
            iconPath.lineTo(cx + r * 0.72f, cy + r * 0.72f)
            iconPath.close()
            canvas.drawPath(iconPath, iconPaint)
            canvas.drawRoundRect(cx - r * 0.40f - barW, cy - r * 0.72f, cx - r * 0.40f, cy + r * 0.72f, barW / 2f, barW / 2f, iconPaint)
        }
    }

    private fun drawMusicNoteIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        iconPaint.style = Paint.Style.STROKE
        iconPaint.strokeWidth = 2.0f * density
        iconPaint.color = color
        canvas.drawLine(cx - r * 0.25f, cy + r * 0.4f, cx - r * 0.25f, cy - r * 0.7f, iconPaint)
        canvas.drawLine(cx - r * 0.25f, cy - r * 0.7f, cx + r * 0.65f, cy - r * 0.9f, iconPaint)
        canvas.drawLine(cx + r * 0.65f, cy - r * 0.9f, cx + r * 0.65f, cy + r * 0.2f, iconPaint)
        iconPaint.style = Paint.Style.FILL
        canvas.drawCircle(cx - r * 0.50f, cy + r * 0.45f, r * 0.28f, iconPaint)
        canvas.drawCircle(cx + r * 0.40f, cy + r * 0.25f, r * 0.28f, iconPaint)
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.getDefault(), "%d:%02d", totalSec / 60L, totalSec % 60L)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isEditMode) return super.dispatchTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                hasPerformedLongPress = false
                downRawX = ev.rawX
                downRawY = ev.rawY
                cancelLongPressCheck()
                val runnable = Runnable {
                    if (!isAttachedToWindow || !isShown || !hasWindowFocus()) return@Runnable
                    hasPerformedLongPress = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onWidgetLongPress?.invoke(this)
                }
                longPressRunnable = runnable
                handler.postDelayed(runnable, longPressTimeout)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(ev.rawX - downRawX) > touchSlop || abs(ev.rawY - downRawY) > touchSlop) {
                    cancelLongPressCheck()
                    return false
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                cancelLongPressCheck()
                if (hasPerformedLongPress) {
                    hasPerformedLongPress = false
                    return true
                }
                handleTap(ev.x, ev.y)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_CANCEL -> {
                cancelLongPressCheck()
                hasPerformedLongPress = false
                return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun handleTap(x: Float, y: Float) {
        if (allowBtnRect.contains(x, y)) {
            try {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
            }
            return
        }
        val controls = activeController?.transportControls
        when {
            playPauseRect.contains(x, y) -> {
                if (isPlaying) controls?.pause() else controls?.play()
            }
            prevRect.contains(x, y) -> controls?.skipToPrevious()
            nextRect.contains(x, y) -> controls?.skipToNext()
            openAppRect.contains(x, y) -> openActiveApp()
        }
    }

    private fun openActiveApp() {
        val controller = activeController ?: return
        try {
            val pi = controller.sessionActivity
            if (pi != null) {
                pi.send()
                return
            }
            val pkg = controller.packageName
            context.packageManager.getLaunchIntentForPackage(pkg)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(it)
            }
        } catch (_: Exception) {
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    override fun cancelLongPress() {
        cancelLongPressCheck()
        super.cancelLongPress()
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
        stopProgressTick()
        detachController()
        unregisterSessionsListener()
    }
}
