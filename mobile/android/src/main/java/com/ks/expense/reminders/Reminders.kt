package com.ks.expense.reminders

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ks.expense.ExpenseApp
import com.ks.expense.MainActivity
import com.ks.expense.R
import com.ks.expense.accounts.DueItem
import com.ks.expense.accounts.DueKind
import com.ks.expense.transactions.Money
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Reminders of card bills and EMIs (specs/reminders.md): Android wakes the app about once a day at 9, it
 * looks into its own database and shows one notification. No server, no network, no exact alarm.
 */
object Reminders {
    private const val JOB = 1
    private const val NOTIFICATION = 1
    internal const val CHANNEL = "due"

    /** Plans the next look, or none when reminders are off. A planned one stays; [again] replaces it. */
    fun plan(context: Context, on: Boolean, again: Boolean = false, now: ZonedDateTime = ZonedDateTime.now()) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (!on) {
            jobs.cancel(JOB)
            return
        }
        if (!again && jobs.getPendingJob(JOB) != null) return
        val wait = Duration.between(now, ReminderDays.nextLook(now)).toMillis()
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(context, ReminderJob::class.java))
                .setMinimumLatency(wait)
                .setOverrideDeadline(wait + Duration.ofHours(2).toMillis())
                .setPersisted(true)
                .build(),
        )
    }

    /** Looks at what is due and shows it. Returns what was shown. */
    suspend fun look(app: ExpenseApp, today: LocalDate): List<DueItem> {
        val store = app.openStore() ?: return emptyList()
        if (!store.settings.reminders.value || !allowed(app)) return emptyList()
        val items = ReminderDays.toShow(store.overview(today).first().due, store.settings.lastLook, today)
        if (items.isNotEmpty()) show(app, items, today, private = app.lock.kind.value != null)
        store.settings.lastLook = today
        return items
    }

    /** Whether the phone lets the app show notifications. */
    fun allowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** [private]: the app has a lock, so the notification says only that something is due. */
    internal fun show(context: Context, items: List<DueItem>, today: LocalDate, private: Boolean) {
        val res = ContextCompat.getContextForLanguage(context).resources
        val locale = res.configuration.locales[0] ?: Locale.ENGLISH
        val count = res.getQuantityString(R.plurals.reminders_private, items.size, items.size)
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(res.getString(R.string.reminders_channel)).build(),
        )
        fun base() = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_due)
            .setContentTitle(res.getString(R.string.app_name))
            .setContentText(count)
        val builder = base()
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
        if (!private) {
            val day = DateTimeFormatter.ofPattern("d MMM", locale)
            val lines = items.map {
                res.getString(
                    R.string.due_row,
                    it.name,
                    res.getString(if (it.kind == DueKind.CARD) R.string.due_card_bill else R.string.due_instalment),
                    Money.format(it.amountMinor, it.currency, locale),
                    res.getString(if (it.date.isBefore(today)) R.string.due_overdue else R.string.due_on, it.date.format(day)),
                )
            }
            builder.setContentTitle(res.getString(R.string.due_title))
                .setContentText(if (lines.size == 1) lines[0] else res.getString(R.string.reminders_more, items[0].name, (lines.size - 1).toString()))
                .setStyle(
                    if (lines.size == 1) NotificationCompat.BigTextStyle().bigText(lines[0])
                    else NotificationCompat.InboxStyle().also { style -> lines.forEach(style::addLine) },
                )
        }
        // On the lock screen the names and amounts are hidden whatever the phone shows there.
        builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(base().build())
        post(context, manager, builder.build())
    }

    private fun post(context: Context, manager: NotificationManagerCompat, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        manager.notify(NOTIFICATION, notification)
    }
}
