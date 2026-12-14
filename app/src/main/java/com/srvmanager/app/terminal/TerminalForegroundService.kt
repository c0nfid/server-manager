package com.srvmanager.app.terminal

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
 * Foreground-служба, удерживающая процесс и сетевые сокеты активными,
 * пока открыта хотя бы одна интерактивная SSH-сессия терминала.
 */
class TerminalForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT_ALL) {
            TerminalSessionManager.closeAll()
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val labels = TerminalSessionManager.activeLabels()
        val notification = buildNotification(labels)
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
            Log.w(TAG, "Не удалось перевести службу терминала в foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }

        if (labels.isEmpty()) {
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
            "Активные SSH-терминалы",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Удерживает открытые SSH-сессии терминала при сворачивании приложения"
            setShowBadge(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(labels: List<String>): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = Intent(this, TerminalForegroundService::class.java).apply {
            action = ACTION_DISCONNECT_ALL
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val title = when (labels.size) {
            0 -> "SSH-терминал"
            1 -> "Терминал: ${labels.first()}"
            else -> "Активные терминалы (${labels.size})"
        }
        val text = when {
            labels.isEmpty() -> "Завершение…"
            labels.size == 1 -> "Соединение удерживается в фоне"
            else -> labels.joinToString(", ")
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_terminal)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .addAction(0, "Отключить", stopPending)
            .build()
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "srvmanager:terminal")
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
        private const val TAG = "TerminalFgs"
        private const val CHANNEL_ID = "terminal_sessions"
        private const val NOTIF_ID = 1001
        private const val ACTION_SYNC = "com.srvmanager.app.terminal.SYNC"
        private const val ACTION_DISCONNECT_ALL = "com.srvmanager.app.terminal.DISCONNECT_ALL"
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L

        fun sync(context: Context, hasActiveSessions: Boolean) {
            val app = context.applicationContext
            if (hasActiveSessions) {
                val intent = Intent(app, TerminalForegroundService::class.java).apply { action = ACTION_SYNC }
                runCatching { ContextCompat.startForegroundService(app, intent) }
                    .onFailure { Log.w(TAG, "startForegroundService отклонен системой", it) }
            } else {
                runCatching { app.stopService(Intent(app, TerminalForegroundService::class.java)) }
            }
        }
    }
}
