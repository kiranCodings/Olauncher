package app.olauncher.helper

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService

/**
 * Minimal [NotificationListenerService] required exclusively as the component token for
 * [android.media.session.MediaSessionManager.getActiveSessions] so the Liquid Glass Music
 * Player widget can display and control any active media app dynamically.
 * It does not read, store, or modify notifications.
 */
class MediaNotificationListenerService : NotificationListenerService() {

    companion object {
        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, MediaNotificationListenerService::class.java)

        fun hasAccess(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = componentName(context).flattenToString()
            return enabled.contains(target) || enabled.contains(context.packageName)
        }
    }
}
