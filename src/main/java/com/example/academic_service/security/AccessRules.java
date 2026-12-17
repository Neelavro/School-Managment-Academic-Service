package com.example.academic_service.security;

import com.example.academic_service.entity.Submodule;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.example.academic_service.entity.Submodule.*;

/**
 * Who may call each endpoint that has no {@code @RequirePermission}. {@link AccessGuard} refuses an endpoint that is in
 * neither place, so a new one starts closed; {@code AccessRulesTest} fails the build until it gets a rule.
 * <p>
 * Lists that fill dropdowns (classes, subjects, exams…) hold nothing personal and are open to all staff, because most
 * pages need them. Everything about a student, and every change, needs the same right as the page in the panel.
 */
public final class AccessRules {

    public enum Who {
        /** No login (SecurityConfig lets these through). */
        PUBLIC,
        /** Any login, students included. */
        SIGNED_IN,
        /** A student login; the controller only ever uses that student's own record. */
        STUDENT,
        /** Any staff login: shared lists, and "me" endpoints that only touch the caller's own data. */
        STAFF,
        /** Staff whose role has one of {@link Rule#anyOf}. */
        PERMISSION,
        SUPER_ADMIN
    }

    public record Need(Submodule submodule, String action) {}

    public record Rule(Who who, List<Need> anyOf) {}

    private static final Map<String, Rule> RULES = new HashMap<>();

    private AccessRules() {}

    /** @param pattern the mapping as written in the controller, e.g. /api/rooms/{id}; null when there is no rule */
    public static Rule find(String method, String pattern) {
        return RULES.get(method + " " + pattern);
    }

    static Map<String, Rule> all() {
        return Map.copyOf(RULES);
    }

    static {
        // ── No login ──────────────────────────────────────────────────────────
        open(Who.PUBLIC, "POST /api/auth/login", "POST /api/auth/bootstrap", "POST /api/auth/student-login",
                "POST /api/auth/student-set-password", "POST /api/auth/student-refresh", "POST /api/auth/forgot-password/check",
                "POST /api/auth/reset-password", "POST /api/payments/ipn", "GET /api/platform/metrics",
                "GET /api/public/admission/options", "GET /api/public/admission/fee", "GET /api/public/admission/payment-qr",
                "GET /api/public/admission/logo", "POST /api/public/admission/applications", "GET /api/public/region",
                "GET /api/public/notices", "GET /api/public/notices/{id}", "GET /api/public/notices/{id}/attachment");

        // ── Any login: the school's name, logo and region, and the current year, are on every page ──
        open(Who.SIGNED_IN, "GET /api/system-settings", "GET /api/system-settings/region", "GET /api/academic-years/current");

        // ── Students ──────────────────────────────────────────────────────────
        under(Who.STUDENT, "/api/student-portal", "GET /profile", "GET /weekly-schedule", "GET /upcoming-exams", "GET /routines",
                "GET /result", "GET /progress-report", "GET /grand-finals", "GET /grand-final", "GET /grand-final/transcript",
                "PUT /change-password", "GET /my-invoices", "POST /payments/init", "GET /my-payments");

        // ── Staff: their own things ───────────────────────────────────────────
        open(Who.STAFF, "PUT /api/auth/change-password", "GET /api/staff/me", "PUT /api/staff/me", "GET /api/leave-balances/me",
                "GET /api/leave-requests/me", "POST /api/leave-requests/me", "GET /api/class-teachers/me",
                "GET /api/attendance/me/students", "POST /api/attendance/me/save", "GET /api/teacher-duties/me/weekly-schedule",
                "GET /api/teacher-duties/me/mark-assignments", "GET /api/teacher-duties/me/upcoming-exam-duties",
                "GET /api/teacher-marks/sheet", "POST /api/teacher-marks/save");
        // Head counts only, on the dashboard every staff member can open.
        open(Who.STAFF, "GET /api/dashboard/summary", "GET /api/stellar/today-count");

        // ── Staff: shared lists ───────────────────────────────────────────────
        open(Who.STAFF, "GET /api/academic-calendar", "GET /api/academic-calendar/weekends", "GET /api/academic-years", "GET /api/academic-years/{id}",
                "GET /api/classes", "GET /api/classes/{id}", "GET /api/classes/only/{id}", "GET /api/class-routines",
                "GET /api/class-subject-groups/class/{classId}", "GET /api/class-subject-groups/subject/{subjectId}",
                "GET /api/class-subject-groups/class/{classId}/group/{studentGroupId}", "GET /api/class-subject-groups/class/{classId}/no-group",
                "GET /api/exam-class-rooms/routine/{routineId}", "GET /api/exam-components", "GET /api/exam-routines", "GET /api/exam-routines/{id}",
                "GET /api/exam-routines/by-academic-year/{academicYearId}", "GET /api/exam-routines/by-exam-type/{examTypeId}",
                "GET /api/exam-sessions/routine/{routineId}", "GET /api/exam-types", "GET /api/genders", "GET /api/grades", "GET /api/grades/{id}",
                "GET /api/grading-policies", "GET /api/grading-policies/{id}", "GET /api/leave-types", "GET /api/marking-structures",
                "GET /api/marking-structures/{id}/has-marks", "GET /api/rooms", "GET /api/rooms/{id}", "GET /api/sections", "GET /api/sections/{id}",
                "GET /api/sections/class/{classId}/gender/{genderSectionId}", "GET /api/sections/gender-sections", "GET /api/shifts", "GET /api/shifts/{id}",
                "GET /api/student-groups", "GET /api/student-groups/{id}", "GET /api/student-management/init", "GET /api/student-statuses",
                "GET /api/subjects", "GET /api/subjects/{id}");

        // ── Setup pages ───────────────────────────────────────────────────────
        change(SYSTEM_SETTINGS, "/api/system-settings", "PATCH", "PATCH /logo", "PATCH /signature", "PUT /region");
        allow("POST /api/system-settings", need(SYSTEM_SETTINGS, "UPDATE"));
        change(ACADEMIC_CALENDAR, "/api/academic-calendar", "POST", "POST /copy-exam-days", "PUT /weekends", "PUT /{id}", "DELETE /{id}");
        change(ACADEMIC_YEARS, "/api/academic-years", "POST", "PUT /{id}", "PUT /{id}/activate", "DELETE /{id}");
        allow("PUT /api/academic-years/{id}/start-date", need(ACADEMIC_YEARS, "UPDATE"), need(ACADEMIC_CALENDAR, "UPDATE"));
        change(CLASSES, "/api/classes", "POST", "PUT /{id}", "PUT /reorder", "DELETE /{id}");
        change(SECTIONS, "/api/sections", "POST", "PUT /{id}", "DELETE /{id}",
                "POST /gender-sections", "PUT /gender-sections/{id}", "DELETE /gender-sections/{id}");
        change(SHIFTS, "/api/shifts", "POST", "PUT /{id}", "DELETE /{id}");
        change(GROUPS, "/api/student-groups", "POST", "PUT /{id}", "DELETE /{id}");
        change(CLASS_ROUTINE, "/api/class-routines", "POST", "PUT /{id}", "DELETE /{id}");
        change(GRADING_POLICIES, "/api/grading-policies", "POST", "PUT /{id}", "DELETE /{id}");
        change(GRADING_POLICIES, "/api/grades", "POST", "PUT /{id}", "DELETE /{id}");
        change(EXAM_ROOMS, "/api/rooms", "POST", "PUT /{id}", "PATCH /{id}/reactivate", "DELETE /{id}");
        change(EXAM_SUBJECTS, "/api/subjects", "POST", "PUT /{id}", "PATCH /{id}/reactivate", "DELETE /{id}");
        // Editing a subject adds and removes its classes; Merge Subjects (marking) changes the same rows.
        allow("POST /api/class-subject-groups", need(EXAM_SUBJECTS, "CREATE"), need(EXAM_SUBJECTS, "UPDATE"));
        allow("PUT /api/class-subject-groups/{id}", need(EXAM_SUBJECTS, "UPDATE"), need(MARKING_STRUCTURES, "UPDATE"));
        allow("DELETE /api/class-subject-groups/{id}", need(EXAM_SUBJECTS, "UPDATE"), need(EXAM_SUBJECTS, "DELETE"));
        // One-off data migrations.
        open(Who.SUPER_ADMIN, "POST /api/academic-years/migrate", "POST /api/classes/migrate", "POST /api/sections/migrate",
                "POST /api/sections/migrate-gender-section", "POST /api/shifts/migrate", "POST /api/student-groups/migrate",
                "PUT /api/students/migrate/{id}", "POST /api/students/images/seed/{studentId}");

        // ── Students' records ─────────────────────────────────────────────────
        allow("GET /api/enrollments", need(STUDENTS, "READ"), need(STUDENT_ARCHIVE, "READ"), need(STUDENT_TRANSFER, "READ"),
                need(ACCOUNTS_INVOICES, "CREATE")); // Add a charge: find the student
        allow("GET /api/enrollments/inactive", need(STUDENTS, "READ"), need(STUDENT_ARCHIVE, "READ"));
        allow("GET /api/enrollments/{id}", need(STUDENTS, "READ"), need(STUDENT_ARCHIVE, "READ"));
        allow("GET /api/enrollments/student/{studentSystemId}", need(STUDENTS, "READ"), need(STUDENT_ARCHIVE, "READ"));
        change(STUDENTS, "/api/enrollments", "POST", "PATCH /{id}/class-roll", "DELETE /{id}");
        allow("PUT /api/enrollments/{id}", need(STUDENTS, "UPDATE"), need(STUDENT_ARCHIVE, "UPDATE")); // the archive reactivates with it
        allow("PATCH /api/enrollments/{id}/activate", need(STUDENTS, "UPDATE"), need(STUDENT_ARCHIVE, "UPDATE"));
        allow("DELETE /api/enrollments/{id}/permanent", need(STUDENT_ARCHIVE, "DELETE"));
        allow("POST /api/enrollments/transfer", need(STUDENT_TRANSFER, "CREATE"), need(STUDENT_TRANSFER, "UPDATE"));
        allow("GET /api/students", need(STUDENTS, "READ"));
        allow("GET /api/students/{id}", need(STUDENTS, "READ"));
        allow("GET /api/students/system/{studentSystemId}", need(STUDENTS, "READ"));
        change(STUDENTS, "/api/students", "POST", "PUT /{id}", "PUT /by-system-id/{studentSystemId}", "DELETE /{id}");
        allow("GET /api/students/images/{studentId}", need(STUDENTS, "READ"));
        allow("POST /api/students/images/{studentId}", need(STUDENTS, "CREATE"), need(STUDENTS, "UPDATE"));
        allow("DELETE /api/students/images/soft-delete/{imageId}", need(STUDENTS, "UPDATE")); // replacing a photo
        allow("PATCH /api/students/images/detach/{imageId}", need(STUDENTS, "UPDATE"));
        allow("GET /api/student-fourth-subject-overrides/class/{classId}", need(STUDENTS, "READ"));
        allow("GET /api/student-fourth-subject-overrides/enrollment/{enrollmentId}", need(STUDENTS, "READ"));
        allow("POST /api/student-fourth-subject-overrides", need(STUDENTS, "CREATE"), need(STUDENTS, "UPDATE"));
        allow("DELETE /api/student-fourth-subject-overrides/enrollment/{enrollmentId}", need(STUDENTS, "DELETE"));

        // ── Exams and marks ───────────────────────────────────────────────────
        change(EXAM_TYPES, "/api/exam-types", "POST", "PUT /{id}", "PATCH /{id}/reactivate", "DELETE /{id}");
        change(EXAM_ROUTINES, "/api/exam-routines", "POST", "POST /{id}/clone", "PUT /{id}", "PATCH /{id}/publish", "PATCH /{id}/unpublish",
                "PATCH /{id}/reactivate", "DELETE /{id}");
        change(EXAM_ROUTINES, "/api/exam-sessions", "POST", "POST /bulk", "POST /import", "PUT /{id}", "PUT /bulk", "PATCH /{id}/reactivate", "DELETE /{id}");
        allow("POST /api/exam-class-rooms", need(EXAM_ROUTINES, "UPDATE"));
        allow("DELETE /api/exam-class-rooms/routine/{routineId}/class/{classId}", need(EXAM_ROUTINES, "UPDATE"));
        change(EXAM_COMPONENTS, "/api/exam-components", "POST", "PUT /{id}", "DELETE /{id}");
        change(MARKING_STRUCTURES, "/api/marking-structures", "POST", "POST /bulk", "POST /copy", "PUT /{id}", "DELETE /{id}");
        allow("DELETE /api/marking-structures/{id}/marks", need(MARKING_STRUCTURES, "UPDATE"), need(MARKING_STRUCTURES, "DELETE"));
        allow("GET /api/student-marks/sheet", need(MARK_ENTRY, "READ"));
        allow("POST /api/student-marks/save", need(MARK_ENTRY, "CREATE"), need(MARK_ENTRY, "UPDATE"));

        // ── Results ───────────────────────────────────────────────────────────
        allow("GET /api/results/session", need(SESSION_RESULTS, "READ"), need(ROUTINE_RESULTS, "READ")); // routine's component PDF
        allow("GET /api/results/routine", need(ROUTINE_RESULTS, "READ"));
        allow("GET /api/results/student/routine", need(ROUTINE_RESULTS, "READ"));
        allow("GET /api/results/annual", need(ANNUAL_RESULTS, "READ"));
        allow("GET /api/results/student/annual", need(ANNUAL_RESULTS, "READ"));
        for (String p : List.of("", "/routine", "/annual")) allow("GET /api/results/merit-list" + p, need(MERIT_LIST, "READ"));
        for (String p : List.of("stats/session", "stats/routine", "stats/annual", "overview/routine", "overview/annual"))
            allow("GET /api/results/" + p, need(RESULT_STATISTICS, "READ"));
        // Publish Results page
        allow("GET /api/exam-routines/{id}/class-publication-status", need(ROUTINE_RESULTS, "READ"));
        allow("GET /api/exam-routines/{id}/result-changes/{jobId}", need(ROUTINE_RESULTS, "READ"));
        allow("GET /api/grand-final/{academicYearId}/classes", need(ROUTINE_RESULTS, "READ"));
        allow("GET /api/grand-final/{academicYearId}/changes/{jobId}", need(ROUTINE_RESULTS, "READ"));
        for (String p : List.of("PATCH /api/exam-routines/{id}/publish-results", "PATCH /api/exam-routines/{id}/unpublish-results",
                "POST /api/exam-routines/{id}/result-changes/check", "POST /api/exam-routines/{id}/result-changes/{jobId}/apply",
                "DELETE /api/exam-routines/{id}/result-changes/{jobId}", "PATCH /api/grand-final/{academicYearId}/publish",
                "PATCH /api/grand-final/{academicYearId}/unpublish", "POST /api/grand-final/{academicYearId}/changes/check",
                "POST /api/grand-final/{academicYearId}/changes/{jobId}/apply", "DELETE /api/grand-final/{academicYearId}/changes/{jobId}"))
            allow(p, need(ROUTINE_RESULTS, "UPDATE"));

        // ── Downloads ─────────────────────────────────────────────────────────
        for (String p : List.of("", "/by-section", "/download", "/download/by-section", "/download/by-section/no-routine"))
            allow("GET /api/admit-card" + p, need(ADMIT_CARD, "READ"));
        allow("GET /api/id-card/download", need(STUDENT_ID_CARD, "READ"));
        allow("GET /api/id-card/download-back", need(STUDENT_ID_CARD, "READ"));
        allow("GET /api/progress-report/download", need(PROGRESS_REPORT, "READ"));
        allow("GET /api/progress-report/annual/download", need(PROGRESS_REPORT, "READ"));
        allow("GET /api/seat-plan/generate", need(SEAT_PLAN, "READ"));
    }

    private static Need need(Submodule submodule, String action) {
        return new Need(submodule, action);
    }

    private static void put(String endpoint, Rule rule) {
        if (RULES.put(endpoint, rule) != null) throw new IllegalStateException("Two access rules for " + endpoint);
    }

    private static void open(Who who, String... endpoints) {
        for (String e : endpoints) put(e, new Rule(who, List.of()));
    }

    private static void under(Who who, String base, String... endpoints) {
        for (String e : endpoints) put(e.replaceFirst(" ", " " + base), new Rule(who, List.of()));
    }

    private static void allow(String endpoint, Need... anyOf) {
        put(endpoint, new Rule(Who.PERMISSION, List.of(anyOf)));
    }

    /** Changes on one page: POST needs Add, PUT/PATCH need Edit, DELETE needs Delete. */
    private static void change(Submodule submodule, String base, String... endpoints) {
        for (String e : endpoints) {
            String method = e.split(" ")[0];
            String action = switch (method) {
                case "POST" -> "CREATE";
                case "DELETE" -> "DELETE";
                default -> "UPDATE";
            };
            allow(method + " " + base + e.substring(method.length()).trim(), need(submodule, action));
        }
    }
}
