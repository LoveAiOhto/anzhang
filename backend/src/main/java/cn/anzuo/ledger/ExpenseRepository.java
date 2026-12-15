package cn.anzuo.ledger;

import cn.anzuo.ledger.SyncController.Change;
import cn.anzuo.ledger.SyncController.ChangePage;
import cn.anzuo.ledger.SyncController.ChangeRequest;
import cn.anzuo.ledger.SyncController.Expense;
import cn.anzuo.ledger.SyncController.ExpenseDetails;
import cn.anzuo.ledger.SyncController.ExpenseRecord;
import cn.anzuo.ledger.SyncController.Source;
import cn.anzuo.ledger.SyncController.SyncPage;
import cn.anzuo.ledger.SyncController.SyncRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
class ExpenseRepository {
    private static final String SELECT_RECORDS = """
            SELECT id, sync_sequence, amount_cents, merchant, note, source, occurred_at
            FROM ledger_expense
            """;
    private static final String INSERT_EXPENSE = """
            INSERT INTO ledger_expense (id, amount_cents, merchant, note, source, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    ExpenseRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    @Transactional
    public SyncPage sync(SyncRequest request) {
        if (!request.expenses().isEmpty()) {
            lockWrites();
            jdbc.batchUpdate("""
                    INSERT INTO ledger_expense (id, amount_cents, merchant, source, occurred_at)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (id) DO NOTHING
                    """, request.expenses(), SyncController.PAGE_SIZE, (statement, expense) -> {
                statement.setObject(1, expense.id());
                statement.setLong(2, expense.amountCents());
                statement.setString(3, expense.merchant());
                statement.setString(4, expense.source().name());
                statement.setLong(5, expense.occurredAt());
            });
        }

        List<SequencedExpense> rows = jdbc.query("""
                SELECT sync_sequence, id, amount_cents,
                       COALESCE(NULLIF(merchant, ''), '未提供商户') AS merchant, source, occurred_at
                FROM ledger_expense
                WHERE sync_sequence > ? AND amount_cents IS NOT NULL
                ORDER BY sync_sequence
                LIMIT ?
                """, (row, index) -> new SequencedExpense(row.getLong("sync_sequence"),
                new Expense(row.getObject("id", UUID.class), row.getLong("amount_cents"),
                        row.getString("merchant"), Source.valueOf(row.getString("source")),
                        row.getLong("occurred_at"))), request.after(), SyncController.PAGE_SIZE + 1);

        int count = Math.min(rows.size(), SyncController.PAGE_SIZE);
        long nextCursor = count == 0 ? request.after() : rows.get(count - 1).sequence();
        return new SyncPage(nextCursor, rows.size() > count,
                rows.subList(0, count).stream().map(SequencedExpense::expense).toList());
    }

    @Transactional
    public ChangePage syncChanges(ChangeRequest request) {
        List<ExpenseRecord> acknowledged = List.of();
        if (!request.changes().isEmpty()) {
            lockWrites();
            request.changes().forEach(this::apply);
            List<UUID> ids = request.changes().stream().map(Change::id).distinct().toList();
            Map<UUID, ExpenseRecord> latest = namedJdbc.query(SELECT_RECORDS + "WHERE id IN (:ids)",
                            Map.of("ids", ids), (row, index) -> readRecord(row))
                    .stream().collect(Collectors.toMap(ExpenseRecord::id, Function.identity()));
            acknowledged = request.changes().stream().map(change -> latest.get(change.id())).toList();
        }

        List<ExpenseRecord> records = jdbc.query(SELECT_RECORDS + """
                WHERE sync_sequence > ?
                ORDER BY sync_sequence
                LIMIT ?
                """, (row, index) -> readRecord(row), request.after(), SyncController.PAGE_SIZE + 1);
        int count = Math.min(records.size(), SyncController.PAGE_SIZE);
        long next = count == 0 ? request.after() : records.get(count - 1).sequence();
        return new ChangePage(next, records.size() > count, records.subList(0, count), acknowledged);
    }

    private void lockWrites() {
        // Serialize writes so a sync cursor never advances past an uncommitted change.
        jdbc.execute("SELECT pg_advisory_xact_lock(946214701)");
    }

    private void apply(Change change) {
        int inserted = jdbc.update("""
                INSERT INTO ledger_applied_change (change_id, expense_id) VALUES (?, ?)
                ON CONFLICT (change_id) DO NOTHING
                """, change.changeId(), change.id());
        if (inserted == 0) {
            UUID existing = jdbc.queryForObject("SELECT expense_id FROM ledger_applied_change WHERE change_id = ?",
                    UUID.class, change.changeId());
            if (!change.id().equals(existing)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "changeId already used for another expense");
            }
            return;
        }

        switch (change.operation()) {
            case CREATE -> writeExpense(change, "ON CONFLICT (id) DO NOTHING");
            case EDIT -> writeExpense(change, """
                    ON CONFLICT (id) DO UPDATE SET
                        amount_cents = EXCLUDED.amount_cents, merchant = EXCLUDED.merchant, note = EXCLUDED.note,
                        source = EXCLUDED.source, occurred_at = EXCLUDED.occurred_at, sync_sequence = DEFAULT
                    WHERE ledger_expense.amount_cents IS NOT NULL
                    """);
            case DELETE -> jdbc.update("""
                    INSERT INTO ledger_expense (id, amount_cents, merchant, note, source, occurred_at)
                    VALUES (?, NULL, NULL, NULL, NULL, NULL)
                    ON CONFLICT (id) DO UPDATE SET
                        amount_cents = NULL, merchant = NULL, note = NULL, source = NULL,
                        occurred_at = NULL, sync_sequence = DEFAULT
                    WHERE ledger_expense.amount_cents IS NOT NULL
                    """, change.id());
        }
    }

    private void writeExpense(Change change, String conflictSql) {
        ExpenseDetails details = change.expense();
        jdbc.update(INSERT_EXPENSE + conflictSql, change.id(), details.amountCents(), details.merchant(),
                details.note(), details.source().name(), details.occurredAt());
    }

    private static ExpenseRecord readRecord(ResultSet row) throws SQLException {
        Long amount = row.getObject("amount_cents", Long.class);
        ExpenseDetails expense = amount == null ? null : new ExpenseDetails(amount, row.getString("merchant"),
                row.getString("note"), Source.valueOf(row.getString("source")), row.getLong("occurred_at"));
        return new ExpenseRecord(row.getObject("id", UUID.class), row.getLong("sync_sequence"), expense);
    }

    private record SequencedExpense(long sequence, Expense expense) {}
}
