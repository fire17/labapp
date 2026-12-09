package com.fire17.labapp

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
import java.text.DateFormat
import java.util.Date

/**
 * Keeps the link to the paired Mac alive while the app is in the background, so snapshots keep
 * arriving without the app being on screen. (Copied from Storage Genie's LinkService.)
 *
 * Nothing about this is hidden: while it runs there is a persistent notification saying the Mac
 * can push read-only updates, when the last one landed, and a Stop button. Stopped = the iroh
 * endpoint closes and the Mac gets "phone offline" until the person opens the app again.
 */
class LinkService : Service() {
    companion object {
        private const val CH = "labapp-link"
        private const val ID = 1
        private const val STOP = "com.fire17.labapp.STOP"
        private const val PREFS = "labapp.service"
        @Volatile var running = false
            private set

        /** Start unless the person pressed Stop (the app's button clears that). */
        fun start(ctx: Context) {
            if (paused(ctx)) return
            val i = Intent(ctx, LinkService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Throwable) { /* background-start refused: the activity starts it on resume */ }
        }

        fun resume(ctx: Context) { prefs(ctx).edit().putBoolean("paused", false).commit(); start(ctx) }
        fun paused(ctx: Context) = prefs(ctx).getBoolean("paused", false)
        private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** Called after every stored snapshot so the notification always shows when the last one landed. */
        fun looked(ctx: Context) {
            if (!running) return
            try { ctx.getSystemService(NotificationManager::class.java).notify(ID, build(ctx, System.currentTimeMillis())) } catch (_: Throwable) {}
        }

        private fun build(ctx: Context, lastLook: Long): Notification {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, ctx.getString(R.string.n_link_channel), NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(ctx, 1, Intent(ctx, LinkService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
            val body = if (lastLook > 0) ctx.getString(R.string.n_link_last, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastLook)))
                else ctx.getString(R.string.n_link_body)
            return Notification.Builder(ctx, CH).setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(ctx.getString(R.string.n_link_title)).setContentText(body)
                .setContentIntent(open).setOngoing(true)
                .addAction(Notification.Action.Builder(null, ctx.getString(R.string.stop), stop).build())
                .build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            prefs(this).edit().putBoolean("paused", true).commit()
            Link.stop()
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            Link.onChange?.invoke()
            return START_NOT_STICKY
        }
        val n = build(this, 0)
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
        running = true
        Link.start(this)
        Link.onChange?.invoke()
        return START_STICKY
    }

    override fun onDestroy() { running = false; super.onDestroy() }
}
