package com.example.academic_service.security;

import com.example.academic_service.config.RequirePermission;
import com.example.academic_service.controller.StellarAttendanceController;
import com.example.academic_service.entity.FbacPermission;
import com.example.academic_service.entity.Submodule;
import com.example.academic_service.repository.FbacPermissionRepository;
import com.example.academic_service.repository.SystemUserRepository;
import com.example.academic_service.repository.SystemUserRoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccessRulesTest {

    private final SystemUserRepository users = mock(SystemUserRepository.class);
    private final SystemUserRoleRepository roles = mock(SystemUserRoleRepository.class);
    private final FbacPermissionRepository permissions = mock(FbacPermissionRepository.class);
    private final AccessGuard guard = new AccessGuard(users, roles, permissions);

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    /** Every endpoint is covered exactly once: by @RequirePermission or by a rule, and no rule is left over. */
    @Test
    void everyEndpointHasARule() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        TreeSet<String> open = new TreeSet<>(), both = new TreeSet<>(), seen = new TreeSet<>();
        Set<String> controllers = new TreeSet<>();
        for (BeanDefinition d : scanner.findCandidateComponents("com.example.academic_service")) controllers.add(d.getBeanClassName());
        // The scanner leaves out controllers that a setting switches on.
        controllers.add(StellarAttendanceController.class.getName());
        for (String name : controllers) {
            Class<?> controller = Class.forName(name);
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            for (Method m : controller.getDeclaredMethods()) {
                RequestMapping map = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                if (map == null) continue;
                assertTrue(map.method().length > 0, m + " answers every HTTP method");
                for (RequestMethod http : map.method())
                    for (String b : base == null || base.path().length == 0 ? new String[]{""} : base.path())
                        for (String p : map.path().length == 0 ? new String[]{""} : map.path()) {
                            String endpoint = http + " " + b + p;
                            seen.add(endpoint);
                            boolean rule = AccessRules.find(http.name(), b + p) != null;
                            boolean annotated = m.isAnnotationPresent(RequirePermission.class);
                            if (!rule && !annotated) open.add(endpoint);
                            if (rule && annotated) both.add(endpoint);
                        }
            }
        }
        assertTrue(seen.size() > 300, "found only " + seen.size());
        assertEquals(new TreeSet<>(), open, "no rule");
        assertEquals(new TreeSet<>(), both, "two rules");
        TreeSet<String> stale = new TreeSet<>(AccessRules.all().keySet());
        stale.removeAll(seen);
        assertEquals(new TreeSet<>(), stale, "rules for endpoints that don't exist");
    }

    @Test
    void aTeacherCanOnlyUseTheirOwnPages() {
        signIn("TEACHER", 2L);
        refused("POST", "/api/student-marks/save");
        refused("DELETE", "/api/enrollments/{id}");
        refused("GET", "/api/enrollments");
        refused("PUT", "/api/students/{id}");
        refused("PATCH", "/api/system-settings");
        refused("POST", "/api/classes/migrate");
        refused("GET", "/api/student-portal/result");
        allowed("POST", "/api/teacher-marks/save");
        allowed("GET", "/api/classes");
        allowed("GET", "/api/system-settings");
    }

    @Test
    void aStudentCanOnlyUseThePortal() {
        signIn("STUDENT", null);
        refused("GET", "/api/enrollments");
        refused("GET", "/api/dashboard/summary");
        refused("PUT", "/api/auth/change-password");
        refused("GET", "/api/teacher-marks/sheet");
        allowed("GET", "/api/student-portal/result");
        allowed("GET", "/api/system-settings");
        assertThrows(AccessDeniedException.class, () -> guard.requirePermission(Submodule.STUDENTS, "READ"));
    }

    @Test
    void aRoleOpensExactlyItsRights() {
        signIn("ADMIN", 3L);
        FbacPermission p = new FbacPermission();
        p.setCanRead(true);
        p.setCanUpdate(true);
        when(roles.findRoleIdsByUserId(3L)).thenReturn(List.of(7));
        when(permissions.findByRoleIdsAndSubmodule(List.of(7), Submodule.STUDENTS)).thenReturn(List.of(p));
        refused("GET", "/api/enrollments"); // the role alone, without the admin portal
        when(users.existsByIdAndHasAdminPortalTrue(3L)).thenReturn(true);
        allowed("GET", "/api/enrollments");
        allowed("PUT", "/api/enrollments/{id}");
        refused("DELETE", "/api/enrollments/{id}");
        refused("POST", "/api/enrollments");
        refused("POST", "/api/student-marks/save");
    }

    @Test
    void nobodySignedInGetsOnlyPublicOnes() {
        allowed("POST", "/api/auth/login");
        refused("GET", "/api/system-settings");
        signIn("SUPER_ADMIN", 1L);
        allowed("DELETE", "/api/enrollments/{id}/permanent");
        allowed("POST", "/api/classes/migrate");
    }

    private void allowed(String method, String pattern) {
        assertDoesNotThrow(() -> guard.check(AccessRules.find(method, pattern)), method + " " + pattern);
    }

    private void refused(String method, String pattern) {
        assertThrows(AccessDeniedException.class, () -> guard.check(AccessRules.find(method, pattern)), method + " " + pattern);
    }

    private static void signIn(String type, Long userId) {
        Map<String, Object> details = new HashMap<>();
        details.put("userType", type);
        details.put("userId", userId);
        var auth = new UsernamePasswordAuthenticationToken("x", null, List.of());
        auth.setDetails(details);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
