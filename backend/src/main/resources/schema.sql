CREATE TABLE IF NOT EXISTS ledger_expense (
    id uuid PRIMARY KEY,
    sync_sequence bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    amount_cents bigint NOT NULL CHECK (amount_cents BETWEEN 1 AND 9999999999),
    merchant varchar(120) NOT NULL CHECK (length(merchant) > 0),
    source varchar(8) NOT NULL CHECK (source IN ('WECHAT', 'ALIPAY', 'MANUAL')),
    occurred_at bigint NOT NULL CHECK (occurred_at BETWEEN 1 AND 253402300799999)
);

ALTER TABLE ledger_expense
    ADD COLUMN IF NOT EXISTS note varchar(120) DEFAULT '',
    DROP CONSTRAINT IF EXISTS ledger_expense_merchant_check,
    ALTER COLUMN amount_cents DROP NOT NULL,
    ALTER COLUMN merchant DROP NOT NULL,
    ALTER COLUMN source DROP NOT NULL,
    ALTER COLUMN occurred_at DROP NOT NULL;

CREATE TABLE IF NOT EXISTS ledger_applied_change (
    change_id uuid PRIMARY KEY,
    expense_id uuid NOT NULL
);
