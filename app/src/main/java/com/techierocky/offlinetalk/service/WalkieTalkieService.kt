package com.techierocky.offlinetalk.service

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
import androidx.core.app.NotificationCompat
import com.techierocky.offlinetalk.MainActivity
import com.techierocky.offlinetalk.OfflineTalkApp
import com.techierocky.offlinetalk.R

/**
 * Persistent foreground service keeping offline radio sockets and Opus audio alive
 * when the screen locks or the user switches apps during an active walkie-talkie session.
 */
class WalkieTalkieService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_LEAVE_ROOM -> {
                (application as? OfflineTalkApp)?.repository?.leaveRoom()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val roomName = intent.getStringExtra(EXTRA_ROOM_NAME) ?: "Active Room"
                val subtitle = intent.getStringExtra(EXTRA_SUBTITLE) ?: "Connected offline"
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(roomName, subtitle))
                return START_STICKY
            }
            else -> {
                val roomName = intent?.getStringExtra(EXTRA_ROOM_NAME) ?: "OFFLINE TALK"
                val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE) ?: "Active radio session"
                val notification = buildNotification(roomName, subtitle)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(
                            NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                } catch (_: Throwable) {
                    // Gracefully degrade to connectedDevice or plain notification if mic FGS restricted
                    runCatching { startForeground(NOTIFICATION_ID, notification) }
                }
                acquireWakeLock()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OfflineTalk::RadioSessionLock").apply {
            setReferenceCounted(false)
            acquire(2 * 60 * 60 * 1000L) // Safety ceiling: 2 hours
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(roomName: String, subtitle: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val leaveIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WalkieTalkieService::class.java).apply { action = ACTION_LEAVE_ROOM },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("OFFLINE TALK • $roomName")
            .setContentText(subtitle)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_leave_room), leaveIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "offline_talk_radio_channel"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_START = "com.techierocky.offlinetalk.action.START"
        private const val ACTION_UPDATE = "com.techierocky.offlinetalk.action.UPDATE"
        private const val ACTION_STOP = "com.techierocky.offlinetalk.action.STOP"
        private const val ACTION_LEAVE_ROOM = "com.techierocky.offlinetalk.action.LEAVE_ROOM"
        private const val EXTRA_ROOM_NAME = "room_name"
        private const val EXTRA_SUBTITLE = "subtitle"

        fun startService(context: Context, roomName: String, subtitle: String) {
            val intent = Intent(context, WalkieTalkieService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ROOM_NAME, roomName)
                putExtra(EXTRA_SUBTITLE, subtitle)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun updateNotification(context: Context, roomName: String, subtitle: String) {
            val intent = Intent(context, WalkieTalkieService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_ROOM_NAME, roomName)
                putExtra(EXTRA_SUBTITLE, subtitle)
            }
            runCatching { context.startService(intent) }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, WalkieTalkieService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
