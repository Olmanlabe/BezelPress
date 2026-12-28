package com.bezelpress.app

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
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
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class IslandNotificationListener : NotificationListenerService() {

    companion object {
        private const val PAUSED_MEDIA_AUTO_HIDE_MS = 12_000L

        private val BLOCKED_SYSTEM_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.vending",
            "com.android.shell",
            "com.android.providers.downloads",
            "com.android.providers.media",
            "com.android.providers.telephony",
            "com.android.nfc",
            "com.android.bluetooth",
            "com.android.phone",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.packageinstaller",
            "com.google.android.permissioncontroller",
            "com.samsung.android.lool",
            "com.samsung.android.app.aodservice",
            "com.samsung.android.forest",
            "com.samsung.android.mdx",
            "com.samsung.android.rubin.app",
            "com.samsung.android.smartswitchassistant",
            "com.samsung.android.scs",
            "com.samsung.android.sdm.config",
            "com.samsung.android.fmm",
            "com.samsung.android.samsungpass",
            "com.samsung.android.da.daagent",
            "com.samsung.android.game.gametools",
            "com.samsung.android.game.gos",
            "com.samsung.android.bixby.agent",
            "com.samsung.android.bixby.wakeup",
            "com.samsung.android.themestore",
            "com.samsung.android.app.tips",
            "com.sec.android.daemonapp",
            "com.sec.android.app.launcher",
            "com.sec.android.sdhms",
            "com.sec.android.app.samsungapps",
            "com.sec.android.soagent",
            "com.wssyncmldm"
        )

        private val BLOCKED_SYSTEM_CATEGORIES = setOf(
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_STATUS,
            Notification.CATEGORY_RECOMMENDATION,
            Notification.CATEGORY_PROMO,
            Notification.CATEGORY_ERROR
        )

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, IslandNotificationListener::class.java).flattenToString()
            return flat.split(":").any { it.equals(target, ignoreCase = true) }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val pausedMediaRemovers = HashMap<String, Runnable>()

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
        cancelPausedMediaTimer(sbn.key)
        IslandEventBus.removePersistent(sbn.key)
    }

    override fun onDestroy() {
        pausedMediaRemovers.values.forEach { handler.removeCallbacks(it) }
        pausedMediaRemovers.clear()
        super.onDestroy()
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
                cancelPausedMediaTimer(sbn.key)
                IslandEventBus.removePersistent(sbn.key)
                return
            }
            try {
                val controller = MediaController(this, token)
                val meta = controller.metadata
                val playback = controller.playbackState
                val isPlaying = playback?.state == PlaybackState.STATE_PLAYING

                // During initial sync, only surface actively playing media
                if (isInitialSync && !isPlaying) {
                    return
                }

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

                if (isPlaying) {
                    cancelPausedMediaTimer(sbn.key)
                } else {
                    schedulePausedMediaHide(sbn.key)
                }
            } catch (_: Exception) {
            }
            return
        }

        // 2. Ongoing live activities (Timers, Voice Recorder, Active Calls, Navigation)
        // Skip system/daemon notifications here too
        if (sbn.isOngoing) {
            if (isSystemNotification(sbn, notification, allowClockAndCall = true)) return
            val isLiveCategory = notification.category in setOf(
                Notification.CATEGORY_CALL,
                Notification.CATEGORY_ALARM,
                Notification.CATEGORY_STOPWATCH,
                Notification.CATEGORY_NAVIGATION
            ) || extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)

            if (isLiveCategory) {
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
            }
            return
        }

        // 3. Transient incoming user notifications (WhatsApp, Telegram, Instagram, SMS, etc.)
        if (!isInitialSync && cfg.showNotifications) {
            if (isSystemNotification(sbn, notification, allowClockAndCall = false)) return
            if (isLowPriorityOrSilent(sbn)) return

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

    private fun isSystemNotification(
        sbn: StatusBarNotification,
        notification: Notification,
        allowClockAndCall: Boolean
    ): Boolean {
        val pkg = sbn.packageName
        if (pkg in BLOCKED_SYSTEM_PACKAGES) return true
        if (pkg.startsWith("com.android.providers.")) return true
        if (notification.category in BLOCKED_SYSTEM_CATEGORIES) return true

        // Allow Samsung Messages, Clock, Phone, Voice Recorder, etc., but block hidden system daemons
        if (allowClockAndCall && (pkg.contains("clock") || pkg.contains("dialer") || pkg.contains("incall") || pkg.contains("voicenote"))) {
            return false
        }

        // If it's a pure preinstalled system app with no launcher icon (background system service), block it
        return try {
            val appInfo = packageManager.getApplicationInfo(pkg, 0)
            val isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSystem = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (isSystemApp && !isUpdatedSystem) {
                val hasLauncherActivity = packageManager.getLaunchIntentForPackage(pkg) != null
                !hasLauncherActivity
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun isLowPriorityOrSilent(sbn: StatusBarNotification): Boolean {
        return try {
            val ranking = Ranking()
            if (currentRanking?.getRanking(sbn.key, ranking) == true) {
                ranking.importance <= NotificationManager.IMPORTANCE_LOW
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun schedulePausedMediaHide(key: String) {
        cancelPausedMediaTimer(key)
        val r = Runnable {
            pausedMediaRemovers.remove(key)
            IslandEventBus.removePersistent(key)
        }
        pausedMediaRemovers[key] = r
        handler.postDelayed(r, PAUSED_MEDIA_AUTO_HIDE_MS)
    }

    private fun cancelPausedMediaTimer(key: String) {
        pausedMediaRemovers.remove(key)?.let { handler.removeCallbacks(it) }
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
