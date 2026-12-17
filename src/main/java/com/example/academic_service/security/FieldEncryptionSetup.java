package com.example.academic_service.security;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Loads the field-encryption key, then encrypts whatever is still plain text in the encrypted columns
 * (rows from before the key was set). Safe to run on every start: finished rows are skipped.
 * Needs sql/2026_12_17__security.sql first, because encrypted values are longer.
 */
@Slf4j
@Component
public class FieldEncryptionSetup {

    /** Every column whose entity field uses {@link EncryptedString}. */
    static final Map<String, List<String>> COLUMNS = Map.of(
            "staff", List.of("national_id", "birth_reg_number", "bank_account_number", "bank_routing_number", "e_tin"),
            "staff_dependent", List.of("nid_number"),
            "admission_application", List.of("birth_certificate_no", "father_nid", "mother_nid"));

    private final JdbcTemplate jdbc;
    private final String key;

    public FieldEncryptionSetup(JdbcTemplate jdbc, @Value("${data.encryption.key:}") String key) {
        this.jdbc = jdbc;
        this.key = key;
    }

    @PostConstruct
    void loadKey() {
        FieldCipher.configure(key);
        if (!FieldCipher.enabled()) log.warn("DATA_ENCRYPTION_KEY is not set: ID and bank numbers are stored as plain text");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void encryptExistingRows() {
        if (!FieldCipher.enabled()) return;
        COLUMNS.forEach((table, columns) -> columns.forEach(column -> encryptColumn(table, column)));
    }

    private void encryptColumn(String table, String column) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, " + column + " AS v FROM " + table
                + " WHERE " + column + " IS NOT NULL AND " + column + " <> '' AND " + column + " NOT LIKE '" + FieldCipher.PREFIX + "%'");
        for (Map<String, Object> row : rows) {
            String plain = (String) row.get("v");
            // "AND column = plain": never overwrites a value somebody changed in the meantime.
            jdbc.update("UPDATE " + table + " SET " + column + " = ? WHERE id = ? AND " + column + " = ?",
                    FieldCipher.encrypt(plain), row.get("id"), plain);
        }
        if (!rows.isEmpty()) log.info("Encrypted {} existing values in {}.{}", rows.size(), table, column);
    }
}
