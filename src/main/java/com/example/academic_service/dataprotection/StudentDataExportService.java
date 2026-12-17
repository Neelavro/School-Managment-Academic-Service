package com.example.academic_service.dataprotection;

import com.example.academic_service.security.FieldCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Everything the school holds on one student, for a subject access request: a zip with a page anybody can
 * read (student-data.html), the same data for computers (student-data.json) and the photo.
 * When a new table starts holding student data, add it here and in {@link StudentErasureService}.
 */
@Service
@RequiredArgsConstructor
public class StudentDataExportService {

    static final Path IMAGE_FOLDER = Path.of("/var/www/student-service-images");

    /** The admission form has no link to the student, so it is matched on name + date of birth + a parent's name. (Its table has another collation.) */
    static final String APPLICATION_MATCH = """
            JOIN student s ON s.student_system_id = ? AND a.dob = s.dob
             AND LOWER(TRIM(a.applicant_name)) COLLATE utf8mb4_0900_ai_ci = LOWER(TRIM(s.name_english))
             AND (LOWER(TRIM(a.father_name)) COLLATE utf8mb4_0900_ai_ci = LOWER(TRIM(s.father_name_english))
               OR LOWER(TRIM(a.mother_name)) COLLATE utf8mb4_0900_ai_ci = LOWER(TRIM(s.mother_name_english)))
            """;

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public byte[] export(String studentSystemId) {
        Map<String, List<Map<String, Object>>> sections = collect(studentSystemId);
        List<String> photos = jdbc.queryForList(
                "SELECT i.image_url FROM student_image i JOIN student s ON s.id = i.student_id WHERE s.student_system_id = ? AND i.image_url IS NOT NULL",
                String.class, studentSystemId);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                add(zip, "student-data.html", html(studentSystemId, sections, LocalDate.now()).getBytes(StandardCharsets.UTF_8));
                add(zip, "student-data.json", new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsBytes(sections));
                int n = 1;
                for (String url : photos) {
                    Path file = imageFile(url);
                    if (file != null && Files.isRegularFile(file)) add(zip, "photo-" + n++ + extension(file), Files.readAllBytes(file));
                }
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the export", e);
        }
    }

    private Map<String, List<Map<String, Object>>> collect(String sid) {
        Map<String, List<Map<String, Object>>> s = new LinkedHashMap<>();
        List<Map<String, Object>> profile = rows("""
                SELECT s.*, g.gender AS gender, st.status_name AS student_status
                FROM student s LEFT JOIN gender g ON g.id = s.gender_id LEFT JOIN student_status st ON st.id = s.student_status_id
                WHERE s.student_system_id = ?""", sid);
        if (profile.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Student not found");
        // The password hash is a secret, not information about the student, so it is left out.
        profile.forEach(p -> List.of("id", "password_hash", "gender_id", "student_status_id", "image_id").forEach(p::remove));
        s.put("Profile", profile);

        String enrollment = " JOIN enrollment e ON e.id = x.enrollment_id WHERE e.student_system_id = ? ";
        s.put("Enrollments", rows("""
                SELECT y.year_name AS academic_year, c.name AS class, sec.section_name AS section, sh.name AS shift, sg.group_name AS student_group,
                       e.class_roll, e.is_active
                FROM enrollment e LEFT JOIN academic_year y ON y.id = e.academic_year_id LEFT JOIN class c ON c.id = e.class_id
                LEFT JOIN section sec ON sec.id = e.section_id LEFT JOIN shift sh ON sh.id = e.shift_id
                LEFT JOIN student_group sg ON sg.id = e.student_group_id
                WHERE e.student_system_id = ? ORDER BY e.id""", sid));
        s.put("Marks", rows("""
                SELECT r.title AS exam, sub.name AS subject, ec.name AS component, x.marks_obtained, x.status, x.last_modified_at
                FROM student_mark x JOIN enrollment e ON e.id = x.enrollment_id LEFT JOIN exam_routine r ON r.id = x.routine_id
                LEFT JOIN subject sub ON sub.id = x.subject_id LEFT JOIN exam_component ec ON ec.id = x.exam_component_id
                WHERE e.student_system_id = ? AND x.deleted_at IS NULL ORDER BY x.routine_id, x.subject_id, x.exam_component_id""", sid));
        s.put("Published results", rows("""
                SELECT r.title AS exam, x.total_marks, x.gpa, x.passed, x.computed_at
                FROM published_result x LEFT JOIN exam_routine r ON r.id = x.routine_id
                WHERE x.student_system_id = ? ORDER BY x.id""", sid));
        // The attendance table only has a row for a day missed.
        s.put("Days absent", rows("SELECT x.date, x.source FROM attendance x" + enrollment + "ORDER BY x.date", sid));
        s.put("Optional subject", rows("SELECT sub.name AS subject FROM student_fourth_subject_override x JOIN subject sub ON sub.id = x.subject_id" + enrollment, sid));
        s.put("Attendance per exam", rows("""
                SELECT r.title AS exam, x.present_days FROM exam_attendance x JOIN enrollment e ON e.id = x.enrollment_id
                LEFT JOIN exam_routine r ON r.id = x.exam_routine_id WHERE e.student_system_id = ? ORDER BY x.id""", sid));
        s.put("Fees", rows("SELECT x.invoice_number, x.title, x.billing_period, x.issued_date, x.due_date, x.total_amount, x.paid_amount, x.late_fee_amount, x.status, x.notes FROM invoices x"
                + enrollment + "ORDER BY x.issued_date, x.id", sid));
        s.put("Payments", rows("SELECT p.tran_id AS transaction_no, x.invoice_number, p.method, p.amount, p.status, p.payer_name, p.payer_phone, p.payer_email, p.initiated_at, p.completed_at"
                + " FROM payments p JOIN invoices x ON x.id = p.invoice_id" + enrollment + "ORDER BY p.id", sid));
        s.put("Failed online payments", rows("SELECT p.* FROM payment_failures p JOIN invoices x ON x.id = p.invoice_id" + enrollment + "ORDER BY p.id", sid));
        s.put("Online admission form", rows("SELECT a.* FROM admission_application a " + APPLICATION_MATCH, sid));
        s.put("Changes and views of this record", rows("""
                SELECT a.timestamp, a.action_type, a.description, u.user_type AS done_by_role, a.before_value, a.after_value
                FROM audit_log a LEFT JOIN system_user u ON u.id = a.user_id JOIN student s ON s.student_system_id = ?
                WHERE (a.entity_type = 'Student' AND a.entity_id = CAST(s.id AS CHAR))
                   OR INSTR(a.description, CONCAT('(', s.student_system_id, ')')) > 0
                   OR a.description LIKE CONCAT('Student ', s.student_system_id, '%')
                ORDER BY a.id""", sid));
        return s;
    }

    /** Values as plain text/numbers; encrypted ones are opened, empty ones dropped. */
    private List<Map<String, Object>> rows(String sql, Object... args) {
        return jdbc.queryForList(sql, args).stream().map(row -> {
            Map<String, Object> out = new LinkedHashMap<>();
            row.forEach((k, v) -> {
                Object value = v instanceof String t ? FieldCipher.decrypt(t)
                        : v == null || v instanceof Number || v instanceof Boolean ? v : v.toString();
                if (value != null && !"".equals(value)) out.put(k, value);
            });
            return out;
        }).toList();
    }

    // ── The readable page ─────────────────────────────────────────────────────

    static String html(String sid, Map<String, List<Map<String, Object>>> sections, LocalDate today) {
        StringBuilder h = new StringBuilder("""
                <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Student data</title><style>
                body{font:14px/1.5 system-ui,sans-serif;color:#1a2433;max-width:1000px;margin:32px auto;padding:0 20px}
                h1{font-size:24px;margin:0}h2{font-size:17px;margin:28px 0 8px}p{color:#56637a;margin:4px 0}
                table{border-collapse:collapse;width:100%}th,td{border:1px solid #d5dbe5;padding:6px 8px;text-align:left;vertical-align:top;overflow-wrap:anywhere}
                th{background:#f3f5f9;font-weight:600}</style></head><body>""");
        h.append("<h1>Student data</h1><p>Everything held on student ").append(esc(sid)).append(", exported on ").append(today).append(".</p>");
        sections.forEach((title, rows) -> {
            h.append("<h2>").append(esc(title)).append("</h2>");
            if (rows.isEmpty()) {
                h.append("<p>Nothing held.</p>");
            } else if (rows.size() == 1) {
                h.append("<table>");
                rows.get(0).forEach((k, v) -> h.append("<tr><th>").append(label(k)).append("</th><td>").append(esc(v)).append("</td></tr>"));
                h.append("</table>");
            } else {
                LinkedHashSet<String> columns = new LinkedHashSet<>();
                rows.forEach(r -> columns.addAll(r.keySet()));
                h.append("<table><tr>");
                columns.forEach(c -> h.append("<th>").append(label(c)).append("</th>"));
                h.append("</tr>");
                rows.forEach(r -> {
                    h.append("<tr>");
                    columns.forEach(c -> h.append("<td>").append(esc(r.get(c))).append("</td>"));
                    h.append("</tr>");
                });
                h.append("</table>");
            }
        });
        return h.append("</body></html>").toString();
    }

    private static String label(String column) {
        String t = column.replace('_', ' ');
        return esc(Character.toUpperCase(t.charAt(0)) + t.substring(1));
    }

    private static String esc(Object v) {
        if (v == null) return "";
        if (v instanceof Boolean b) return b ? "Yes" : "No";
        return v.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    // ── Files ─────────────────────────────────────────────────────────────────

    /** The uploaded file behind ".../images/<name>", or null if the URL doesn't point into the image folder. */
    static Path imageFile(String url) {
        if (url == null || !url.contains("/images/")) return null;
        String name = url.substring(url.lastIndexOf('/') + 1);
        if (name.isBlank()) return null;
        Path file = IMAGE_FOLDER.resolve(name).normalize();
        return IMAGE_FOLDER.equals(file.getParent()) ? file : null;
    }

    private static String extension(Path file) {
        String n = file.getFileName().toString();
        return n.contains(".") ? n.substring(n.lastIndexOf('.')) : ".jpg";
    }

    private static void add(ZipOutputStream zip, String name, byte[] content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
    }
}
