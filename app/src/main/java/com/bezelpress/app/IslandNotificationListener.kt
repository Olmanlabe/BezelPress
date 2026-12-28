package com.bezelpress.app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class IslandNotificationListener : NotificationListenerService() {

    companion object {
        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, IslandNotificationListener::class.java).flattenToString()
            return flat.split(":").any { it.equals(target, ignoreCase = true) }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            activeNotifications?.forEach { processNotification(it, isInitialSync = true) }
        } catch (_: Exception) {
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        processNotification(sbn, isInitialSync = false)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        IslandEventBus.removePersistent(sbn.key)
    }

    private fun processNotification(sbn: StatusBarNotification, isInitialSync: Boolean) {
        if (sbn.packageName == packageName) return
        val cfg = BezelPrefs.loadIsland(this)
        if (!cfg.enabled) return

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return

        // Ignore group summary shells
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        // 1. Check Media Session (Spotify, YouTube Music, Samsung Music, etc.)
        val token: MediaSession.Token? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        }

        if (token != null) {
            if (!cfg.showMedia) {
                IslandEventBus.removePersistent(sbn.key)
                return
            }
            try {
                val controller = MediaController(this, token)
                val meta = controller.metadata
                val playback = controller.playbackState
                val isPlaying = playback?.state == PlaybackState.STATE_PLAYING

                val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                    ?: getAppName(sbn.packageName)

                val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                    ?: ""

                val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: extractLargeIcon(notification)
                    ?: getAppIconBitmap(sbn.packageName)

                val accent = if (notification.color != 0) notification.color else Color.parseColor("#3B82F6")

                IslandEventBus.upsertPersistent(
                    IslandActivity.Media(
                        id = sbn.key,
                        title = title,
                        artist = artist,
                        art = art,
                        isPlaying = isPlaying,
                        accentColor = accent,
                        controller = controller,
                        contentIntent = notification.contentIntent
                    )
                )
            } catch (_: Exception) {
            }
            return
        }

        // 2. Ongoing live activities (Timers, Voice Recorder, Active Calls, Navigation)
        val isLiveCategory = notification.category in setOf(
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_ALARM,
            Notification.CATEGORY_STOPWATCH,
            Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_PROGRESS
        ) || extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)

        if (sbn.isOngoing && isLiveCategory) {
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            if (title.isNotEmpty() || text.isNotEmpty()) {
                val accent = if (notification.color != 0) notification.color else Color.parseColor("#3B82F6")
                IslandEventBus.upsertPersistent(
                    IslandActivity.Ongoing(
                        id = sbn.key,
                        appName = getAppName(sbn.packageName),
                        title = title.ifEmpty { getAppName(sbn.packageName) },
                        subtitle = text,
                        icon = extractLargeIcon(notification) ?: getAppIconBitmap(sbn.packageName),
                        accentColor = accent,
                        contentIntent = notification.contentIntent
                    )
                )
            }
            return
        }

        // 3. Transient incoming notifications (WhatsApp, Telegram, Instagram, SMS, etc.)
        if (!isInitialSync && !sbn.isOngoing && cfg.showNotifications) {
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            if (title.isEmpty() && text.isEmpty()) return

            val accent = if (notification.color != 0) notification.color else Color.parseColor("#3B82F6")
            IslandEventBus.postTransient(
                IslandActivity.Alert(
                    id = sbn.key,
                    appName = getAppName(sbn.packageName),
                    title = title.ifEmpty { getAppName(sbn.packageName) },
                    message = text,
                    icon = extractLargeIcon(notification) ?: getAppIconBitmap(sbn.packageName),
                    accentColor = accent,
                    contentIntent = notification.contentIntent
                ),
                durationMs = 4200L
            )
        }
    }

    private fun extractLargeIcon(notification: Notification): Bitmap? {
        return try {
            val icon = notification.getLargeIcon() ?: return null
            val drawable = icon.loadDrawable(this) ?: return null
            drawableToBitmap(drawable, 96)
        } catch (_: Exception) {
            null
        }
    }

    private fun getAppName(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    private fun getAppIconBitmap(pkg: String): Bitmap? {
        return try {
            val d = packageManager.getApplicationIcon(pkg)
            drawableToBitmap(d, 96)
        } catch (_: Exception) {
            null
        }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bmp
    }
}
