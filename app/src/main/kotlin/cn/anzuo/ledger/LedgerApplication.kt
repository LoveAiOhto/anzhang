package cn.anzuo.ledger

import android.app.Application
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class LedgerApplication : Application() {
    internal val io = Executors.newSingleThreadExecutor()
    internal val syncIo = Executors.newSingleThreadExecutor()
    internal val main = Handler(Looper.getMainLooper())
    private val observers = CopyOnWriteArrayList<() -> Unit>()
    internal lateinit var store: LedgerStore
        private set
    internal lateinit var capture: PaymentCaptureStatus
        private set
    internal lateinit var budget: BudgetAlerts
        private set

    override fun onCreate() {
        super.onCreate()
        store = LedgerStore(this)
        capture = PaymentCaptureStatus(this)
        budget = BudgetAlerts(this)
        budget.createChannel()
        io.execute {
            SyncJob.configure(this, store.connection().configured)
            if (store.pendingCount() > 0) SyncJob.enqueue(this)
        }
    }

    internal fun observe(observer: () -> Unit) { observers.addIfAbsent(observer) }
    internal fun removeObserver(observer: () -> Unit) { observers.remove(observer) }
    internal fun changed() { main.post { observers.forEach { it() } } }

    internal fun expenseChanged() {
        budget.check()
        SyncJob.enqueue(this)
        changed()
    }
}
