package cn.anzuo.ledger

import android.app.Notification
import android.app.Person
import android.database.sqlite.SQLiteException
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.UUID

class PaymentListener : NotificationListenerService() {
    private val ledger get() = application as LedgerApplication

    override fun onListenerConnected() {
        ledger.capture.connected = true
        ledger.changed()
    }

    override fun onListenerDisconnected() {
        ledger.capture.connected = false
        ledger.changed()
    }

    override fun onNotificationPosted(posted: StatusBarNotification) {
        val source = PaymentParser.sourceOf(posted.packageName) ?: return
        if (posted.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        ledger.io.execute { capture(posted, source) }
    }

    private fun capture(posted: StatusBarNotification, source: Expense.Source) {
        val receipt = posted.notification
        val postedAt = posted.postTime
        val result = try {
            if (receipt.extras == null) {
                report(source, postedAt, "系统通知未提供可读取的内容")
                return
            }
            parse(source, receipt)
        } catch (_: BadParcelableException) {
            report(source, postedAt, "系统通知内容无法读取")
            return
        }

        val payment = result.payment
        if (payment == null) {
            report(source, postedAt, result.status.description)
            return
        }
        val displayedAt = receipt.`when`
        val occurredAt = if (displayedAt > 0 && displayedAt <= postedAt && postedAt - displayedAt <= 86_400_000L)
            displayedAt else postedAt
        val identityMerchant = if (source == Expense.Source.WECHAT && payment.merchant.isEmpty())
            Expense.LEGACY_WECHAT_MERCHANT else payment.merchant
        val identifier = if (payment.orderNumber == null) {
            listOf(posted.packageName, "notification", posted.key, occurredAt, payment.amountCents, identityMerchant).joinToString("|")
        } else {
            listOf(posted.packageName, "order", payment.orderNumber).joinToString("|")
        }
        val id = UUID.nameUUIDFromBytes(identifier.toByteArray(Charsets.UTF_8)).toString()
        val expense = Expense(id, payment.amountCents, payment.merchant, "", payment.source, occurredAt)
        val inserted = try {
            ledger.store.insert(expense)
        } catch (_: SQLiteException) {
            report(source, postedAt, "写入本机账单失败")
            return
        }
        if (inserted) {
            ledger.capture.record(source, postedAt, result.status.description)
            ledger.expenseChanged()
        } else {
            report(source, postedAt, "该笔消费已记过")
        }
    }

    @Suppress("DEPRECATION")
    private fun parse(source: Expense.Source, notification: Notification): PaymentParser.Result {
        val extras = notification.extras
        var title = PaymentParser.notificationTitle(source, extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString())
        // MessagingStyle includes older messages in the same notification. Read its last message.
        val message = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle
        if (message != null) {
            val sender = if (Build.VERSION.SDK_INT >= 28) {
                message.getParcelable<Person>("sender_person")?.name ?: message.getCharSequence("sender")
            } else message.getCharSequence("sender")
            title = PaymentParser.notificationTitle(source, title, sender?.toString())
            return PaymentParser.parse(source, title, message.getCharSequence("text")?.toString())
        }
        title = PaymentParser.notificationTitle(source, title, extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString())
        return PaymentParser.parse(source, title, extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            PaymentParser.receiptLines(source, title, extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)))
    }

    private fun report(source: Expense.Source, postedAt: Long, description: String) {
        ledger.capture.record(source, postedAt, description)
        ledger.changed()
    }
}
