package cn.anzuo.ledger

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.database.sqlite.SQLiteException
import java.io.IOException
import java.security.GeneralSecurityException
import java.sql.SQLException
import java.sql.SQLTransientException
import java.util.concurrent.atomic.AtomicBoolean

class SyncJob : JobService() {
    private val running = mutableMapOf<Int, AtomicBoolean>()
    private val app get() = application as LedgerApplication

    override fun onStartJob(params: JobParameters): Boolean {
        val cancelled = AtomicBoolean()
        running.put(params.jobId, cancelled)?.set(true)
        app.syncIo.execute {
            val outcome = synchronize(app, cancelled::get)
            app.main.post {
                if (running[params.jobId] === cancelled) {
                    running.remove(params.jobId)
                    jobFinished(params, outcome == Outcome.RETRY && params.jobId == PENDING)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.set(true)
        return params.jobId == PENDING
    }

    private enum class Outcome { COMPLETE, RETRY, ERROR }

    companion object {
        private const val PENDING = 4101
        private const val PERIODIC = 4102

        internal fun configure(app: LedgerApplication, configured: Boolean) {
            val scheduler = app.getSystemService(JobScheduler::class.java)
            if (!configured) {
                scheduler.cancel(PENDING)
                scheduler.cancel(PERIODIC)
            } else if (scheduler.getPendingJob(PERIODIC) == null) {
                scheduler.schedule(builder(app, PERIODIC).setPeriodic(15 * 60 * 1000L).build())
            }
        }

        internal fun enqueue(app: LedgerApplication) {
            val scheduler = app.getSystemService(JobScheduler::class.java)
            if (app.store.connection().configured && scheduler.getPendingJob(PENDING) == null) {
                scheduler.schedule(builder(app, PENDING).setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
            }
        }

        internal fun syncNow(app: LedgerApplication) {
            app.syncIo.execute {
                if (synchronize(app) == Outcome.RETRY) enqueue(app)
            }
        }

        private fun builder(app: LedgerApplication, id: Int) =
            JobInfo.Builder(id, ComponentName(app, SyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)

        private fun synchronize(app: LedgerApplication, cancelled: () -> Boolean = { false }): Outcome {
            val config = app.store.connection()
            val database = config.database ?: return Outcome.COMPLETE
            if (!config.configured || cancelled()) return Outcome.COMPLETE
            val generation = config.generation

            fun error(message: String, retry: Boolean): Outcome {
                app.store.syncError(generation, message)
                app.changed()
                return if (retry) Outcome.RETRY else Outcome.ERROR
            }

            val credential = try {
                TokenVault.decrypt(config.secret)
            } catch (_: GeneralSecurityException) {
                return error("请重新填写数据库密码", false)
            } catch (_: IOException) {
                return error("请重新填写数据库密码", false)
            }
            try {
                repeat(12) {
                    if (cancelled()) return Outcome.COMPLETE
                    val upload = app.store.upload(generation, RemoteDatabase.PAGE_SIZE) ?: return Outcome.COMPLETE
                    val page = RemoteDatabase.sync(database, credential, upload)
                    if (cancelled() || !app.store.applyPage(generation, upload, page)) return Outcome.COMPLETE
                    app.budget.check()
                    app.changed()
                    if (!page.hasMore && app.store.pendingCount() == 0) return Outcome.COMPLETE
                }
                return Outcome.RETRY
            } catch (failure: SQLException) {
                val state = failure.sqlState.orEmpty()
                return error(RemoteDatabase.describe(failure),
                    failure is SQLTransientException || state.startsWith("08") || state.startsWith("40"))
            } catch (_: IllegalArgumentException) {
                return error("远程数据库的账单数据格式不正确", false)
            } catch (_: SQLiteException) {
                return Outcome.RETRY
            }
        }
    }
}
