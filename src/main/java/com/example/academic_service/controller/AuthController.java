package com.example.academic_service.controller;

import com.example.academic_service.exception.ServerBusyException;
import com.example.academic_service.entity.AuditActionType;
import com.example.academic_service.entity.Submodule;
import com.example.academic_service.service.AuditLogService;
import com.example.academic_service.util.AuditHelper;
import com.example.academic_service.service.AuthService;
import com.example.academic_service.service.PasswordResetService;
import com.example.academic_service.service.SystemUserService;
import com.example.academic_service.util.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final SystemUserService systemUserService;
    private final PasswordResetService passwordResetService;
    private final AuditLogService auditLogService;

    private void logSignIn(AuditActionType action, Long userId, String description) {
        auditLogService.log(userId, AuditHelper.getIp(), action, Submodule.SYSTEM_USERS, "Login", null, description);
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse> login(@RequestBody Map<String, String> body) {
        Map<String, Object> result;
        try {
            result = authService.login(body.get("phone"), body.get("password"));
        } catch (RuntimeException e) {
            logSignIn(AuditActionType.LOGIN_FAILED, null, "Failed sign-in for " + body.get("phone") + ": " + e.getMessage());
            throw e;
        }
        logSignIn(AuditActionType.LOGIN, (Long) result.get("userId"), "Signed in");
        return ResponseEntity.ok(new ApiResponse("Login successful", result));
    }

    @PostMapping("/bootstrap")
    public ResponseEntity<ApiResponse> bootstrap(@RequestBody Map<String, String> body) {
        var user = systemUserService.bootstrapSuperAdmin(body.get("phone"), body.get("password"));
        return ResponseEntity.ok(new ApiResponse("Super admin created", user));
    }

    @PostMapping("/student-login")
    public ResponseEntity<ApiResponse> studentLogin(@RequestBody Map<String, String> body) {
        String studentId = body.get("studentSystemId");
        Map<String, Object> result;
        try {
            result = authService.studentLogin(studentId, body.get("password"));
        } catch (ServerBusyException e) {
            throw e;
        } catch (RuntimeException e) {
            logSignIn(AuditActionType.LOGIN_FAILED, null, "Failed sign-in for student " + studentId + ": " + e.getMessage());
            throw e;
        }
        if (result.containsKey("token")) logSignIn(AuditActionType.LOGIN, null, "Student " + studentId + " signed in");
        return ResponseEntity.ok(new ApiResponse("Login successful", result));
    }

    @PostMapping("/student-set-password")
    public ResponseEntity<ApiResponse> studentSetPassword(@RequestBody Map<String, String> body) {
        Map<String, Object> result = authService.studentSetPassword(body.get("studentSystemId"), body.get("newPassword"));
        logSignIn(AuditActionType.UPDATE, null, "Student " + body.get("studentSystemId") + " set a password");
        return ResponseEntity.ok(new ApiResponse("Password set successfully", result));
    }

    /** Body: { refreshToken }. Returns a new token + refreshToken, same shape as student-login. */
    @PostMapping("/student-refresh")
    public ResponseEntity<ApiResponse> studentRefresh(@RequestBody Map<String, String> body) {
        Map<String, Object> result = authService.studentRefresh(body.get("refreshToken"));
        return ResponseEntity.ok(new ApiResponse("Token refreshed", result));
    }

    @PutMapping("/change-password")
    public ResponseEntity<ApiResponse> changePassword(@RequestBody Map<String, Object> body) {
        // Always the signed-in person's own password; a userId in the body must say the same.
        Long userId = AuditHelper.getUserId();
        if (userId == null || (body.get("userId") instanceof Number n && n.longValue() != userId))
            throw new org.springframework.security.access.AccessDeniedException("You can only change your own password");
        systemUserService.changePassword(userId, (String) body.get("password"));
        logSignIn(AuditActionType.UPDATE, AuditHelper.getUserId(), "Changed their own password");
        return ResponseEntity.ok(new ApiResponse("Password updated", null));
    }

    /**
     * Forgot-password step 1 — does an active account exist for this phone?
     * Returns {@code { exists: true|false }}. UI shows the new-password fields
     * only when this comes back true.
     */
    @PostMapping("/forgot-password/check")
    public ResponseEntity<ApiResponse> checkPhone(@RequestBody Map<String, String> body) {
        boolean exists = passwordResetService.userExists(body.get("phone"));
        return ResponseEntity.ok(new ApiResponse(
                exists ? "Account found" : "No account for that phone",
                Map.of("exists", exists)));
    }

    /**
     * Forgot-password step 2 — verify the phone belongs to an active user
     * and update the password in one shot. No OTP, no email — anyone who
     * knows a phone can trigger a reset.
     */
    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse> resetPassword(@RequestBody Map<String, String> body) {
        passwordResetService.resetPassword(body.get("phone"), body.get("newPassword"));
        logSignIn(AuditActionType.UPDATE, null, "Password reset from the login page for " + body.get("phone"));
        return ResponseEntity.ok(new ApiResponse("Password updated", null));
    }
}
