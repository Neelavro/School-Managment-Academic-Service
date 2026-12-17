package com.example.academic_service.dataprotection;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Removes who a former student was, and keeps the figures: marks, attendance counts and money stay so old class
 * averages and the accounts still add up, but nothing says whose they were. It can't be undone.
 * Students who are still enrolled in an active year are refused.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentErasureService {

    public static final String ERASED_PREFIX = "ERASED-";

    /** JSON keys in stored results that say who the student is (studentName and studentSystemId are replaced instead). */
    private static final Set<String> IDENTITY_KEYS = Set.of(
            "studentNameBangla", "nameEnglish", "nameBangla", "fatherName", "motherName", "guardianName",
            "fatherPhone", "motherPhone", "guardianPhone", "phone", "dob", "dateOfBirth", "address", "imageUrl", "photoUrl");

    private final JdbcTemplate jdbc;

    public record StudentRow(Long id, String studentSystemId, String name, String lastYear, String lastClass, LocalDate leftOn,
                             boolean attending, boolean due) {}

    /** {@code years} is null while the school has not chosen how long to keep records; then nothing is ever due. */
    public record Retention(Integer years, List<StudentRow> due, int formerStudents) {}

    // ── Reading ───────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<StudentRow> search(String query) {
        String q = query == null ? "" : query.trim();
        if (q.length() < 2) return List.of();
        String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return load("AND (s.student_system_id LIKE ? OR s.name_english LIKE ? OR s.name_bangla LIKE ?) ORDER BY s.name_english LIMIT 20", like, like, like);
    }

    @Transactional(readOnly = true)
    public Retention retention() {
        List<StudentRow> former = load("ORDER BY s.name_english").stream().filter(r -> !r.attending()).toList();
        return new Retention(retentionYears(), former.stream().filter(StudentRow::due).toList(), former.size());
    }

    @Transactional
    public void setRetentionYears(Integer years) {
        if (years != null && (years < 1 || years > 50))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose between 1 and 50 years");
        jdbc.update("UPDATE system_settings SET data_retention_years = ?", years);
    }

    private Integer retentionYears() {
        List<Integer> v = jdbc.queryForList("SELECT data_retention_years FROM system_settings ORDER BY id LIMIT 1", Integer.class);
        return v.isEmpty() ? null : v.get(0);
    }

    private List<StudentRow> load(String tail, Object... args) {
        Integer years = retentionYears();
        LocalDate today = LocalDate.now();
        return jdbc.query("""
                SELECT s.id, s.student_system_id, s.name_english,
                       EXISTS (SELECT 1 FROM enrollment e JOIN academic_year y ON y.id = e.academic_year_id
                               WHERE e.student_system_id = s.student_system_id AND e.is_active = 1 AND y.is_active = 1 AND s.is_active = 1) AS attending,
                       (SELECT MAX(y.start_date) FROM enrollment e JOIN academic_year y ON y.id = e.academic_year_id
                        WHERE e.student_system_id = s.student_system_id) AS last_start,
                       (SELECT y.year_name FROM enrollment e JOIN academic_year y ON y.id = e.academic_year_id
                        WHERE e.student_system_id = s.student_system_id ORDER BY y.start_date DESC, e.id DESC LIMIT 1) AS last_year,
                       (SELECT c.name FROM enrollment e JOIN academic_year y ON y.id = e.academic_year_id JOIN class c ON c.id = e.class_id
                        WHERE e.student_system_id = s.student_system_id ORDER BY y.start_date DESC, e.id DESC LIMIT 1) AS last_class
                FROM student s
                WHERE (s.student_system_id IS NULL OR s.student_system_id NOT LIKE 'ERASED-%')
                """ + tail, (rs, i) -> {
            Date start = rs.getDate("last_start");
            LocalDate left = leftOn(start == null ? null : start.toLocalDate());
            boolean attending = rs.getBoolean("attending");
            return new StudentRow(rs.getLong("id"), rs.getString("student_system_id"), rs.getString("name_english"),
                    rs.getString("last_year"), rs.getString("last_class"), attending ? null : left, attending,
                    !attending && isDue(left, years, today));
        }, args);
    }

    /** Leaving dates aren't recorded, so a student counts as gone at the end of their last school year. */
    static LocalDate leftOn(LocalDate lastYearStart) {
        return lastYearStart == null ? null : lastYearStart.plusYears(1);
    }

    static boolean isDue(LocalDate leftOn, Integer years, LocalDate today) {
        return leftOn != null && years != null && !leftOn.plusYears(years).isAfter(today);
    }

    // ── Erasing ───────────────────────────────────────────────────────────────

    /** @param confirmId the student ID typed by the person doing it */
    @Transactional
    public void erase(Long id, String confirmId) {
        StudentRow row = require(id);
        if (confirmId == null || !confirmId.trim().equals(row.studentSystemId()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type the student ID exactly to confirm");
        erase(row);
    }

    /** Erases the listed students, all or none; each must be past the school's keeping time. */
    @Transactional
    public int eraseDue(List<Long> ids) {
        if (ids == null || ids.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose at least one student");
        List<Long> unique = ids.stream().distinct().toList();
        for (Long id : unique) {
            StudentRow row = require(id);
            if (!row.due()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, row.name() + " is not past the keeping time yet");
            erase(row);
        }
        return unique.size();
    }

    private StudentRow require(Long id) {
        return load("AND s.id = ?", id).stream().filter(r -> r.studentSystemId() != null).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Student not found"));
    }

    private void erase(StudentRow s) {
        if (s.attending())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, s.name() + " is still enrolled. Deactivate the enrollment first");
        long id = s.id();
        String sid = s.studentSystemId();
        String newSid = ERASED_PREFIX + id;
        List<String> files = new ArrayList<>(jdbc.queryForList("SELECT image_url FROM student_image WHERE student_id = ?", String.class, id));

        // Admission form (matched on name, so before the name goes) and the receipt for its fee.
        for (Map<String, Object> a : jdbc.queryForList("SELECT a.id, a.photo_url, a.payment_receipt_id FROM admission_application a "
                + StudentDataExportService.APPLICATION_MATCH, sid)) {
            files.add((String) a.get("photo_url"));
            if (a.get("payment_receipt_id") != null)
                jdbc.update("UPDATE other_receipts SET payer_name = 'Erased', payer_phone = NULL WHERE id = ?", a.get("payment_receipt_id"));
            jdbc.update("DELETE FROM admission_application WHERE id = ?", a.get("id"));
        }

        // Audit entries about this student: that something happened stays, who it was about goes.
        jdbc.update("""
                UPDATE audit_log SET description = CONCAT(action_type, ' on an erased student record'), before_value = NULL, after_value = NULL,
                       ip_address = IF(user_id IS NULL, NULL, ip_address), entity_id = IF(entity_type = 'Student', entity_id, NULL)
                WHERE (entity_type = 'Student' AND entity_id = ?)
                   OR INSTR(description, CONCAT('(', ?, ')')) > 0 OR INSTR(description, CONCAT('tudent ', ?)) > 0 OR INSTR(description, CONCAT('/', ?)) > 0""",
                String.valueOf(id), sid, sid, sid);
        if (s.name() != null && s.name().trim().length() > 4)
            jdbc.update("UPDATE audit_log SET description = REPLACE(description, ?, 'an erased student') WHERE INSTR(description, ?) > 0", s.name(), s.name());

        jdbc.update("""
                UPDATE payments p JOIN invoices i ON i.id = p.invoice_id JOIN enrollment e ON e.id = i.enrollment_id
                SET p.payer_name = NULL, p.payer_phone = NULL, p.payer_email = NULL, p.gateway_response = NULL, p.initiated_ip = NULL, p.initiated_by = NULL
                WHERE e.student_system_id = ?""", sid);
        jdbc.update("DELETE p FROM payment_failures p JOIN invoices i ON i.id = p.invoice_id JOIN enrollment e ON e.id = i.enrollment_id WHERE e.student_system_id = ?", sid);
        jdbc.update("UPDATE invoices i JOIN enrollment e ON e.id = i.enrollment_id SET i.notes = NULL WHERE e.student_system_id = ?", sid);

        // Stored results: the same figures without the names. Drafts of result updates are just removed.
        for (Map<String, Object> r : jdbc.queryForList("SELECT id, result_json, report_json FROM published_result WHERE student_system_id = ?", sid))
            jdbc.update("UPDATE published_result SET result_json = ?, report_json = ?, student_system_id = ? WHERE id = ?",
                    withoutIdentity((String) r.get("result_json"), newSid), withoutIdentity((String) r.get("report_json"), newSid), newSid, r.get("id"));
        jdbc.update("DELETE r FROM result_update_report r JOIN enrollment e ON e.id = r.enrollment_id WHERE e.student_system_id = ?", sid);
        jdbc.update("DELETE r FROM result_update_change r JOIN enrollment e ON e.id = r.enrollment_id WHERE e.student_system_id = ?", sid);

        // The student ID is a foreign key of enrollment: unlink, rename, link again.
        List<Long> enrollments = jdbc.queryForList("SELECT id FROM enrollment WHERE student_system_id = ?", Long.class, sid);
        jdbc.update("UPDATE enrollment SET student_system_id = NULL, is_active = 0 WHERE student_system_id = ?", sid);
        jdbc.update("""
                UPDATE student SET student_system_id = ?, name_english = 'Former student', name_bangla = NULL, class_roll = NULL,
                  father_name_bangla = NULL, father_name_english = NULL, father_occupation = NULL, father_phone = NULL, father_monthly_salary = NULL,
                  mother_name_bangla = NULL, mother_name_english = NULL, mother_occupation = NULL, mother_phone = NULL, mother_monthly_salary = NULL,
                  guardian_name_bangla = NULL, guardian_name_english = NULL, guardian_occupation = NULL, guardian_phone = NULL, guardian_relation = NULL,
                  current_holding_no = NULL, current_road_or_village = NULL, current_district = NULL, current_thana = NULL,
                  permanent_holding_no = NULL, permanent_road_or_village = NULL, permanent_district = NULL, permanent_thana = NULL,
                  dob = NULL, nationality = NULL, password_hash = NULL, image_id = NULL, is_active = 0
                WHERE id = ?""", newSid, id);
        for (Long e : enrollments) jdbc.update("UPDATE enrollment SET student_system_id = ? WHERE id = ?", newSid, e);
        jdbc.update("DELETE FROM student_image WHERE student_id = ?", id);

        deleteFilesAfterCommit(files);
    }

    static String withoutIdentity(String json, String newSid) {
        if (json == null || json.isBlank()) return json;
        try {
            ObjectMapper mapper = new ObjectMapper();
            mapper.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
            mapper.setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));
            JsonNode root = mapper.readTree(json);
            clean(root, newSid);
            return mapper.writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException("A stored result could not be read, so nothing was erased", e);
        }
    }

    private static void clean(JsonNode node, String newSid) {
        if (node instanceof ObjectNode o) {
            List<String> keys = new ArrayList<>();
            o.fieldNames().forEachRemaining(keys::add);
            for (String key : keys) {
                if ("studentName".equals(key)) o.put(key, "Former student");
                else if ("studentSystemId".equals(key)) o.put(key, newSid);
                else if (IDENTITY_KEYS.contains(key)) o.putNull(key);
                else clean(o.get(key), newSid);
            }
        } else if (node instanceof ArrayNode a) {
            a.forEach(n -> clean(n, newSid));
        }
    }

    private void deleteFilesAfterCommit(List<String> urls) {
        List<Path> files = urls.stream().map(StudentDataExportService::imageFile).filter(Objects::nonNull).toList();
        if (files.isEmpty()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                for (Path f : files) {
                    try {
                        Files.deleteIfExists(f);
                    } catch (IOException e) {
                        log.error("Erased a student but could not delete the photo {}", f, e);
                    }
                }
            }
        });
    }
}
