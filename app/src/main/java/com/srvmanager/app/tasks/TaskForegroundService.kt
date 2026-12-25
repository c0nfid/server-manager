package com.srvmanager.app.tasks

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.srvmanager.app.MainActivity
import com.srvmanager.app.R

/**
 * Foreground-служба, удерживающая SSH-операции (установку CrowdSec, Docker, обновлений и т.д.)
 * активными при сворачивании приложения или блокировке экрана.
 */
class TaskForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val active = TaskManager.activeTasks()
        val notification = buildNotification(active)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Не удалось перевести службу фоновых задач в foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }

        if (active.isEmpty()) {
            stopForegroundAndSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun stopForegroundAndSelf() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Фоновые задачи на серверах",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Показывает выполняющиеся установки и команды на серверах"
            setShowBadge(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(active: List<BgTask>): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            2,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val first = active.firstOrNull()
        val title = when (active.size) {
            0 -> "Фоновые задачи"
            1 -> "${first!!.serverName}: ${first.title}"
            else -> "Выполняется задач: ${active.size}"
        }
        val text = when {
            active.isEmpty() -> "Завершение…"
            active.size == 1 -> first!!.currentLine.ifBlank { "Выполняется на сервере…" }
            else -> active.joinToString(" · ") { "${it.serverName}: ${it.title}" }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_terminal)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(0, 0, active.isNotEmpty())
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openPending)
            .build()
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "srvmanager:tasks")
            lock.setReferenceCounted(false)
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = lock
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
    }

    companion object {
        private const val TAG = "TaskFgs"
        private const val CHANNEL_ID = "background_tasks"
        private const val NOTIF_ID = 1002
        private const val ACTION_SYNC = "com.srvmanager.app.tasks.SYNC"
        private const val WAKE_LOCK_TIMEOUT_MS = 60 * 60 * 1000L

        fun sync(context: Context, hasActiveTasks: Boolean) {
            val app = context.applicationContext
            if (hasActiveTasks) {
                val intent = Intent(app, TaskForegroundService::class.java).apply { action = ACTION_SYNC }
                runCatching { ContextCompat.startForegroundService(app, intent) }
                    .onFailure { Log.w(TAG, "startForegroundService отклонен системой", it) }
            } else {
                runCatching { app.stopService(Intent(app, TaskForegroundService::class.java)) }
            }
        }
    }
}
