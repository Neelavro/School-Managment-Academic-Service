-- ============================================================================
-- Region settings (uk-full-system, 2026-12-02)
-- ============================================================================
-- The single system_settings row now also says how the school's country works.
-- Every column is NULL by default. NULL means "use the country preset", and a
-- NULL country means Bangladesh, so an existing school behaves exactly as before.
--
-- country_code          ISO 3166 alpha-2: BD (default) or GB; picks the preset
-- currency_code         ISO 4217, e.g. BDT, GBP
-- currency_symbol       e.g. ৳, £
-- number_locale         BCP 47 tag for number/date formatting, e.g. en-IN, en-GB
-- phone_country_code    dialling code without +, e.g. 880, 44
-- time_zone             IANA zone, e.g. Asia/Dhaka, Europe/London
-- gpa_label             what the overall result is called, e.g. GPA, Average Point Score
-- show_positions        class/section positions and merit list on (1) or off (0)
-- fourth_subject        Bangladesh 4th-subject rule shown (1) or hidden (0)
-- conduct_boxes         Moral & Behaviour / Co-Curricular tick boxes on progress reports
-- class_label           what a class is called, e.g. Class, Year
-- section_label         what a section is called, e.g. Section, Form
-- class_teacher_label   e.g. Class Teacher, Form Tutor
--
-- Idempotent: safe to re-run.
-- ============================================================================

DROP PROCEDURE IF EXISTS add_region_col;
DELIMITER //
CREATE PROCEDURE add_region_col(IN col VARCHAR(64), IN def VARCHAR(128))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_settings' AND COLUMN_NAME = col) THEN
    SET @sql := CONCAT('ALTER TABLE system_settings ADD COLUMN ', col, ' ', def);
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
  END IF;
END //
DELIMITER ;

CALL add_region_col('country_code',        'VARCHAR(2)  NULL');
CALL add_region_col('currency_code',       'VARCHAR(3)  NULL');
CALL add_region_col('currency_symbol',     'VARCHAR(8)  NULL');
CALL add_region_col('number_locale',       'VARCHAR(16) NULL');
CALL add_region_col('phone_country_code',  'VARCHAR(6)  NULL');
CALL add_region_col('time_zone',           'VARCHAR(64) NULL');
CALL add_region_col('gpa_label',           'VARCHAR(40) NULL');
CALL add_region_col('show_positions',      'BIT(1)      NULL');
CALL add_region_col('fourth_subject',      'BIT(1)      NULL');
CALL add_region_col('conduct_boxes',       'BIT(1)      NULL');
CALL add_region_col('class_label',         'VARCHAR(40) NULL');
CALL add_region_col('section_label',       'VARCHAR(40) NULL');
CALL add_region_col('class_teacher_label', 'VARCHAR(40) NULL');

DROP PROCEDURE add_region_col;
