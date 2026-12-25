package app.olauncher.helper

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import app.olauncher.MainActivity
import app.olauncher.R

/**
 * Self-contained alert & looping alarm controller for [app.olauncher.ui.widget.GlassTimerWidgetView].
 * Plays a real continuous looping alarm on the ALARM audio stream with vibration until the user:
 *  - presses a hardware Volume button (detected via [ContentObserver] and MainActivity key handler),
 *  - taps Dismiss on the notification, or
 *  - taps Reset / Stop inside the widget (with a 2-minute safety auto-stop).
 */
class TimerAlertReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val widgetId = intent.getIntExtra(EXTRA_WIDGET_ID, -1)
        val appCtx = context.applicationContext

        if (intent.action == ACTION_DISMISS) {
            stopAlarm(appCtx, widgetId)
            return
        }

        // Clear persisted running state so the widget returns to IDLE cleanly
        if (widgetId != -1) {
            val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            sp.edit()
                .putString("state_$widgetId", "IDLE")
                .putLong("total_$widgetId", 0L)
                .putLong("rem_$widgetId", 0L)
                .putLong("endWall_$widgetId", 0L)
                .apply()
        }

        val minutesLabel = intent.getIntExtra(EXTRA_MINUTES, 0)
        startLoopingAlarm(appCtx, widgetId, minutesLabel)
    }

    companion object {
        const val PREFS_NAME = "app.olauncher.timer"
        private const val CHANNEL_ID = "olauncher_glass_timer_v2"
        private const val ACTION_FIRE = "app.olauncher.action.TIMER_FIRE"
        private const val ACTION_DISMISS = "app.olauncher.action.TIMER_DISMISS"
        private const val EXTRA_WIDGET_ID = "widget_id"
        private const val EXTRA_MINUTES = "minutes"
        private const val MAX_RING_DURATION_MS = 120_000L

        private val mainHandler = Handler(Looper.getMainLooper())
        private var mediaPlayer: MediaPlayer? = null
        private var vibrator: Vibrator? = null
        private var wakeLock: PowerManager.WakeLock? = null
        private var volumeObserver: ContentObserver? = null
        private var initialAlarmVolume: Int = -1
        private var initialMusicVolume: Int = -1
        private var activeNotificationId: Int = -1
        private var autoStopRunnable: Runnable? = null

        @Volatile
        var isAlarmRinging: Boolean = false
            private set

        private fun notificationIdFor(widgetId: Int): Int = 40000 + kotlin.math.abs(widgetId)

        private fun pendingIntentFor(context: Context, widgetId: Int, minutes: Int): PendingIntent {
            val intent = Intent(context, TimerAlertReceiver::class.java).apply {
                action = ACTION_FIRE
                putExtra(EXTRA_WIDGET_ID, widgetId)
                putExtra(EXTRA_MINUTES, minutes)
            }
            return PendingIntent.getBroadcast(
                context,
                notificationIdFor(widgetId),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun schedule(context: Context, widgetId: Int, triggerAtWallMillis: Long, minutes: Int) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = pendingIntentFor(context, widgetId, minutes)
            val showIntent = PendingIntent.getActivity(
                context,
                notificationIdFor(widgetId) + 2000,
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            try {
                // setAlarmClock() is exempt from Doze, battery saver, and OEM app freezing (Vivo/Samsung/etc.)
                val info = AlarmManager.AlarmClockInfo(triggerAtWallMillis, showIntent)
                am.setAlarmClock(info, pi)
            } catch (_: SecurityException) {
                try {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtWallMillis, pi)
                } catch (_: SecurityException) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtWallMillis, pi)
                }
            }
        }

        fun cancel(context: Context, widgetId: Int) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = pendingIntentFor(context, widgetId, 0)
            am.cancel(pi)
            stopAlarm(context.applicationContext, widgetId)
        }

        fun startLoopingAlarm(context: Context, widgetId: Int, minutesLabel: Int) {
            stopAlarm(context, widgetId)
            isAlarmRinging = true
            activeNotificationId = notificationIdFor(widgetId)

            // 1. Short wake lock so Doze doesn't interrupt looping alarm
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "olauncher:timer_alarm").apply {
                    acquire(MAX_RING_DURATION_MS + 5_000L)
                }
            } catch (_: Exception) {
            }

            // 2. Looping alarm sound on USAGE_ALARM stream (works even on Silent/Vibrate)
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                if (uri != null) {
                    val audioAttrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    mediaPlayer = MediaPlayer().apply {
                        setAudioAttributes(audioAttrs)
                        setDataSource(context, uri)
                        isLooping = true
                        prepare()
                        start()
                    }
                }
            } catch (_: Exception) {
            }

            // 3. Looping alarm vibration pattern
            try {
                vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                    vm.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                }
                val pattern = longArrayOf(0, 500, 300, 500, 600)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(pattern, 0)
                }
            } catch (_: Exception) {
            }

            // 4. Listen for hardware volume button press to mute/stop automatically
            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                initialAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
                initialMusicVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val observer = object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        if (!isAlarmRinging) return
                        val newAlarm = am.getStreamVolume(AudioManager.STREAM_ALARM)
                        val newMusic = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                        if (newAlarm != initialAlarmVolume || newMusic != initialMusicVolume) {
                            stopAlarm(context, widgetId)
                        }
                    }
                }
                volumeObserver = observer
                context.contentResolver.registerContentObserver(
                    Settings.System.CONTENT_URI,
                    true,
                    observer
                )
            } catch (_: Exception) {
            }

            // 5. High-priority notification with Dismiss button (silent channel since MediaPlayer loops)
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                ensureSilentChannel(context, nm)
                val openIntent = PendingIntent.getActivity(
                    context,
                    activeNotificationId,
                    Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val dismissIntent = PendingIntent.getBroadcast(
                    context,
                    activeNotificationId + 1000,
                    Intent(context, TimerAlertReceiver::class.java).apply {
                        action = ACTION_DISMISS
                        putExtra(EXTRA_WIDGET_ID, widgetId)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val bodyText = if (minutesLabel > 0) "${minutesLabel}m timer finished — press volume or Dismiss" else "Timer finished"
                val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("Timer finished")
                    .setContentText(bodyText)
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setOngoing(true)
                    .setAutoCancel(true)
                    .setContentIntent(openIntent)
                    .setDeleteIntent(dismissIntent)
                    .addAction(0, "Dismiss", dismissIntent)
                    .build()
                nm.notify(activeNotificationId, notification)
            } catch (_: Exception) {
            }

            // 6. Safety auto-stop after 2 minutes
            val autoStop = Runnable { stopAlarm(context, widgetId) }
            autoStopRunnable = autoStop
            mainHandler.postDelayed(autoStop, MAX_RING_DURATION_MS)
        }

        fun stopAlarm(context: Context, widgetId: Int = -1) {
            isAlarmRinging = false
            autoStopRunnable?.let { mainHandler.removeCallbacks(it) }
            autoStopRunnable = null

            volumeObserver?.let {
                try {
                    context.contentResolver.unregisterContentObserver(it)
                } catch (_: Exception) {
                }
            }
            volumeObserver = null

            try {
                mediaPlayer?.let {
                    if (it.isPlaying) it.stop()
                    it.release()
                }
            } catch (_: Exception) {
            }
            mediaPlayer = null

            try {
                vibrator?.cancel()
            } catch (_: Exception) {
            }
            vibrator = null

            try {
                wakeLock?.let { if (it.isHeld) it.release() }
            } catch (_: Exception) {
            }
            wakeLock = null

            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (activeNotificationId != -1) {
                    nm.cancel(activeNotificationId)
                    activeNotificationId = -1
                }
                if (widgetId != -1) {
                    nm.cancel(notificationIdFor(widgetId))
                }
            } catch (_: Exception) {
            }
        }

        private fun ensureSilentChannel(context: Context, nm: NotificationManager) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Quick Timer",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Displays Dismiss controls while a Quick Timer alarm is ringing"
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }
}
