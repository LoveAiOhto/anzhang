package cn.anzuo.ledger

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.min

internal class LedgerCommands(private val activity: MainActivity, private val app: LedgerApplication) {
    private val listener = ComponentName(activity, PaymentListener::class.java)
    private val notifications = activity.getSystemService(NotificationManager::class.java)

    fun handle(message: String, reply: (String) -> Unit) {
        if (message.length > 8192) return
        val request = try {
            JSONObject(message)
        } catch (_: JSONException) {
            return
        }
        val requestId = request.optInt("id")
        val action = request.optString("action")
        val input = request.optJSONObject("input") ?: JSONObject()

        fun respond(result: JSONObject) {
            result.put("id", requestId)
            app.main.post { reply(result.toString()) }
        }

        if (action in UI_ACTIONS) {
            respond(perform { runUiAction(action, input) })
        } else {
            val executor = if (action in DATABASE_ACTIONS) app.syncIo else app.io
            executor.execute { respond(perform { runAction(action, input) }) }
        }
    }

    private inline fun perform(block: () -> JSONObject): JSONObject = try {
        JSONObject().put("data", block())
    } catch (invalid: IllegalArgumentException) {
        JSONObject().put("error", invalid.message ?: "请检查输入")
    } catch (_: JSONException) {
        JSONObject().put("error", "无法读取输入，请重试")
    } catch (_: SQLiteException) {
        JSONObject().put("error", "无法读取或保存账单，请重试")
    } catch (_: GeneralSecurityException) {
        JSONObject().put("error", "数据库密码保存失败，请重试")
    } catch (_: IOException) {
        JSONObject().put("error", "数据库密码保存失败，请重试")
    } catch (_: ActivityNotFoundException) {
        JSONObject().put("error", "请手动打开手机系统设置")
    } catch (_: SecurityException) {
        JSONObject().put("error", "请在手机系统设置中检查权限")
    }

    private fun runAction(action: String, input: JSONObject): JSONObject = when (action) {
        "bill" -> bill(input)
        "trend" -> trend()
        "settings" -> settings()
        "saveExpense" -> saveExpense(input)
        "saveNote" -> mutate { app.store.updateNote(input.getString("id"), text(input, "note")) }
        "deleteExpense" -> mutate { app.store.delete(input.getString("id")) }
        "saveBudget" -> {
            val value = input.getString("amount").trim()
            app.budget.limit = if (value.isEmpty()) 0 else Money.parse(value)
            app.budget.check()
            app.changed()
            settings()
        }
        "saveRemoteDatabase" -> saveRemoteDatabase(input)
        "disconnectRemoteDatabase" -> disconnectDatabase(input.optBoolean("localOnly"))
        else -> throw IllegalArgumentException("无法处理此操作")
    }

    private fun runUiAction(action: String, input: JSONObject): JSONObject {
        when (action) {
            "access" -> activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            "budgetPermission" -> openBudgetPermission()
            "copyText" -> {
                val clipboard = requireNotNull(activity.getSystemService(ClipboardManager::class.java)) {
                    "无法访问系统剪贴板"
                }
                clipboard.setPrimaryClip(ClipData.newPlainText("数据库连接说明", input.getString("text")))
            }
            "exit" -> activity.finish()
        }
        return JSONObject()
    }

    private fun bill(input: JSONObject): JSONObject {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val selected = input.optString("date").takeIf(String::isNotEmpty)?.let { parseDay(it, today) } ?: today
        val period = BillPeriod.valueOf(input.getString("period"))
        val range = period.containing(selected)
        val size = input.optInt("limit", 40).coerceIn(1, 20_000)
        val bill = app.store.bill(range, zone, size)
        val todayCents = if (period == BillPeriod.DAY && selected == today) bill.cents else app.store.totalForDay(today, zone)
        val limit = app.budget.limit
        val connection = app.store.connection()
        return JSONObject()
            .put("today", today.toString()).put("date", selected.toString())
            .put("start", range.start.toString()).put("end", range.end.minusDays(1).toString())
            .put("previous", range.start.minusDays(1).takeUnless { it.isBefore(EARLIEST) }?.toString() ?: JSONObject.NULL)
            .put("next", range.end.takeUnless { it.isAfter(today) }?.toString() ?: JSONObject.NULL)
            .put("total", Money.format(bill.cents)).put("count", bill.count)
            .put("budgetSpent", Money.format(todayCents)).put("budgetLimit", Money.format(limit))
            .put("budgetEnabled", limit > 0).put("budgetReached", limit > 0 && todayCents >= limit)
            .put("budgetPercent", if (limit > 0) min(100.0, 100.0 * todayCents / limit).toInt() else 0)
            .put("syncLabel", app.store.syncSummary(connection)).put("databaseConnected", connection.connected)
            .put("listenerAllowed", listenerAllowed())
            .put("expenses", JSONArray().apply {
                bill.expenses.forEach { expense ->
                    val time = Instant.ofEpochMilli(expense.occurredAt).atZone(zone)
                    put(JSONObject().put("id", expense.id).put("amount", Money.format(expense.amountCents))
                        .put("amountInput", Money.input(expense.amountCents)).put("merchant", expense.merchant)
                        .put("note", expense.note).put("source", expense.source.label)
                        .put("day", time.toLocalDate().toString()).put("time", CLOCK.format(time)))
                }
            })
    }

    private fun trend(): JSONObject {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now(zone).minusDays(6)
        val totals = app.store.dailyTotals(start, 7, zone)
        return JSONObject().put("days", JSONArray().apply {
            totals.forEachIndexed { index, cents ->
                put(JSONObject().put("date", start.plusDays(index.toLong()).toString())
                    .put("amountCents", cents).put("total", Money.format(cents)))
            }
        })
    }

    private fun settings(): JSONObject {
        val zone = ZoneId.systemDefault()
        val connection = app.store.connection()
        val database = connection.database
        val databaseConfigured = database != null
        val allowed = listenerAllowed()
        fun observation(source: Expense.Source): String = app.capture.latest(source)?.let {
            CAPTURE_TIME.format(Instant.ofEpochMilli(it.receivedAt).atZone(zone)) + " · " + it.description
        } ?: "暂无通知处理记录"

        return JSONObject()
            .put("budgetInput", app.budget.limit.takeIf { it > 0 }?.let(Money::input).orEmpty())
            .put("budgetCanNotify", app.budget.canNotify())
            .put("listenerAllowed", allowed)
            .put("captureLabel", when {
                allowed && app.capture.connected -> "通知监听已连接"
                allowed -> "已授权，通知监听未连接"
                else -> "通知访问待授权"
            })
            .put("wechat", observation(Expense.Source.WECHAT))
            .put("alipay", observation(Expense.Source.ALIPAY))
            .put("database", JSONObject()
                .put("type", database?.type?.name ?: RemoteDatabase.Type.POSTGRESQL.name)
                .put("connection", database?.connectionAddress().orEmpty())
                .put("username", database?.username.orEmpty())
                .put("configured", databaseConfigured)
                .put("enabled", connection.configured)
                .put("connected", connection.connected)
                .put("connecting", connection.configured && connection.error.isEmpty() && connection.lastSync == 0L)
                .put("error", if (databaseConfigured) connection.error else ""))
    }

    private fun saveExpense(input: JSONObject): JSONObject {
        val amount = Money.parse(input.getString("amount"))
        require(amount > 0) { "金额必须大于零" }
        val zone = ZoneId.systemDefault()
        val day = parseDay(input.getString("date"), LocalDate.now(zone))
        val id = input.optString("id")
        val existing = if (id.isEmpty()) null else
            requireNotNull(app.store.expense(id)) { "这笔记录已不存在" }
        val previousTime = existing?.let { Instant.ofEpochMilli(it.occurredAt).atZone(zone) }
        val timestamp = if (existing != null && previousTime?.toLocalDate() == day) existing.occurredAt
        else day.atTime(previousTime?.toLocalTime() ?: LocalTime.now(zone)).atZone(zone).toInstant().toEpochMilli()
        val entry = Expense(existing?.id ?: UUID.randomUUID().toString(), amount, text(input, "merchant"),
            text(input, "note"), existing?.source ?: Expense.Source.MANUAL, timestamp)
        return mutate { if (existing == null) app.store.insert(entry) else app.store.update(entry) }
    }

    private fun saveRemoteDatabase(input: JSONObject): JSONObject {
        val type = RemoteDatabase.Type.entries.find { it.name == input.getString("type") }
            ?: throw IllegalArgumentException("请选择远程数据库类型")
        val options = RemoteDatabase.Options.fromConnection(
            type, input.getString("connection"), input.getString("username").trim(),
        )
        val previous = app.store.connection()
        val password = input.optString("password")
        require(password.length <= 256) { "数据库密码最多 256 个字符" }
        val keepPassword = password.isEmpty() && previous.configured &&
            previous.database?.sameTarget(options) == true && previous.database.username == options.username
        val plainPassword = if (keepPassword) readDatabasePassword(previous.secret) else password
        try {
            RemoteDatabase.prepare(options, plainPassword)
        } catch (failure: SQLException) {
            val message = RemoteDatabase.describe(failure)
            if (previous.configured) throw IllegalArgumentException(message)
            app.store.saveDatabaseConnection(options, error = message)
            app.changed()
            return settings()
        }
        app.store.saveDatabaseConnection(options, if (keepPassword) previous.secret else TokenVault.encrypt(plainPassword))
        SyncJob.configure(app, true)
        SyncJob.syncNow(app)
        app.changed()
        return settings()
    }

    private fun disconnectDatabase(localOnly: Boolean): JSONObject {
        val previous = app.store.connection()
        val database = previous.database
        if (previous.configured && database != null && !localOnly) {
            try {
                RemoteDatabase.restore(database, readDatabasePassword(previous.secret), previous.cursor) { cursor, page ->
                    val saved = app.store.applyPage(previous.generation, LedgerStore.Upload(cursor, emptyList()), page)
                    require(saved) { "账本状态已更改，请重试" }
                }
            } catch (failure: SQLException) {
                returnToLocalFailed(previous, RemoteDatabase.describe(failure))
            } catch (failure: IllegalArgumentException) {
                returnToLocalFailed(previous, failure.message ?: "无法读取远程账单")
            }
        }
        app.store.saveDatabaseConnection(null)
        SyncJob.configure(app, false)
        app.budget.check()
        app.changed()
        return settings()
    }

    private fun returnToLocalFailed(previous: LedgerStore.Connection, reason: String): Nothing {
        val message = "读回远程账单失败。" + reason
        app.store.syncError(previous.generation, message)
        app.changed()
        throw IllegalArgumentException(message)
    }

    private fun readDatabasePassword(encrypted: String): String = try {
        TokenVault.decrypt(encrypted)
    } catch (_: GeneralSecurityException) {
        throw IllegalArgumentException("请重新填写数据库密码")
    } catch (_: IOException) {
        throw IllegalArgumentException("请重新填写数据库密码")
    }

    private inline fun mutate(block: () -> Boolean): JSONObject {
        require(block()) { "这笔记录已不存在" }
        app.expenseChanged()
        return JSONObject()
    }

    private fun text(input: JSONObject, key: String): String {
        val value = input.getString(key).trim()
        require(value.length <= 120) { "最多输入 120 个字符" }
        return value
    }

    private fun parseDay(value: String, today: LocalDate): LocalDate {
        val date = try {
            LocalDate.parse(value)
        } catch (_: java.time.DateTimeException) {
            throw IllegalArgumentException("请选择有效的消费日期")
        }
        require(date in EARLIEST..today) { "请选择有效的消费日期" }
        return date
    }

    fun reconnectListener() {
        if (listenerAllowed() && !app.capture.connected) {
            NotificationListenerService.requestRebind(listener)
        }
    }

    private fun listenerAllowed(): Boolean {
        if (Build.VERSION.SDK_INT >= 27) return notifications.isNotificationListenerAccessGranted(listener)
        return Settings.Secure.getString(activity.contentResolver, "enabled_notification_listeners").orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == listener }
    }

    private fun openBudgetPermission() {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            val prefs = activity.getSharedPreferences("notification_permission", Context.MODE_PRIVATE)
            if (activity.shouldShowRequestPermissionRationale(permission) || !prefs.getBoolean("requested", false)) {
                prefs.edit().putBoolean("requested", true).apply()
                activity.requestPermissions(arrayOf(permission), 10)
                return
            }
        }
        val intent = if (notifications.areNotificationsEnabled()) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, BudgetAlerts.CHANNEL)
        } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        activity.startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
    }

    companion object {
        private val EARLIEST = LocalDate.of(1970, 1, 2)
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
        private val CAPTURE_TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm")
        private val UI_ACTIONS = setOf("access", "budgetPermission", "copyText", "exit")
        private val DATABASE_ACTIONS = setOf("saveRemoteDatabase", "disconnectRemoteDatabase")
    }
}
