package com.fire17.labapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * The notifications the app posts (shape copied from Storage Genie's Notes): pairing, plus the two
 * CONTRACT.md v1 alerts (runway < 6 h, a new `bad` alert), once per state change via [NotifyRules].
 * The rule state persists in prefs, so a restart does not re-announce the same state.
 */
object Notes {
    private const val CH = "labapp"
    private const val ID_PAIRED = 4
    private const val ID_RUNWAY = 20
    private const val ID_BAD_BASE = 100
    private const val CONNECTED_EVERY_MS = 30 * 60 * 1000L
    @Volatile private var lastConnectedAt = 0L

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("labapp.notify", Context.MODE_PRIVATE)

    private fun nm(ctx: Context): NotificationManager {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, ctx.getString(R.string.app_name), NotificationManager.IMPORTANCE_HIGH))
        return nm
    }

    private fun post(ctx: Context, id: Int, title: String, body: String) = try {
        val open = PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        nm(ctx).notify(id, Notification.Builder(ctx, CH).setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build())
    } catch (_: Throwable) {}

    fun paired(ctx: Context, genie: String) {
        lastConnectedAt = System.currentTimeMillis()
        post(ctx, ID_PAIRED, ctx.getString(R.string.n_paired_title), ctx.getString(R.string.n_paired_body, genie))
    }

    /** Connection notes are rate-limited; the persistent link notification already shows the state. */
    fun connected(ctx: Context, genie: String) {
        lastConnectedAt = System.currentTimeMillis()
    }

    @Synchronized
    fun check(ctx: Context, s: Snapshot) {
        val p = prefs(ctx)
        val prev = NotifyRules.State(
            p.getBoolean("runway_low", false),
            try { JSONArray(p.getString("bad", "[]")).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } } catch (_: Throwable) { emptySet() },
        )
        val (events, next) = NotifyRules.decide(prev, s)
        p.edit().putBoolean("runway_low", next.runwayLow).putString("bad", JSONArray(next.badSeen.toList()).toString()).commit()
        for (e in events) when (e) {
            is NotifyRules.Event.RunwayLow -> {
                post(ctx, ID_RUNWAY, ctx.getString(R.string.n_runway_title), ctx.getString(R.string.n_runway_body, Fmt.hours(e.hours)))
                ActionLog.append(ctx, "notified", JSONObject().put("kind", "runway_low").put("runway_h", e.hours))
            }
            is NotifyRules.Event.Bad -> {
                post(ctx, ID_BAD_BASE + (e.text.hashCode() and 0x3ff), ctx.getString(R.string.n_bad_title), e.text)
                ActionLog.append(ctx, "notified", JSONObject().put("kind", "bad_alert"))
            }
        }
    }
}
