package cn.anzuo.ledger

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.LocalDate
import java.time.ZoneId

internal class BudgetAlerts(private val app: LedgerApplication) {
    private val preferences = app.getSharedPreferences("ledger_budget", Context.MODE_PRIVATE)
    private val notifications = app.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        val channel = NotificationChannel(CHANNEL, app.getString(R.string.budget_channel), NotificationManager.IMPORTANCE_HIGH)
        channel.description = "当日总支出达到设定的上限时提醒"
        channel.enableVibration(true)
        channel.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        notifications.createNotificationChannel(channel)
    }

    var limit: Long
        get() = preferences.getLong("limit", 0)
        set(value) { preferences.edit().putLong("limit", value).apply() }

    fun canNotify(): Boolean = notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    @Synchronized
    fun check() {
        val limit = limit
        if (limit <= 0 || !canNotify()) return
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val date = today.toString()
        if (date == preferences.getString("last_alert", "")) return
        val spent = app.store.totalForDay(today, zone)
        if (spent < limit) return

        val open = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_budget)
            .setContentTitle("已达到今日消费限额")
            .setContentText("今日已支出 " + Money.format(spent) + "，限额 " + Money.format(limit))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try {
            notifications.notify(40, notification)
            preferences.edit().putString("last_alert", date).apply()
        } catch (_: SecurityException) {
            // The user can revoke notification permission while an expense is being recorded.
        }
    }

    companion object {
        const val CHANNEL = "daily_budget"
    }
}
