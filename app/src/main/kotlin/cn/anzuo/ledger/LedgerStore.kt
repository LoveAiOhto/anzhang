package cn.anzuo.ledger

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal class LedgerStore(context: Context) : SQLiteOpenHelper(context, "ledger.db", null, 4) {
    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE expense (
                id TEXT PRIMARY KEY NOT NULL,
                amount_cents INTEGER NOT NULL CHECK (amount_cents BETWEEN 1 AND 9999999999),
                merchant TEXT NOT NULL,
                note TEXT NOT NULL DEFAULT '',
                source TEXT NOT NULL,
                occurred_at INTEGER NOT NULL,
                server_sequence INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX expense_date ON expense (occurred_at DESC, id)")
        createSyncTables(db)
        db.execSQL("""
            CREATE TABLE sync_state (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                secret TEXT NOT NULL DEFAULT '',
                database_options TEXT NOT NULL DEFAULT '',
                generation INTEGER NOT NULL DEFAULT 0,
                cursor INTEGER NOT NULL DEFAULT 0,
                last_sync INTEGER NOT NULL DEFAULT 0,
                error TEXT NOT NULL DEFAULT ''
            )
        """.trimIndent())
        db.execSQL("INSERT INTO sync_state (id) VALUES (1)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE expense ADD COLUMN note TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE expense ADD COLUMN server_sequence INTEGER NOT NULL DEFAULT 0")
            createSyncTables(db)
            enqueueIds(db, "SELECT id FROM expense WHERE uploaded = 0", Operation.CREATE)
            db.execSQL("DROP INDEX IF EXISTS expense_upload")
            db.execSQL("UPDATE sync_state SET cursor = 0, last_sync = 0, error = '' WHERE id = 1")
        }
        if (oldVersion < 3) db.execSQL("ALTER TABLE sync_state ADD COLUMN database_options TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 4) {
            db.execSQL("UPDATE sync_state SET endpoint = ''")
            db.execSQL("""
                UPDATE sync_state
                SET secret = '', cursor = 0, last_sync = 0, error = '', generation = generation + 1
                WHERE database_options = ''
            """.trimIndent())
        }
    }

    fun insert(expense: Expense): Boolean = writableDatabase.transaction {
        if (exists("deleted_expense", expense.id) ||
            insertWithOnConflict("expense", null, expense.values(), SQLiteDatabase.CONFLICT_IGNORE) == -1L
        ) return@transaction false
        enqueue(this, expense.id, Operation.CREATE)
        true
    }

    fun update(expense: Expense): Boolean = edit(expense.id, expense.values())

    fun updateNote(id: String, note: String): Boolean {
        require(note.length <= 120)
        return edit(id, ContentValues().apply { put("note", note) })
    }

    private fun edit(id: String, values: ContentValues): Boolean = writableDatabase.transaction {
        if (update("expense", values, "id = ?", arrayOf(id)) != 1) return@transaction false
        enqueue(this, id, Operation.EDIT)
        true
    }

    fun delete(id: String): Boolean = writableDatabase.transaction {
        if (delete("expense", "id = ?", arrayOf(id)) != 1) return@transaction false
        rememberDeletion(this, id)
        enqueue(this, id, Operation.DELETE)
        true
    }

    fun expense(id: String): Expense? = readableDatabase.query(
        "expense", EXPENSE_COLUMNS, "id = ?", arrayOf(id), null, null, null
    ).use { if (it.moveToFirst()) readExpense(it) else null }

    fun bill(range: BillPeriod.DateRange, zone: ZoneId, limit: Int): Bill = readableDatabase.transaction {
        val args = range.bounds(zone)
        val (cents, count) = rawQuery(
            "SELECT COALESCE(SUM(amount_cents), 0), COUNT(*) FROM expense WHERE " + IN_RANGE, args
        ).use {
            it.moveToFirst()
            it.getLong(0) to it.getLong(1)
        }
        val entries = query("expense", EXPENSE_COLUMNS, IN_RANGE, args, null, null, "occurred_at DESC, id", limit.toString())
            .use { cursor -> buildList { while (cursor.moveToNext()) add(readExpense(cursor)) } }
        Bill(cents, count, entries)
    }

    fun totalForDay(day: LocalDate, zone: ZoneId): Long = readableDatabase.rawQuery(
        "SELECT COALESCE(SUM(amount_cents), 0) FROM expense WHERE " + IN_RANGE,
        BillPeriod.DAY.containing(day).bounds(zone)
    ).use { it.moveToFirst(); it.getLong(0) }

    fun dailyTotals(start: LocalDate, days: Int, zone: ZoneId): LongArray {
        val totals = LongArray(days)
        val range = BillPeriod.DateRange(start, start.plusDays(days.toLong()))
        readableDatabase.rawQuery(
            "SELECT amount_cents, occurred_at FROM expense WHERE " + IN_RANGE, range.bounds(zone)
        ).use { rows ->
            while (rows.moveToNext()) {
                val date = java.time.Instant.ofEpochMilli(rows.getLong(1)).atZone(zone).toLocalDate()
                val index = (date.toEpochDay() - start.toEpochDay()).toInt()
                totals[index] += rows.getLong(0)
            }
        }
        return totals
    }

    fun pendingCount(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM expense_change", null).use {
        it.moveToFirst()
        it.getInt(0)
    }

    fun syncSummary(current: Connection = connection()): String {
        val database = current.database ?: return "本机 SQLite"
        if (current.error.isNotEmpty()) return "本机 SQLite · 远程数据库不可用"
        if (!current.configured) return "本机 SQLite"
        if (!current.connected) return "本机 SQLite · 正在迁移"
        return database.type.label + " 已连接"
    }

    fun connection(): Connection = connection(readableDatabase)

    private fun connection(db: SQLiteDatabase): Connection = db.rawQuery(
        "SELECT secret, generation, cursor, last_sync, error, database_options FROM sync_state WHERE id = 1", null
    ).use {
        it.moveToFirst()
        Connection(it.getString(0), it.getLong(1), it.getLong(2), it.getLong(3),
            it.getString(4), RemoteDatabase.Options.parse(it.getString(5)))
    }

    fun saveDatabaseConnection(database: RemoteDatabase.Options?, encryptedSecret: String = "", error: String = "") =
        writableDatabase.transaction {
            val old = connection(this)
            val values = ContentValues().apply {
                put("database_options", database?.encode().orEmpty())
                put("secret", encryptedSecret)
                put("generation", old.generation + 1)
                put("error", error)
                put("last_sync", 0)
            }
            if (database != null && encryptedSecret.isNotEmpty() &&
                (!old.configured || old.database?.sameTarget(database) != true)
            ) {
                values.put("cursor", 0)
                execSQL("UPDATE expense SET server_sequence = 0")
                enqueueIds(this, "SELECT id FROM expense WHERE id NOT IN (SELECT id FROM expense_change)", Operation.CREATE)
                enqueueIds(this, "SELECT id FROM deleted_expense WHERE id NOT IN (SELECT id FROM expense_change)", Operation.DELETE)
            }
            update("sync_state", values, "id = 1", null)
        }

    fun upload(generation: Long, size: Int): Upload? = readableDatabase.transaction {
        val current = connection(this)
        if (generation != current.generation) return@transaction null
        val changes = rawQuery("""
            SELECT c.id, e.amount_cents, e.merchant, e.note, e.source, e.occurred_at, c.change_id, c.operation
            FROM expense_change c LEFT JOIN expense e ON e.id = c.id
            ORDER BY c.rowid LIMIT ?
        """.trimIndent(), arrayOf(size.toString())).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val operation = Operation.valueOf(rows.getString(7))
                    val entry = if (operation == Operation.DELETE) null else readExpense(rows)
                    add(Change(rows.getString(6), rows.getString(0), operation, entry))
                }
            }
        }
        Upload(current.cursor, changes)
    }

    fun applyPage(generation: Long, upload: Upload, page: RemoteDatabase.Page): Boolean = writableDatabase.transaction {
        val current = connection(this)
        if (current.generation != generation || current.cursor != upload.cursor) return@transaction false
        for (change in upload.changes) {
            delete("expense_change", "id = ? AND change_id = ?", arrayOf(change.id, change.changeId))
        }
        page.acknowledged.forEach { applyRecord(this, it) }
        page.records.forEach { applyRecord(this, it) }
        val synced = !page.hasMore && !hasPendingChanges(this)
        update("sync_state", ContentValues().apply {
            put("cursor", page.nextCursor)
            if (synced) put("last_sync", System.currentTimeMillis())
            put("error", "")
        }, "id = 1", null)
        true
    }

    fun syncError(generation: Long, error: String) {
        writableDatabase.update("sync_state", ContentValues().apply { put("error", error) },
            "id = 1 AND generation = ?", arrayOf(generation.toString()))
    }

    private fun hasPendingChanges(db: SQLiteDatabase): Boolean =
        db.rawQuery("SELECT 1 FROM expense_change LIMIT 1", null).use { it.moveToFirst() }

    private fun applyRecord(db: SQLiteDatabase, record: RemoteDatabase.ExpenseRecord) {
        val id = record.id
        if (db.exists("expense_change", id)) return
        val expense = record.expense
        if (expense == null) {
            db.delete("expense", "id = ?", arrayOf(id))
            rememberDeletion(db, id)
        } else if (!db.exists("deleted_expense", id)) {
            val values = expense.values().apply { put("server_sequence", record.sequence) }
            // Acknowledgements may contain a more recent version than the current download page.
            db.update("expense", values, "id = ? AND server_sequence < ?", arrayOf(id, record.sequence.toString()))
            db.insertWithOnConflict("expense", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    private fun readExpense(row: Cursor): Expense {
        val source = Expense.Source.valueOf(row.getString(4))
        return Expense(row.getString(0), row.getLong(1), Expense.merchantName(source, row.getString(2)),
            row.getString(3), source, row.getLong(5))
    }

    private fun Expense.values() = ContentValues().apply {
        put("id", id)
        put("amount_cents", amountCents)
        put("merchant", merchant)
        put("note", note)
        put("source", source.name)
        put("occurred_at", occurredAt)
    }

    private fun createSyncTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE deleted_expense (id TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("""
            CREATE TABLE expense_change (
                id TEXT PRIMARY KEY NOT NULL,
                change_id TEXT NOT NULL,
                operation TEXT NOT NULL CHECK (operation IN ('CREATE', 'EDIT', 'DELETE'))
            )
        """.trimIndent())
    }

    private fun enqueueIds(db: SQLiteDatabase, query: String, operation: Operation) {
        val ids = db.rawQuery(query, null).use { rows ->
            buildList { while (rows.moveToNext()) add(rows.getString(0)) }
        }
        ids.forEach { enqueue(db, it, operation) }
    }

    private fun enqueue(db: SQLiteDatabase, id: String, operation: Operation) {
        db.replaceOrThrow("expense_change", null, ContentValues().apply {
            put("id", id)
            put("change_id", UUID.randomUUID().toString())
            put("operation", operation.name)
        })
    }

    private fun rememberDeletion(db: SQLiteDatabase, id: String) {
        db.execSQL("INSERT OR IGNORE INTO deleted_expense (id) VALUES (?)", arrayOf(id))
    }

    private fun SQLiteDatabase.exists(table: String, id: String): Boolean =
        query(table, arrayOf("id"), "id = ?", arrayOf(id), null, null, "1").use { it.moveToFirst() }

    private fun BillPeriod.DateRange.bounds(zone: ZoneId) =
        arrayOf(startMillis(zone).toString(), endMillis(zone).toString())

    private inline fun <T> SQLiteDatabase.transaction(block: SQLiteDatabase.() -> T): T {
        beginTransactionNonExclusive()
        try {
            return block().also { setTransactionSuccessful() }
        } finally {
            endTransaction()
        }
    }

    data class Bill(val cents: Long, val count: Long, val expenses: List<Expense>)
    data class Upload(val cursor: Long, val changes: List<Change>)
    data class Change(val changeId: String, val id: String, val operation: Operation, val expense: Expense?)
    enum class Operation { CREATE, EDIT, DELETE }
    data class Connection(
        val secret: String, val generation: Long,
        val cursor: Long, val lastSync: Long, val error: String, val database: RemoteDatabase.Options?,
    ) {
        val configured: Boolean get() = database != null && secret.isNotEmpty()
        val connected: Boolean get() = configured && lastSync > 0L && error.isEmpty()
    }

    companion object {
        private val EXPENSE_COLUMNS = arrayOf("id", "amount_cents", "merchant", "note", "source", "occurred_at")
        private const val IN_RANGE = "occurred_at >= ? AND occurred_at < ?"
    }
}
