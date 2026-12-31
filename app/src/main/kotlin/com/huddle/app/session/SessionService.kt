package com.huddle.app.session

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.huddle.app.MainActivity
import com.huddle.app.R

/** Holds no logic. It only tells Android that a room is live, so the process is not frozen. */
class SessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(intent?.getStringExtra(EXTRA_ROOM).orEmpty()), type,
            )
        } catch (e: RuntimeException) {
            // Refused by the system. The room keeps working while Huddle is on screen.
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(room: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Live room", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(room.ifEmpty { "Huddle" })
            .setContentText("Room is live on this phone")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val CHANNEL = "live_room"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_ROOM = "room"

        fun start(context: Context, roomName: String) {
            val intent = Intent(context, SessionService::class.java).putExtra(EXTRA_ROOM, roomName)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: RuntimeException) {
                // Not allowed from the background. Retried the next time a room goes live.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SessionService::class.java))
        }
    }
}
