-- ============================================================================
-- Security and data protection (uk-full-system, 2026-12-17). Run BEFORE the new backend starts.
-- ============================================================================
-- 1. Encrypted values (enc:v1:<base64>) are longer than the ID and bank numbers they replace.
--    The backend encrypts the existing rows itself on its first start with DATA_ENCRYPTION_KEY set.
ALTER TABLE staff
  MODIFY national_id VARCHAR(255) NULL,
  MODIFY birth_reg_number VARCHAR(255) NULL,
  MODIFY bank_account_number VARCHAR(255) NULL,
  MODIFY bank_routing_number VARCHAR(255) NULL,
  MODIFY e_tin VARCHAR(255) NULL;
ALTER TABLE staff_dependent MODIFY nid_number VARCHAR(255) NULL;
ALTER TABLE admission_application
  MODIFY birth_certificate_no VARCHAR(255) NULL,
  MODIFY father_nid VARCHAR(255) NOT NULL,
  MODIFY mother_nid VARCHAR(255) NOT NULL;

-- 2. How many years a former student's personal data is kept. NULL = not chosen, nothing is ever due.
ALTER TABLE system_settings ADD COLUMN data_retention_years INT NULL;
