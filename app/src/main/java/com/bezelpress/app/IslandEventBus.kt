package com.bezelpress.app

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

enum class OngoingKind {
    CLOCK,
    MAPS,
    RECORDER,
    HEALTH,
    SPORTS,
    FINANCE,
    NOTES,
    INTERPRETER,
    BIXBY,
    EMERGENCY,
    BROADCAST,
    MODE,
    GENERIC
}

sealed class IslandActivity(
    open val id: String,
    open val accentColor: Int
) {
    data class Media(
        override val id: String,
        val title: String,
        val artist: String,
        val art: Bitmap?,
        val isPlaying: Boolean,
        val durationMs: Long = 0L,
        val positionMs: Long = 0L,
        val positionUpdatedAtMs: Long = SystemClock.uptimeMillis(),
        val playbackSpeed: Float = 1f,
        val glowPrimaryColor: Int = Color.parseColor("#3B82F6"),
        val glowSecondaryColor: Int = Color.parseColor("#8B5CF6"),
        val shuffleEnabled: Boolean = false,
        val repeatMode: Int = 0, // 0 = Off, 1 = All, 2 = One
        val lyrics: List<LyricLine> = emptyList(),
        override val accentColor: Int = Color.parseColor("#3B82F6"),
        val controller: MediaController? = null,
        val contentIntent: PendingIntent? = null
    ) : IslandActivity(id, accentColor) {
        fun estimatedPositionMs(): Long {
            val raw = if (isPlaying) {
                val delta = ((SystemClock.uptimeMillis() - positionUpdatedAtMs) * playbackSpeed).toLong()
                positionMs + delta.coerceAtLeast(0L)
            } else {
                positionMs
            }
            return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw.coerceAtLeast(0L)
        }
    }

    data class Ongoing(
        override val id: String,
        val kind: OngoingKind = OngoingKind.GENERIC,
        val appName: String,
        val title: String,
        val subtitle: String,
        val compactBadge: String = "",
        val icon: Bitmap?,
        override val accentColor: Int = Color.parseColor("#3B82F6"),
        val contentIntent: PendingIntent? = null
    ) : IslandActivity(id, accentColor)

    data class Flashlight(
        override val id: String = "system_flashlight",
        val cameraId: String,
        override val accentColor: Int = Color.parseColor("#F59E0B")
    ) : IslandActivity(id, accentColor)

    data class Dnd(
        override val id: String = "system_dnd",
        val label: String = "Rahatsız Etme",
        override val accentColor: Int = Color.parseColor("#8B5CF6")
    ) : IslandActivity(id, accentColor)

    data class Alert(
        override val id: String,
        val appName: String,
        val title: String,
        val message: String,
        val icon: Bitmap?,
        override val accentColor: Int = Color.parseColor("#3B82F6"),
        val contentIntent: PendingIntent? = null,
        val expiresAtMs: Long = SystemClock.uptimeMillis() + 4200L
    ) : IslandActivity(id, accentColor)

    data class Charging(
        override val id: String = "system_charging",
        val batteryPct: Int,
        val isFast: Boolean = false,
        override val accentColor: Int = Color.parseColor("#22C55E"),
        val expiresAtMs: Long = SystemClock.uptimeMillis() + 3600L
    ) : IslandActivity(id, accentColor)
}

object IslandEventBus {
    interface Listener {
        fun onActivitiesChanged(activities: List<IslandActivity>, transientAlert: IslandActivity?)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val persistentMap = LinkedHashMap<String, IslandActivity>()
    private var transientItem: IslandActivity? = null
    private val listeners = LinkedHashSet<Listener>()

    private val clearTransientRunnable = Runnable {
        transientItem = null
        notifyListeners()
    }

    fun addListener(listener: Listener) {
        mainHandler.post {
            listeners.add(listener)
            listener.onActivitiesChanged(persistentMap.values.toList(), transientItem)
        }
    }

    fun removeListener(listener: Listener) {
        mainHandler.post {
            listeners.remove(listener)
        }
    }

    fun upsertPersistent(activity: IslandActivity) {
        mainHandler.post {
            persistentMap[activity.id] = activity
            notifyListeners()
        }
    }

    fun updateMediaLyrics(id: String, lyrics: List<LyricLine>) {
        mainHandler.post {
            val cur = persistentMap[id] as? IslandActivity.Media ?: return@post
            persistentMap[id] = cur.copy(lyrics = lyrics)
            notifyListeners()
        }
    }

    fun updateMediaState(id: String, transform: (IslandActivity.Media) -> IslandActivity.Media) {
        mainHandler.post {
            val cur = persistentMap[id] as? IslandActivity.Media
            if (cur != null) {
                persistentMap[id] = transform(cur)
                notifyListeners()
            } else if (transientItem is IslandActivity.Media && transientItem?.id == id) {
                transientItem = transform(transientItem as IslandActivity.Media)
                notifyListeners()
            }
        }
    }

    fun removePersistent(id: String) {
        mainHandler.post {
            if (persistentMap.remove(id) != null) {
                notifyListeners()
            }
        }
    }

    fun postTransient(activity: IslandActivity, durationMs: Long = 3800L) {
        mainHandler.post {
            mainHandler.removeCallbacks(clearTransientRunnable)
            transientItem = activity
            notifyListeners()
            mainHandler.postDelayed(clearTransientRunnable, durationMs)
        }
    }

    fun dismissTransient() {
        mainHandler.post {
            mainHandler.removeCallbacks(clearTransientRunnable)
            if (transientItem != null) {
                transientItem = null
                notifyListeners()
            }
        }
    }

    private fun notifyListeners() {
        val list = persistentMap.values.toList()
        val transient = transientItem
        listeners.forEach { it.onActivitiesChanged(list, transient) }
    }
}
