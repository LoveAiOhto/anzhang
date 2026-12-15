package cn.anzuo.ledger

import android.content.Context

internal class PaymentCaptureStatus(context: Context) {
    private val preferences = context.getSharedPreferences("payment_capture", Context.MODE_PRIVATE)

    @Volatile
    var connected = false

    fun record(source: Expense.Source, receivedAt: Long, description: String) {
        preferences.edit()
            .putLong(source.name + "_time", receivedAt)
            .putString(source.name + "_result", description)
            .apply()
    }

    fun latest(source: Expense.Source): Observation? {
        val values = preferences.all
        val receivedAt = values[source.name + "_time"] as? Long ?: return null
        return Observation(receivedAt, (values[source.name + "_result"] as? String).orEmpty())
    }

    data class Observation(val receivedAt: Long, val description: String)
}
