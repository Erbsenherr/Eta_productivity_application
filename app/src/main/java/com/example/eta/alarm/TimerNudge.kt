package com.example.eta.alarm

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.example.eta.R
import com.example.eta.data.local.BlockWithItem
import com.example.eta.domain.planning.TIMER_NUDGE_SNOOZE
import com.example.eta.domain.planning.endMinute
import com.example.eta.domain.planning.minuteToLocalTime
import com.example.eta.ui.format.formatClock
import kotlin.time.Instant

private const val TIMER_NUDGE_CHANNEL_ID = "timer_nudge"
private const val TIMER_NUDGE_NOTIFICATION_ID = 3400
private const val PREFS = "timer_nudge"

/**
 * "Timer starten" (step 60): a Timer-Task whose hour has come and whose timer
 * was not started asks every five minutes, with a snooze of ten.
 *
 * The snooze is kept per block in `SharedPreferences` — it is read from a
 * receiver with a context and nothing else, and it only has to outlive the
 * hour of one block. Old entries are swept on every write.
 */
object TimerNudge {

    fun snoozes(context: Context): Map<String, Instant> =
        prefs(context).all.mapNotNull { (key, value) ->
            (value as? Long)?.let { key to Instant.fromEpochMilliseconds(it) }
        }.toMap()

    fun snooze(context: Context, blockId: String, now: Instant) {
        val until = now + TIMER_NUDGE_SNOOZE
        val edit = prefs(context).edit()
        // A snooze from yesterday has nothing left to hold back.
        prefs(context).all.forEach { (key, value) ->
            if (value is Long && value < now.toEpochMilliseconds()) edit.remove(key)
        }
        edit.putLong(blockId, until.toEpochMilliseconds()).apply()
    }

    fun show(context: Context, entry: BlockWithItem) {
        ensureSilentChannel(
            context = context,
            id = TIMER_NUDGE_CHANNEL_ID,
            name = "Timer-Tasks starten",
            description = "Erinnert alle fünf Minuten an eine Timer-Task, deren Timer noch nicht läuft.",
        )
        val until = minuteToLocalTime(entry.block.endMinute()).formatClock()
        postNotification(
            context = context,
            tag = "nudge:${entry.block.id}",
            id = TIMER_NUDGE_NOTIFICATION_ID,
            notification = NotificationCompat.Builder(context, TIMER_NUDGE_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Timer starten: ${entry.item.name}")
                .setContentText("Die Task steht an (bis $until) — der Timer läuft noch nicht.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(openIntent(context, entry.block.id))
                // Starting is the dashboard's: a late start asks what to do
                // with the time, which a notification button cannot.
                .addAction(0, "Starten …", openIntent(context, entry.block.id))
                .addAction(0, "Snooze 10 Min", snoozeIntent(context, entry.block.id))
                .build(),
        )
    }

    private fun openIntent(context: Context, blockId: String): PendingIntent =
        PendingIntent.getActivity(
            context,
            "nudge-open:$blockId".hashCode(),
            launchIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun snoozeIntent(context: Context, blockId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            "nudge-snooze:$blockId".hashCode(),
            Intent(context, TaskStartAlarmReceiver::class.java).apply {
                action = TaskStartAlarmContract.ACTION_NUDGE_SNOOZE
                putExtra(TaskStartAlarmContract.EXTRA_BLOCK, blockId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    fun dismiss(context: Context, blockId: String) {
        androidx.core.app.NotificationManagerCompat.from(context)
            .cancel("nudge:$blockId", TIMER_NUDGE_NOTIFICATION_ID)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
