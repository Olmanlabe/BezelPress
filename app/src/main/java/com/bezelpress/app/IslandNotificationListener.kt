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
import android.os.SystemClock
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

        private val TIME_PATTERN = Regex("""\b\d{1,2}:\d{2}(?::\d{2})?\b""")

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
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        // 1. Media Session (Spotify, YouTube Music, Samsung Music, Apple Music, etc.)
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
            handleMediaNotification(sbn, notification, extras, token, cfg, isInitialSync)
            return
        }

        // 2. One UI 9.5 Live Activities (Clock, Maps, Voice Recorder, Health, Sports, Finance,
        //    Notes, Interpreter, Bixby, Emergency Sharing, Audio Broadcast, Modes & Routines)
        val liveKind = classifyOneUiLiveActivity(sbn, notification, extras)
        if (liveKind != null) {
            if (!isKindEnabled(liveKind, cfg)) {
                IslandEventBus.removePersistent(sbn.key)
                return
            }
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            if (title.isEmpty() && text.isEmpty()) return

            val badge = extractCompactBadge(liveKind, title, text)
            val accent = kindAccentColor(liveKind, notification.color)
            IslandEventBus.upsertPersistent(
                IslandActivity.Ongoing(
                    id = sbn.key,
                    kind = liveKind,
                    appName = getAppName(sbn.packageName),
                    title = title.ifEmpty { getAppName(sbn.packageName) },
                    subtitle = text,
                    compactBadge = badge,
                    icon = extractLargeIcon(notification) ?: getAppIconBitmap(sbn.packageName),
                    accentColor = accent,
                    contentIntent = notification.contentIntent
                )
            )
            return
        }

        // 3. Transient incoming user notifications (WhatsApp, Telegram, Instagram, SMS, etc.)
        if (!isInitialSync && !sbn.isOngoing && cfg.showNotifications) {
            if (isSystemNotification(sbn, notification)) return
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

    private fun handleMediaNotification(
        sbn: StatusBarNotification,
        notification: Notification,
        extras: android.os.Bundle,
        token: MediaSession.Token,
        cfg: IslandConfig,
        isInitialSync: Boolean
    ) {
        try {
            val controller = MediaController(this, token)
            val meta = controller.metadata
            val playback = controller.playbackState
            val isPlaying = playback?.state == PlaybackState.STATE_PLAYING

            if (isInitialSync && !isPlaying) return

            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                ?: getAppName(sbn.packageName)

            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                ?: ""

            val durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
            val positionMs = playback?.position?.coerceAtLeast(0L) ?: 0L
            val speed = playback?.playbackSpeed?.takeIf { it > 0f } ?: 1f

            val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: extractLargeIcon(notification)
                ?: getAppIconBitmap(sbn.packageName)

            val fallbackAccent = if (notification.color != 0) notification.color else Color.parseColor("#3B82F6")
            val (glowPrimary, glowSecondary) = AlbumColorExtractor.extractColors(art, fallbackAccent)
            val cachedLyrics = if (cfg.showLyrics) LyricsFetcher.getCached(title, artist).orEmpty() else emptyList()

            IslandEventBus.upsertPersistent(
                IslandActivity.Media(
                    id = sbn.key,
                    title = title,
                    artist = artist,
                    art = art,
                    isPlaying = isPlaying,
                    durationMs = durationMs,
                    positionMs = positionMs,
                    positionUpdatedAtMs = SystemClock.uptimeMillis(),
                    playbackSpeed = speed,
                    glowPrimaryColor = glowPrimary,
                    glowSecondaryColor = glowSecondary,
                    lyrics = cachedLyrics,
                    accentColor = glowPrimary,
                    controller = controller,
                    contentIntent = notification.contentIntent
                )
            )

            if (cfg.showLyrics && cachedLyrics.isEmpty()) {
                LyricsFetcher.fetchIfNeeded(title, artist) { lines ->
                    if (lines.isNotEmpty()) {
                        IslandEventBus.updateMediaLyrics(sbn.key, lines)
                    }
                }
            }

            if (isPlaying) {
                cancelPausedMediaTimer(sbn.key)
            } else {
                schedulePausedMediaHide(sbn.key)
            }
        } catch (_: Exception) {
        }
    }

    private fun classifyOneUiLiveActivity(
        sbn: StatusBarNotification,
        notification: Notification,
        extras: android.os.Bundle
    ): OngoingKind? {
        val pkg = sbn.packageName.lowercase()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.lowercase().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.lowercase().orEmpty()
        val combined = "$title $text"

        // Clock / Timer / Stopwatch / Alarm
        if (pkg.contains("clock") || notification.category == Notification.CATEGORY_ALARM ||
            notification.category == Notification.CATEGORY_STOPWATCH ||
            (sbn.isOngoing && extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) && !pkg.contains("voice"))
        ) {
            return if (sbn.isOngoing || notification.category == Notification.CATEGORY_ALARM) OngoingKind.CLOCK else null
        }

        // Voice Recorder
        if (pkg.contains("voicenote") || pkg.contains("recorder") || pkg.contains("soundrecorder")) {
            return if (sbn.isOngoing) OngoingKind.RECORDER else null
        }

        // Maps / Navigation
        if (pkg.contains("apps.maps") || pkg.contains("waze") || pkg.contains("yandex.navi") ||
            notification.category == Notification.CATEGORY_NAVIGATION
        ) {
            return if (sbn.isOngoing) OngoingKind.MAPS else null
        }

        // Samsung Health
        if (pkg.contains("shealth") || pkg.contains("samsung.android.app.health")) {
            return if (sbn.isOngoing) OngoingKind.HEALTH else null
        }

        // Samsung Notes
        if (pkg.contains("samsung.android.app.notes")) {
            return if (sbn.isOngoing) OngoingKind.NOTES else null
        }

        // Interpreter / Live Translate
        if (pkg.contains("interpreter") || pkg.contains("translate")) {
            return if (sbn.isOngoing) OngoingKind.INTERPRETER else null
        }

        // Bixby
        if (pkg.contains("bixby")) {
            return if (sbn.isOngoing) OngoingKind.BIXBY else null
        }

        // Emergency Sharing
        if (pkg.contains("emergency") || pkg.contains("sos") || pkg.contains("safetyhub")) {
            return if (sbn.isOngoing) OngoingKind.EMERGENCY else null
        }

        // Audio Broadcast / Auracast
        if (pkg.contains("auracast") || combined.contains("auracast") || combined.contains("ses yayını")) {
            return if (sbn.isOngoing) OngoingKind.BROADCAST else null
        }

        // Modes & Routines (Mevcut mod)
        if (pkg.contains("routines") || pkg.contains("app.routines") || pkg.contains("modes")) {
            return if (sbn.isOngoing) OngoingKind.MODE else null
        }

        // Google Sports & Google Finance (from Google app ongoing live cards)
        if (pkg == "com.google.android.googlequicksearchbox" && sbn.isOngoing) {
            return when {
                combined.contains("%") || combined.contains("usd") || combined.contains("eur") ||
                    combined.contains("bist") || combined.contains("finans") || combined.contains("stock") ->
                    OngoingKind.FINANCE
                else -> OngoingKind.SPORTS
            }
        }

        // Active Phone Call
        if (sbn.isOngoing && notification.category == Notification.CATEGORY_CALL) {
            return OngoingKind.GENERIC
        }

        return null
    }

    private fun isKindEnabled(kind: OngoingKind, cfg: IslandConfig): Boolean = when (kind) {
        OngoingKind.CLOCK -> cfg.showClock
        OngoingKind.MAPS -> cfg.showMaps
        OngoingKind.RECORDER -> cfg.showVoiceRecorder
        OngoingKind.HEALTH -> cfg.showHealth
        OngoingKind.SPORTS -> cfg.showSports
        OngoingKind.FINANCE -> cfg.showFinance
        OngoingKind.NOTES -> cfg.showNotes
        OngoingKind.INTERPRETER -> cfg.showInterpreter
        OngoingKind.BIXBY -> cfg.showBixby
        OngoingKind.EMERGENCY -> cfg.showEmergency
        OngoingKind.BROADCAST -> cfg.showAudioBroadcast
        OngoingKind.MODE -> cfg.showCurrentMode
        OngoingKind.GENERIC -> true
    }

    private fun extractCompactBadge(kind: OngoingKind, title: String, text: String): String {
        val combined = "$title $text"
        TIME_PATTERN.find(combined)?.value?.let { return it }
        return when (kind) {
            OngoingKind.RECORDER -> "REC"
            OngoingKind.MAPS -> text.take(8).ifEmpty { "Rota" }
            OngoingKind.EMERGENCY -> "SOS"
            OngoingKind.BROADCAST -> "Yayın"
            OngoingKind.INTERPRETER -> "Çeviri"
            OngoingKind.BIXBY -> "Bixby"
            OngoingKind.HEALTH -> text.take(7).ifEmpty { "Aktif" }
            OngoingKind.FINANCE -> text.take(8).ifEmpty { "Finans" }
            OngoingKind.SPORTS -> text.take(8).ifEmpty { "Canlı" }
            OngoingKind.NOTES -> "Not"
            OngoingKind.MODE -> title.take(8).ifEmpty { "Mod" }
            else -> text.take(7).ifEmpty { title.take(7) }
        }
    }

    private fun kindAccentColor(kind: OngoingKind, notifColor: Int): Int {
        if (notifColor != 0 && notifColor != Color.BLACK) return notifColor
        return when (kind) {
            OngoingKind.CLOCK -> Color.parseColor("#3B82F6")
            OngoingKind.MAPS -> Color.parseColor("#22C55E")
            OngoingKind.RECORDER -> Color.parseColor("#EF4444")
            OngoingKind.HEALTH -> Color.parseColor("#10B981")
            OngoingKind.SPORTS -> Color.parseColor("#3B82F6")
            OngoingKind.FINANCE -> Color.parseColor("#22C55E")
            OngoingKind.NOTES -> Color.parseColor("#F97316")
            OngoingKind.INTERPRETER -> Color.parseColor("#0EA5E9")
            OngoingKind.BIXBY -> Color.parseColor("#6366F1")
            OngoingKind.EMERGENCY -> Color.parseColor("#EF4444")
            OngoingKind.BROADCAST -> Color.parseColor("#A855F7")
            OngoingKind.MODE -> Color.parseColor("#8B5CF6")
            OngoingKind.GENERIC -> Color.parseColor("#3B82F6")
        }
    }

    private fun isSystemNotification(sbn: StatusBarNotification, notification: Notification): Boolean {
        val pkg = sbn.packageName
        if (pkg in BLOCKED_SYSTEM_PACKAGES) return true
        if (pkg.startsWith("com.android.providers.")) return true
        if (notification.category in BLOCKED_SYSTEM_CATEGORIES) return true

        return try {
            val appInfo = packageManager.getApplicationInfo(pkg, 0)
            val isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSystem = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (isSystemApp && !isUpdatedSystem) {
                packageManager.getLaunchIntentForPackage(pkg) == null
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
