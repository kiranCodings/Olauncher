package app.olauncher.helper

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import app.olauncher.data.Prefs
import java.lang.ref.WeakReference

/**
 * Locks the screen without Accessibility or Device Admin by briefly lowering
 * [Settings.System.SCREEN_OFF_TIMEOUT] while covering the screen with a black overlay.
 * Because Android performs a normal screen timeout, biometric unlock (fingerprint/face)
 * stays enabled and banking/payment apps are never flagged.
 */
object TimeoutLockHelper {

    private const val PREF_SAVED_TIMEOUT = "timeout_lock_saved_timeout"
    private const val PREF_RESTORE_PENDING = "timeout_lock_restore_pending"
    private const val SHORT_TIMEOUT_MS = 1000
    private const val SAFETY_RESTORE_DELAY_MS = 20_000L
    private const val FADE_IN_DURATION_MS = 550L
    private const val FADE_OUT_DURATION_MS = 180L

    private val handler = Handler(Looper.getMainLooper())
    private var overlayView: View? = null
    private var screenOffReceiver: BroadcastReceiver? = null
    private var safetyRunnable: Runnable? = null
    private var activeActivityRef: WeakReference<Activity>? = null
    private var savedBrightness: Float = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private var hasSavedBrightness = false
    private var appContext: Context? = null

    fun canWriteSettings(context: Context): Boolean {
        return Settings.System.canWrite(context)
    }

    fun openWriteSettingsScreen(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Triggers the timeout lock on [activity]. Shows an immediate black overlay that
     * can be tapped to cancel and restore the original timeout before the screen sleeps.
     */
    fun lock(activity: Activity): Boolean {
        val ctx = activity.applicationContext
        if (!canWriteSettings(ctx)) return false
        appContext = ctx

        val prefs = ctx.getSharedPreferences("app.olauncher", Context.MODE_PRIVATE)
        val currentTimeout = try {
            Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT)
        } catch (_: Exception) {
            30_000
        }

        // Only save when not already lowered by us (avoids clobbering the real value).
        if (!prefs.getBoolean(PREF_RESTORE_PENDING, false) && currentTimeout > SHORT_TIMEOUT_MS) {
            prefs.edit()
                .putInt(PREF_SAVED_TIMEOUT, currentTimeout)
                .putBoolean(PREF_RESTORE_PENDING, true)
                .apply()
        }

        try {
            Settings.System.putInt(
                ctx.contentResolver,
                Settings.System.SCREEN_OFF_TIMEOUT,
                SHORT_TIMEOUT_MS
            )
        } catch (_: Exception) {
            prefs.edit().putBoolean(PREF_RESTORE_PENDING, false).apply()
            return false
        }

        showOverlayAndListen(activity, ctx)
        return true
    }

    /** Restores the user's original screen-off timeout if a previous lock was interrupted. */
    fun restoreIfPending(context: Context) {
        val ctx = context.applicationContext
        val prefs = ctx.getSharedPreferences("app.olauncher", Context.MODE_PRIVATE)
        if (!prefs.getBoolean(PREF_RESTORE_PENDING, false)) return

        val savedTimeout = prefs.getInt(PREF_SAVED_TIMEOUT, 30_000).coerceAtLeast(10_000)
        if (canWriteSettings(ctx)) {
            try {
                Settings.System.putInt(
                    ctx.contentResolver,
                    Settings.System.SCREEN_OFF_TIMEOUT,
                    savedTimeout
                )
            } catch (_: Exception) {
            }
        }
        prefs.edit().putBoolean(PREF_RESTORE_PENDING, false).apply()
        cleanupOverlayAndReceiver(ctx)
    }

    private fun showOverlayAndListen(activity: Activity, ctx: Context) {
        cleanupOverlayAndReceiver(ctx)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    restoreIfPending(ctx)
                }
            }
        }
        screenOffReceiver = receiver
        try {
            ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        } catch (_: Exception) {
        }

        val safety = Runnable { restoreIfPending(ctx) }
        safetyRunnable = safety
        handler.postDelayed(safety, SAFETY_RESTORE_DELAY_MS)

        val window = activity.window ?: return
        val decor = window.decorView as? ViewGroup ?: return
        activeActivityRef = WeakReference(activity)

        // Save current window brightness and dim gently to blend with the fade to black
        if (!hasSavedBrightness) {
            savedBrightness = window.attributes.screenBrightness
            hasSavedBrightness = true
        }
        window.attributes = window.attributes.apply {
            screenBrightness = 0.01f
        }

        hideSystemBars(activity)

        val blackOverlay = View(activity).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            elevation = 1000f
            isClickable = true
            isFocusable = true
            setOnClickListener {
                // Tap before screen sleeps cancels the lock and restores original timeout
                animateOutAndRestore(ctx)
            }
        }
        overlayView = blackOverlay
        decor.addView(
            blackOverlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        blackOverlay.animate()
            .alpha(1f)
            .setDuration(FADE_IN_DURATION_MS)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()
    }

    private fun animateOutAndRestore(ctx: Context) {
        val view = overlayView
        if (view == null) {
            restoreIfPending(ctx)
            return
        }
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .setDuration(FADE_OUT_DURATION_MS)
            .withEndAction { restoreIfPending(ctx) }
            .start()
    }

    private fun hideSystemBars(activity: Activity) {
        val window = activity.window ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        }
    }

    private fun restoreSystemBars(activity: Activity) {
        val window = activity.window ?: return
        val showStatusBar = Prefs(activity).showStatusBar
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.show(WindowInsets.Type.navigationBars())
                if (showStatusBar) {
                    controller.show(WindowInsets.Type.statusBars())
                } else {
                    controller.hide(WindowInsets.Type.statusBars())
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (showStatusBar) {
                View.SYSTEM_UI_FLAG_VISIBLE
            } else {
                View.SYSTEM_UI_FLAG_IMMERSIVE or View.SYSTEM_UI_FLAG_FULLSCREEN
            }
        }
    }

    private fun cleanupOverlayAndReceiver(ctx: Context) {
        safetyRunnable?.let { handler.removeCallbacks(it) }
        safetyRunnable = null

        screenOffReceiver?.let {
            try {
                ctx.unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        screenOffReceiver = null

        activeActivityRef?.get()?.let { activity ->
            if (!activity.isFinishing && !activity.isDestroyed) {
                if (hasSavedBrightness) {
                    activity.window?.let { win ->
                        win.attributes = win.attributes.apply {
                            screenBrightness = savedBrightness
                        }
                    }
                }
                restoreSystemBars(activity)
            }
        }
        activeActivityRef = null
        hasSavedBrightness = false

        overlayView?.let { view ->
            view.animate().cancel()
            (view.parent as? ViewGroup)?.removeView(view)
        }
        overlayView = null
        appContext = null
    }
}
