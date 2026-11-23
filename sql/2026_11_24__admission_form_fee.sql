-- ============================================================================
-- Online admission form fee (user, 2026-11-23)
-- ============================================================================
-- A fee package can be for "Online admission form fee" (audience ADMISSION; one active at a
-- time, priced per class). The public form shows the fee for the class picked; the applicant pays
-- by bKash (QR + number set by the school) and types the bKash TrxID. The office verifies the
-- payment before the application can be approved; verifying records an Other Income receipt.
--
-- admission_fee_settings   one row: bKash number, QR image file, the account the money goes
--                          into, instructions shown on the form.
-- admission_application.*  the fee at submission, TrxID, sender number, payment status
--                          (NONE / SUBMITTED / VERIFIED / REJECTED), the receipt.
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

CREATE TABLE IF NOT EXISTS admission_fee_settings (
    id             INT PRIMARY KEY,
    bkash_number   VARCHAR(30)  NULL,
    qr_file        VARCHAR(255) NULL,
    account_id     BIGINT       NULL,
    instructions   VARCHAR(1000) NULL,
    updated_at     DATETIME     NULL
);
INSERT IGNORE INTO admission_fee_settings (id) VALUES (1);

CALL add_col_if_missing('admission_application', 'fee_amount',          'fee_amount DECIMAL(15,2) NULL');
CALL add_col_if_missing('admission_application', 'fee_package_id',      'fee_package_id BIGINT NULL');
CALL add_col_if_missing('admission_application', 'payment_trx_id',      'payment_trx_id VARCHAR(40) NULL');
CALL add_col_if_missing('admission_application', 'payment_sender',      'payment_sender VARCHAR(20) NULL');
CALL add_col_if_missing('admission_application', 'payment_status',      'payment_status VARCHAR(20) NOT NULL DEFAULT ''NONE''');
CALL add_col_if_missing('admission_application', 'payment_note',        'payment_note VARCHAR(500) NULL');
CALL add_col_if_missing('admission_application', 'payment_receipt_id',  'payment_receipt_id BIGINT NULL');
CALL add_col_if_missing('admission_application', 'payment_checked_by',  'payment_checked_by VARCHAR(100) NULL');
CALL add_col_if_missing('admission_application', 'payment_checked_at',  'payment_checked_at DATETIME NULL');

DROP PROCEDURE add_col_if_missing;
