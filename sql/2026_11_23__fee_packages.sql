-- ============================================================================
-- Fee packages (user, 2026-11-23)
-- ============================================================================
-- student_status.is_active   statuses are set up in Institute Setup → Student Status;
--                            one in use is deactivated, never deleted.
-- fee_packages               what gets billed: Students (Monthly / Yearly / One-time / Exam)
--                            or Others (Monthly / One-time). Prices and the late fee live here,
--                            not on fee categories any more.
-- fee_package_status         which Student statuses a student package is limited to
--                            (no rows = all students).
-- fee_package_lines          one category per line; all_classes_amount set = same price for
--                            every class, else per-class prices below.
-- fee_package_line_prices    per-class prices of a line.
-- invoices.*                 a slip now says what it is (MONTHLY / YEARLY / ONE_TIME / EXAM /
--                            EXTRA) and carries its own late fee rule.
-- other_receipts(+_lines)    money from anyone who isn't a student (no slip, paid on the spot).
--
-- fee_categories.is_recurring / is_late_fee stay in the table but are no longer used.
-- Existing invoices become MONTHLY and keep their old late fee behaviour.
--
-- Idempotent — safe to re-run (MySQL 8).
-- ============================================================================

DROP PROCEDURE IF EXISTS add_col_if_missing;
DELIMITER //
CREATE PROCEDURE add_col_if_missing(IN t VARCHAR(64), IN c VARCHAR(64), IN ddl TEXT)
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE() AND table_name = t AND column_name = c) THEN
        SET @s = CONCAT('ALTER TABLE ', t, ' ADD COLUMN ', ddl);
        PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
    END IF;
END //
DELIMITER ;

CALL add_col_if_missing('student_status', 'is_active', 'is_active TINYINT(1) NOT NULL DEFAULT 1');

CREATE TABLE IF NOT EXISTS fee_packages (
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    name                 VARCHAR(150)  NOT NULL,
    audience             VARCHAR(20)   NOT NULL,          -- STUDENTS | OTHERS
    billing_type         VARCHAR(20)   NOT NULL,          -- MONTHLY | YEARLY | ONE_TIME | EXAM
    exam_routine_id      INT           NULL,
    late_fee_enabled     TINYINT(1)    NOT NULL DEFAULT 0,
    late_fee_category_id BIGINT        NULL,
    late_fee_amount      DECIMAL(15,2) NULL,
    late_fee_unit        VARCHAR(10)   NULL,              -- DAY | MONTH
    payment_day          INT           NULL,              -- MONTHLY: last day of payment in the month
    last_payment_date    DATE          NULL,              -- YEARLY / ONE_TIME / EXAM
    is_active            TINYINT(1)    NOT NULL DEFAULT 1,
    created_at           DATETIME      NULL,
    updated_at           DATETIME      NULL,
    CONSTRAINT uq_fee_package_name UNIQUE (name)
);

CREATE TABLE IF NOT EXISTS fee_package_status (
    package_id        BIGINT NOT NULL,
    student_status_id INT    NOT NULL,
    PRIMARY KEY (package_id, student_status_id),
    CONSTRAINT fk_fps_package FOREIGN KEY (package_id) REFERENCES fee_packages(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS fee_package_lines (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    package_id         BIGINT        NOT NULL,
    fee_category_id    BIGINT        NOT NULL,
    all_classes_amount DECIMAL(15,2) NULL,
    sort_order         INT           NOT NULL DEFAULT 0,
    CONSTRAINT fk_fpl_package FOREIGN KEY (package_id) REFERENCES fee_packages(id) ON DELETE CASCADE,
    CONSTRAINT fk_fpl_category FOREIGN KEY (fee_category_id) REFERENCES fee_categories(id)
);

CREATE TABLE IF NOT EXISTS fee_package_line_prices (
    line_id  BIGINT        NOT NULL,
    class_id INT           NOT NULL,
    amount   DECIMAL(15,2) NOT NULL,
    PRIMARY KEY (line_id, class_id),
    CONSTRAINT fk_fplp_line FOREIGN KEY (line_id) REFERENCES fee_package_lines(id) ON DELETE CASCADE
);

CALL add_col_if_missing('invoices', 'billing_type',         'billing_type VARCHAR(20) NOT NULL DEFAULT ''MONTHLY''');
CALL add_col_if_missing('invoices', 'title',                'title VARCHAR(255) NULL');
CALL add_col_if_missing('invoices', 'package_id',           'package_id BIGINT NULL');
CALL add_col_if_missing('invoices', 'exam_routine_id',      'exam_routine_id INT NULL');
CALL add_col_if_missing('invoices', 'academic_year_id',     'academic_year_id INT NULL');
CALL add_col_if_missing('invoices', 'late_fee_rate',        'late_fee_rate DECIMAL(15,2) NULL');
CALL add_col_if_missing('invoices', 'late_fee_unit',        'late_fee_unit VARCHAR(10) NULL');
CALL add_col_if_missing('invoices', 'late_fee_category_id', 'late_fee_category_id BIGINT NULL');
CALL add_col_if_missing('invoice_lines', 'package_id',      'package_id BIGINT NULL');

CREATE TABLE IF NOT EXISTS other_receipts (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    receipt_number   VARCHAR(64)   NOT NULL,
    payer_name       VARCHAR(255)  NOT NULL,
    payer_phone      VARCHAR(50)   NULL,
    package_id       BIGINT        NULL,
    receipt_date     DATE          NOT NULL,
    total_amount     DECIMAL(15,2) NOT NULL,
    note             VARCHAR(500)  NULL,
    journal_entry_id BIGINT        NULL,
    is_cancelled     TINYINT(1)    NOT NULL DEFAULT 0,
    received_by      VARCHAR(100)  NULL,
    created_at       DATETIME      NULL,
    CONSTRAINT uq_other_receipt_number UNIQUE (receipt_number)
);

CREATE TABLE IF NOT EXISTS other_receipt_lines (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    receipt_id        BIGINT        NOT NULL,
    fee_category_id   BIGINT        NOT NULL,
    fee_category_name VARCHAR(255)  NOT NULL,
    income_ledger_id  BIGINT        NOT NULL,
    amount            DECIMAL(15,2) NOT NULL,
    CONSTRAINT fk_orl_receipt FOREIGN KEY (receipt_id) REFERENCES other_receipts(id) ON DELETE CASCADE
);

-- Speeds up "already billed?" checks for yearly / one-time / exam slips.
SET @has_idx = (SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'invoices' AND index_name = 'idx_invoice_type_enr');
SET @s = IF(@has_idx = 0, 'CREATE INDEX idx_invoice_type_enr ON invoices (billing_type, enrollment_id, status)', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

DROP PROCEDURE add_col_if_missing;
