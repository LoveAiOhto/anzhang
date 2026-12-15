package cn.anzuo.ledger

import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.util.Locale
import java.util.Properties
import javax.net.ssl.SSLException

internal object RemoteDatabase {
    const val PAGE_SIZE = 100
    private const val DEFAULT_DATABASE = "anzuo"

    data class ExpenseRecord(val id: String, val sequence: Long, val expense: Expense?)
    data class Page(
        val nextCursor: Long,
        val hasMore: Boolean,
        val records: List<ExpenseRecord>,
        val acknowledged: List<ExpenseRecord>,
    )

    enum class Type(val label: String, val scheme: String, val defaultPort: Int, val driver: String) {
        POSTGRESQL("PostgreSQL", "postgresql", 5432, "org.postgresql.Driver"),
        MYSQL("MySQL", "mysql", 3306, "com.mysql.cj.jdbc.Driver"),
    }

    data class Options(
        val type: Type,
        val host: String,
        val port: Int,
        val database: String,
        val username: String,
        val tls: Boolean,
    ) {
        init {
            require(port in 1..65535) { "请输入 1 到 65535 之间的端口" }
            val address = try {
                URI("tcp", null, host.removeSurrounding("[", "]"), port, null, null, null)
            } catch (_: URISyntaxException) {
                null
            }
            require(host.length in 1..253 && address?.host != null) { "请输入有效的数据库主机名或 IP 地址" }
            require(database.isNotBlank() && database.length <= 128 && database.none(Char::isISOControl)) {
                "请输入有效的数据库名称"
            }
            require(username.isNotBlank() && username.length <= 128 && username.none(Char::isISOControl)) {
                "请输入有效的数据库用户名"
            }
        }

        fun encode(): String = JSONObject().put("type", type.name).put("host", host).put("port", port)
            .put("database", database).put("username", username).put("tls", tls).toString()

        val authority: String
            get() = if (host.contains(':') && !host.startsWith('[')) "[$host]:$port" else "$host:$port"

        fun connectionAddress(): String {
            val address = authority + "/" + encodeDatabase(database)
            return address + when (type) {
                Type.POSTGRESQL -> if (tls) "?sslmode=verify-full" else ""
                Type.MYSQL -> if (tls) "" else "?sslMode=DISABLED"
            }
        }

        fun sameTarget(other: Options): Boolean = type == other.type && host.equals(other.host, ignoreCase = true) &&
            port == other.port && database == other.database

        companion object {
            fun fromConnection(type: Type, value: String, username: String): Options {
                val text = value.trim().removePrefix("jdbc:")
                require(text.length in 1..1024) { "请输入数据库连接地址" }
                val uri = try {
                    URI(if (text.contains("://")) text else type.scheme + "://" + text)
                } catch (_: URISyntaxException) {
                    throw IllegalArgumentException("请输入有效的数据库地址，例如 主机:端口/库名")
                }
                val scheme = uri.scheme.orEmpty().lowercase(Locale.ROOT)
                require(scheme == type.scheme || (type == Type.POSTGRESQL && scheme == "postgres")) {
                    "连接地址与选择的数据库类型不匹配"
                }
                val host = requireNotNull(uri.host) { "连接地址缺少有效的主机名或 IP 地址" }
                require(uri.rawUserInfo == null && uri.rawFragment == null) { "请在单独的输入框填写用户名和密码" }
                require(!uri.rawPath.orEmpty().removePrefix("/").contains('/')) { "连接地址只能指定一个数据库名" }
                val database = uri.path.orEmpty().removePrefix("/").ifEmpty { DEFAULT_DATABASE }
                val port = if (uri.port == -1) type.defaultPort else uri.port
                val tls = when (uri.rawQuery.orEmpty().lowercase(Locale.ROOT)) {
                    "" -> type == Type.MYSQL
                    "sslmode=verify-full", "sslmode=verify_identity" -> true
                    "sslmode=disable", "sslmode=disabled", "usessl=false" -> false
                    else -> throw IllegalArgumentException("连接地址含有不支持的参数，请填写主机、端口和库名")
                }
                return Options(type, host.lowercase(Locale.ROOT), port, database, username, tls)
            }

            fun parse(value: String): Options? {
                if (value.isEmpty()) return null
                return try {
                    val json = JSONObject(value)
                    val type = Type.valueOf(json.getString("type"))
                    Options(type, json.getString("host"), json.optInt("port", type.defaultPort),
                        json.getString("database"), json.getString("username"), json.optBoolean("tls", true))
                } catch (_: JSONException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        }
    }

    fun sync(options: Options, password: String, upload: LedgerStore.Upload): Page =
        connect(options, password).use { connection ->
            initializeSchema(connection, options.type)
            connection.autoCommit = false
            try {
                val previous = connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT revision FROM anzuo_expense_sync WHERE id = 1 FOR UPDATE").use {
                        if (!it.next()) throw SQLException("Missing ledger synchronization state")
                        it.getLong(1)
                    }
                }
                // Existing rows from older installations have no version until the first direct sync.
                var revision = if (previous == 0L) indexExistingExpenses(connection) else previous
                val acknowledged = upload.changes.map { change ->
                    val old = findRecord(connection, change.id)
                    if (hasReceipt(connection, change.changeId)) {
                        requireNotNull(old)
                    } else {
                        val expense = change.expense
                        val record = when {
                            old != null && (old.expense == null || change.operation == LedgerStore.Operation.CREATE) -> old
                            else -> {
                                writeExpense(connection, change, old?.expense)
                                recordVersion(connection, change.id, ++revision, old != null)
                                ExpenseRecord(change.id, revision, expense)
                            }
                        }
                        connection.prepareStatement("INSERT INTO anzuo_expense_receipt (id) VALUES (?)").use {
                            it.setString(1, change.changeId)
                            it.executeUpdate()
                        }
                        record
                    }
                }
                if (revision != previous) {
                    connection.prepareStatement("UPDATE anzuo_expense_sync SET revision = ? WHERE id = 1").use {
                        it.setLong(1, revision)
                        it.executeUpdate()
                    }
                }
                val page = readPage(connection, upload.cursor, acknowledged)
                connection.commit()
                page
            } catch (failure: Exception) {
                try {
                    connection.rollback()
                } catch (rollback: SQLException) {
                    failure.addSuppressed(rollback)
                }
                throw failure
            }
        }

    fun prepare(options: Options, password: String) {
        val connection = try {
            connect(options, password)
        } catch (failure: SQLException) {
            if (failure.errorCode != 1049 && failure.sqlState != "3D000") throw failure
            createDatabase(options, password)
            connect(options, password)
        }
        connection.use { initializeSchema(it, options.type) }
    }

    fun restore(options: Options, password: String, after: Long, apply: (Long, Page) -> Unit) {
        connect(options, password).use { connection ->
            connection.isReadOnly = true
            connection.transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ
            connection.autoCommit = false
            var cursor = after
            while (true) {
                val page = readPage(connection, cursor)
                apply(cursor, page)
                if (!page.hasMore) break
                cursor = page.nextCursor
            }
            connection.commit()
        }
    }

    fun describe(failure: SQLException): String = when {
        failure.sqlState == "IM003" -> "Android 数据库驱动加载失败"
        generateSequence<Throwable>(failure) { it.cause }.any { it is SSLException } ->
            "无法验证数据库的 TLS 连接，请检查证书和主机名"
        failure.errorCode == 1045 || failure.sqlState.orEmpty().startsWith("28") -> "数据库用户名或密码无效"
        failure.errorCode == 1049 || failure.sqlState == "3D000" -> "找不到指定的数据库"
        failure.sqlState == "AZ001" -> "无法创建指定的数据库，请检查账号的建库权限"
        failure.sqlState.orEmpty().startsWith("42") -> "无法访问账单表，请检查数据库账号权限"
        else -> "无法连接数据库，请检查网络、地址、端口和权限"
    }

    private fun connect(options: Options, password: String, database: String = options.database): Connection {
        try {
            Class.forName(options.type.driver)
        } catch (failure: ClassNotFoundException) {
            throw SQLException("Database driver not found", "IM003", failure)
        } catch (failure: LinkageError) {
            throw SQLException("Database driver not available", "IM003", failure)
        }
        val properties = Properties().apply {
            setProperty("user", options.username)
            setProperty("password", password)
        }
        when (options.type) {
            Type.POSTGRESQL -> {
                properties.setProperty("connectTimeout", "4")
                properties.setProperty("socketTimeout", "8")
                properties.setProperty("loginTimeout", "5")
                properties.setProperty("sslmode", if (options.tls) "verify-full" else "disable")
                properties.setProperty("sslfactory", "org.postgresql.ssl.DefaultJavaSSLFactory")
            }
            Type.MYSQL -> {
                properties.setProperty("connectTimeout", "4000")
                properties.setProperty("socketTimeout", "8000")
                properties.setProperty("sslMode", if (options.tls) "VERIFY_IDENTITY" else "DISABLED")
                properties.setProperty("characterEncoding", "UTF-8")
                properties.setProperty("connectionTimeZone", "UTC")
                properties.setProperty("allowPublicKeyRetrieval", (!options.tls).toString())
            }
        }
        val url = "jdbc:" + options.type.scheme + "://" + options.authority + "/" + encodeDatabase(database)
        return try {
            DriverManager.getConnection(url, properties)
        } catch (failure: LinkageError) {
            throw SQLException("Database driver not available", "IM003", failure)
        }
    }

    private fun encodeDatabase(database: String): String = URLEncoder.encode(database, "UTF-8").replace("+", "%20")

    private fun createDatabase(options: Options, password: String) {
        val postgres = options.type == Type.POSTGRESQL
        val maintenanceDatabase = if (postgres) "postgres" else ""
        try {
            connect(options, password, maintenanceDatabase).use { connection ->
                connection.createStatement().use { statement ->
                    if (postgres) {
                        val maxLength = statement.executeQuery("SHOW max_identifier_length").use {
                            if (!it.next()) throw SQLException("Missing identifier length")
                            it.getInt(1)
                        }
                        require(options.database.toByteArray(Charsets.UTF_8).size <= maxLength) { "数据库名过长" }
                    }
                    val quote = if (postgres) "\"" else "\u0060"
                    val name = quote + options.database.replace(quote, quote + quote) + quote
                    statement.executeUpdate("CREATE DATABASE " + name)
                }
            }
        } catch (failure: SQLException) {
            if (failure.errorCode != 1007 && failure.sqlState != "42P04") {
                throw SQLException("Database creation failed", "AZ001", failure)
            }
        }
    }

    private fun initializeSchema(connection: Connection, type: Type) {
        val options = if (type == Type.MYSQL) " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4" else ""
        connection.createStatement().use { statement ->
            statement.executeUpdate(CREATE_EXPENSE + options)
            statement.executeUpdate(CREATE_VERSION + options)
            statement.executeUpdate(CREATE_RECEIPT + options)
            statement.executeUpdate(CREATE_SYNC + options)
            statement.executeUpdate(when (type) {
                Type.POSTGRESQL -> "INSERT INTO anzuo_expense_sync (id, revision) VALUES (1, 0) ON CONFLICT (id) DO NOTHING"
                Type.MYSQL -> "INSERT INTO anzuo_expense_sync (id, revision) VALUES (1, 0) ON DUPLICATE KEY UPDATE id = id"
            })
        }
    }

    private fun indexExistingExpenses(connection: Connection): Long {
        val ids = connection.createStatement().use { statement ->
            statement.executeQuery("SELECT id FROM anzuo_expense ORDER BY id").use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
        ids.forEachIndexed { index, id -> recordVersion(connection, id, index.toLong() + 1, exists = false) }
        return ids.size.toLong()
    }

    private fun writeExpense(connection: Connection, change: LedgerStore.Change, previous: Expense?) {
        val expense = change.expense
        if (expense == null) {
            connection.prepareStatement("DELETE FROM anzuo_expense WHERE id = ?").use {
                it.setString(1, change.id)
                it.executeUpdate()
            }
            return
        }
        connection.prepareStatement(if (previous == null) INSERT_EXPENSE else UPDATE_EXPENSE).use {
            it.setLong(1, expense.amountCents)
            it.setString(2, expense.merchant)
            it.setString(3, expense.note)
            it.setString(4, expense.source.name)
            it.setLong(5, expense.occurredAt)
            it.setLong(6, System.currentTimeMillis())
            it.setString(7, change.id)
            it.executeUpdate()
        }
    }

    private fun recordVersion(connection: Connection, id: String, revision: Long, exists: Boolean) {
        val sql = if (exists) "UPDATE anzuo_expense_version SET revision = ? WHERE id = ?"
        else "INSERT INTO anzuo_expense_version (revision, id) VALUES (?, ?)"
        connection.prepareStatement(sql).use {
            it.setLong(1, revision)
            it.setString(2, id)
            it.executeUpdate()
        }
    }

    private fun hasReceipt(connection: Connection, changeId: String): Boolean =
        connection.prepareStatement("SELECT id FROM anzuo_expense_receipt WHERE id = ?").use {
            it.setString(1, changeId)
            it.executeQuery().use(ResultSet::next)
        }

    private fun findRecord(connection: Connection, id: String): ExpenseRecord? =
        connection.prepareStatement("$RECORDS WHERE v.id = ?").use {
            it.setString(1, id)
            it.executeQuery().use { rows -> if (rows.next()) readRecord(rows) else null }
        }

    private fun readPage(connection: Connection, after: Long, acknowledged: List<ExpenseRecord> = emptyList()): Page {
        val records = readRecords(connection, after)
        val page = records.take(PAGE_SIZE)
        return Page(page.lastOrNull()?.sequence ?: after, records.size > page.size, page, acknowledged)
    }

    private fun readRecords(connection: Connection, after: Long): List<ExpenseRecord> =
        connection.prepareStatement("$RECORDS WHERE v.revision > ? ORDER BY v.revision LIMIT ?").use {
            it.setLong(1, after)
            it.setInt(2, PAGE_SIZE + 1)
            it.executeQuery().use { rows -> buildList { while (rows.next()) add(readRecord(rows)) } }
        }

    private fun readRecord(row: ResultSet): ExpenseRecord {
        val id = row.getString(1)
        val revision = row.getLong(2)
        val cents = row.getLong(3)
        val expense = if (row.wasNull()) null else {
            val source = Expense.Source.valueOf(row.getString(6))
            Expense(id, cents, Expense.merchantName(source, row.getString(4)), row.getString(5), source, row.getLong(7))
        }
        return ExpenseRecord(id, revision, expense)
    }

    private const val CREATE_EXPENSE = """
        CREATE TABLE IF NOT EXISTS anzuo_expense (
            id VARCHAR(36) PRIMARY KEY,
            amount_cents BIGINT NOT NULL,
            merchant VARCHAR(120) NOT NULL,
            note VARCHAR(120) NOT NULL,
            source VARCHAR(16) NOT NULL,
            occurred_at BIGINT NOT NULL,
            updated_at BIGINT NOT NULL
        )
    """
    private const val CREATE_VERSION = """
        CREATE TABLE IF NOT EXISTS anzuo_expense_version (
            id VARCHAR(36) PRIMARY KEY,
            revision BIGINT NOT NULL UNIQUE
        )
    """
    private const val CREATE_RECEIPT = """
        CREATE TABLE IF NOT EXISTS anzuo_expense_receipt (id VARCHAR(36) PRIMARY KEY)
    """
    private const val CREATE_SYNC = """
        CREATE TABLE IF NOT EXISTS anzuo_expense_sync (id SMALLINT PRIMARY KEY, revision BIGINT NOT NULL)
    """
    private const val INSERT_EXPENSE = """
        INSERT INTO anzuo_expense
            (amount_cents, merchant, note, source, occurred_at, updated_at, id)
        VALUES (?, ?, ?, ?, ?, ?, ?)
    """
    private const val UPDATE_EXPENSE = """
        UPDATE anzuo_expense SET amount_cents = ?, merchant = ?, note = ?, source = ?,
            occurred_at = ?, updated_at = ? WHERE id = ?
    """
    private const val RECORDS = """
        SELECT v.id, v.revision, e.amount_cents, e.merchant, e.note, e.source, e.occurred_at
        FROM anzuo_expense_version v LEFT JOIN anzuo_expense e ON e.id = v.id
    """
}
