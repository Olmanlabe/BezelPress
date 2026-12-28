package com.bezelpress.app

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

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
        override val accentColor: Int = Color.parseColor("#3B82F6"),
        val controller: MediaController? = null,
        val contentIntent: PendingIntent? = null
    ) : IslandActivity(id, accentColor)

    data class Ongoing(
        override val id: String,
        val appName: String,
        val title: String,
        val subtitle: String,
        val icon: Bitmap?,
        override val accentColor: Int = Color.parseColor("#3B82F6"),
        val contentIntent: PendingIntent? = null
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

    fun removePersistent(id: String) {
        mainHandler.post {
            if (persistentMap.remove(id) != null) {
                notifyListeners()
            }
        }
    }

    fun clearAllPersistent() {
        mainHandler.post {
            persistentMap.clear()
            notifyListeners()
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
