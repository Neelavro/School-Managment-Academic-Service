package com.example.academic_service.security;

import com.example.academic_service.entity.AuditActionType;
import com.example.academic_service.entity.Submodule;
import com.example.academic_service.service.AuditLogService;
import com.example.academic_service.util.AuditHelper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Writes the audit trail for requests whose service doesn't write its own entry:
 * every successful change, and every time staff open or download personal data.
 * Opening the same thing again within five minutes is one entry, so page reloads don't flood the log.
 */
@Component
@RequiredArgsConstructor
public class AccessLogInterceptor implements HandlerInterceptor {

    /** Endpoints that return personal data, and the page they belong to. Longer prefixes first. */
    private static final Map<String, Submodule> PERSONAL_DATA = new LinkedHashMap<>();
    static {
        PERSONAL_DATA.put("/api/data-protection", Submodule.STUDENT_ARCHIVE);
        PERSONAL_DATA.put("/api/students", Submodule.STUDENTS);
        PERSONAL_DATA.put("/api/enrollments", Submodule.STUDENTS);
        PERSONAL_DATA.put("/api/admission-applications", Submodule.STUDENTS);
        PERSONAL_DATA.put("/api/student-marks", Submodule.MARK_ENTRY);
        PERSONAL_DATA.put("/api/teacher-marks", Submodule.MARK_ENTRY);
        PERSONAL_DATA.put("/api/results", Submodule.SESSION_RESULTS);
        PERSONAL_DATA.put("/api/progress-report", Submodule.PROGRESS_REPORT);
        PERSONAL_DATA.put("/api/admit-card", Submodule.ADMIT_CARD);
        PERSONAL_DATA.put("/api/seat-plan", Submodule.SEAT_PLAN);
        PERSONAL_DATA.put("/api/id-card", Submodule.STUDENT_ID_CARD);
        PERSONAL_DATA.put("/api/attendance", Submodule.ATTENDANCE);
        PERSONAL_DATA.put("/api/staff", Submodule.HR_STAFF);
        PERSONAL_DATA.put("/api/teacher-onboarding", Submodule.HR_STAFF);
        PERSONAL_DATA.put("/api/leave-requests", Submodule.HR_LEAVE_REQUESTS);
        PERSONAL_DATA.put("/api/payroll", Submodule.HR_PAYROLL);
        PERSONAL_DATA.put("/api/accounting/invoices", Submodule.ACCOUNTS_INVOICES);
        PERSONAL_DATA.put("/api/payments", Submodule.ACCOUNTS_PAYMENTS);
        PERSONAL_DATA.put("/api/system-users", Submodule.SYSTEM_USERS);
        PERSONAL_DATA.put("/api/audit-logs", Submodule.ACCESS_ROLES);
    }

    private final AuditLogService auditLogService;
    private final Cache<String, Boolean> recentViews =
            Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(5)).maximumSize(20_000).build();

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        if (ex != null || response.getStatus() >= 400 || AuditHelper.isAudited(request)) return;
        Map<String, Object> who = currentUser();
        if (who == null) return;

        String path = request.getRequestURI();
        if (!path.startsWith("/api/") || path.startsWith("/api/auth/")) return;
        boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
        Submodule submodule = submoduleFor(path);
        // Students reading their own portal, and settings pages without personal data, are not logged.
        if (read && submodule == null) return;

        AuditActionType action = action(request.getMethod(), response.getContentType());
        String target = path.substring("/api".length()) + query(request);
        Object student = who.get("studentSystemId");
        String actor = student != null ? "Student " + student + ": " : "";

        Long userId = who.get("userId") instanceof Number n ? n.longValue() : null;
        if (action == AuditActionType.VIEW && recentViews.asMap().putIfAbsent(userId + "|" + actor + target, true) != null) return;

        auditLogService.log(userId, AuditHelper.getIp(), action, submodule, "Request", lastId(path),
                actor + verb(action) + " " + target);
    }

    static Submodule submoduleFor(String path) {
        for (Map.Entry<String, Submodule> e : PERSONAL_DATA.entrySet()) {
            String prefix = e.getKey();
            // "/api/staff" must not match "/api/staff-duty-roles".
            if (path.equals(prefix) || path.startsWith(prefix + "/")) return e.getValue();
        }
        return null;
    }

    static AuditActionType action(String method, String contentType) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.startsWith("application/pdf") || type.startsWith("application/zip")
                || type.startsWith("application/octet-stream") || type.startsWith("text/csv") || type.contains("spreadsheet"))
            return AuditActionType.EXPORT;
        return switch (method) {
            case "GET", "HEAD" -> AuditActionType.VIEW;
            case "POST" -> AuditActionType.CREATE;
            case "DELETE" -> AuditActionType.DELETE;
            default -> AuditActionType.UPDATE;
        };
    }

    private static String verb(AuditActionType action) {
        return switch (action) {
            case VIEW -> "Viewed";
            case EXPORT -> "Downloaded";
            case CREATE -> "Submitted";
            case DELETE -> "Deleted";
            default -> "Changed";
        };
    }

    /** The last number (or student ID) in the path, e.g. /api/students/12 → 12. */
    static String lastId(String path) {
        String[] parts = path.split("/");
        for (int i = parts.length - 1; i >= 0; i--) if (parts[i].matches("\\d{1,20}")) return parts[i];
        return null;
    }

    private static String query(HttpServletRequest request) {
        String q = request.getQueryString();
        if (q == null || q.isBlank()) return "";
        try {
            q = URLDecoder.decode(q, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            // Badly encoded: log it as it came.
        }
        return "?" + (q.length() > 300 ? q.substring(0, 300) + "…" : q);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getDetails() instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }
}
