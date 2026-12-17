package com.example.academic_service.security;

import com.example.academic_service.config.RequirePermission;
import com.example.academic_service.entity.FbacPermission;
import com.example.academic_service.entity.Submodule;
import com.example.academic_service.entity.UserType;
import com.example.academic_service.repository.FbacPermissionRepository;
import com.example.academic_service.repository.SystemUserRepository;
import com.example.academic_service.repository.SystemUserRoleRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;
import java.util.Map;

/**
 * Checks every request against {@link AccessRules} before its controller runs. Endpoints with {@code @RequirePermission}
 * are checked by FbacPermissionAspect, which asks {@link #requirePermission} too. No rule at all = refused.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccessGuard implements HandlerInterceptor {

    private final SystemUserRepository systemUserRepository;
    private final SystemUserRoleRepository systemUserRoleRepository;
    private final FbacPermissionRepository fbacPermissionRepository;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method) || method.hasMethodAnnotation(RequirePermission.class)) return true;

        String httpMethod = "HEAD".equals(request.getMethod()) ? "GET" : request.getMethod();
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        AccessRules.Rule rule = AccessRules.find(httpMethod, String.valueOf(pattern));
        if (rule == null) {
            log.error("Refused {} {}: add it to AccessRules", httpMethod, pattern);
            denied();
        }
        check(rule);
        return true;
    }

    void check(AccessRules.Rule rule) {
        if (rule.who() == AccessRules.Who.PUBLIC) return;
        String type = userType();
        if (type == null) throw new AccessDeniedException("Please sign in");
        boolean student = UserType.STUDENT.name().equals(type);
        switch (rule.who()) {
            case SIGNED_IN -> { }
            case STUDENT -> { if (!student) throw new AccessDeniedException("Not a student account"); }
            case STAFF -> { if (student) denied(); }
            case SUPER_ADMIN -> { if (!isSuperAdmin()) denied(); }
            default -> {
                for (AccessRules.Need n : rule.anyOf()) if (may(n.submodule(), n.action())) return;
                denied();
            }
        }
    }

    public void requirePermission(Submodule submodule, String action) {
        if (!may(submodule, action)) denied();
    }

    /**
     * True when one of the signed-in person's roles has this right. Super admins have every right, students none.
     * A login without the admin portal never sees the office pages, so its role opens nothing there either; only
     * leave approval (My Account → My Approvals) works from the teacher portal.
     */
    public boolean may(Submodule submodule, String action) {
        if (isSuperAdmin()) return true;
        Long userId = details().get("userId") instanceof Number n ? n.longValue() : null;
        if (userId == null || UserType.STUDENT.name().equals(userType())) return false;
        List<Integer> roleIds = systemUserRoleRepository.findRoleIdsByUserId(userId);
        if (roleIds.isEmpty()) return false;
        if (submodule != Submodule.HR_LEAVE_REQUESTS && !systemUserRepository.existsByIdAndHasAdminPortalTrue(userId)) return false;
        return fbacPermissionRepository.findByRoleIdsAndSubmodule(roleIds, submodule).stream().anyMatch(p -> has(p, action));
    }

    private static boolean has(FbacPermission p, String action) {
        return Boolean.TRUE.equals(switch (action) {
            case "CREATE" -> p.getCanCreate();
            case "READ" -> p.getCanRead();
            case "UPDATE" -> p.getCanUpdate();
            case "DELETE" -> p.getCanDelete();
            default -> false;
        });
    }

    public static boolean isSuperAdmin() {
        return UserType.SUPER_ADMIN.name().equals(userType());
    }

    private static void denied() {
        throw new AccessDeniedException("You don't have permission to do this");
    }

    private static String userType() {
        return (String) details().get("userType");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> details() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getDetails() instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }
}
