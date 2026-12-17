package com.example.academic_service.dataprotection;

import com.example.academic_service.config.RequirePermission;
import com.example.academic_service.entity.AuditActionType;
import com.example.academic_service.entity.Submodule;
import com.example.academic_service.service.AuditLogService;
import com.example.academic_service.util.ApiResponse;
import com.example.academic_service.util.AuditHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** User Management → Data Protection: give a family everything held on their child, and erase records kept too long. */
@RestController
@RequestMapping("/api/data-protection")
@RequiredArgsConstructor
public class DataProtectionController {

    private final StudentDataExportService exportService;
    private final StudentErasureService erasureService;
    private final AuditLogService auditLogService;

    public record YearsRequest(Integer years) {}
    public record EraseRequest(String confirmStudentId) {}
    public record EraseDueRequest(List<Long> studentIds) {}

    @GetMapping("/students")
    @RequirePermission(submodule = Submodule.STUDENT_ARCHIVE, action = "READ")
    public ResponseEntity<ApiResponse<List<StudentErasureService.StudentRow>>> search(@RequestParam String q) {
        return ResponseEntity.ok(new ApiResponse<>("OK", erasureService.search(q)));
    }

    @GetMapping("/students/{studentSystemId}/export")
    @RequirePermission(submodule = Submodule.STUDENT_ARCHIVE, action = "READ")
    public ResponseEntity<byte[]> export(@PathVariable String studentSystemId) {
        byte[] zip = exportService.export(studentSystemId);
        log(AuditActionType.EXPORT, null, "Exported all data held on a student (" + studentSystemId + ")");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"student-data-" + studentSystemId.replaceAll("[^A-Za-z0-9-]", "") + ".zip\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(zip);
    }

    @GetMapping("/retention")
    @RequirePermission(submodule = Submodule.STUDENT_ARCHIVE, action = "READ")
    public ResponseEntity<ApiResponse<StudentErasureService.Retention>> retention() {
        return ResponseEntity.ok(new ApiResponse<>("OK", erasureService.retention()));
    }

    @PutMapping("/retention")
    @RequirePermission(submodule = Submodule.STUDENT_ARCHIVE, action = "DELETE")
    public ResponseEntity<ApiResponse<Void>> setRetention(@RequestBody YearsRequest body) {
        erasureService.setRetentionYears(body.years());
        log(AuditActionType.UPDATE, null, body.years() == null ? "Turned off the keeping time for former students"
                : "Set the keeping time for former students to " + body.years() + " years");
        return ResponseEntity.ok(new ApiResponse<>("Saved", null));
    }

    @PostMapping("/students/{id}/erase")
    @RequirePermission(submodule = Submodule.STUDENT_ARCHIVE, action = "DELETE")
    public ResponseEntity<ApiResponse<Void>> erase(@PathVariable Long id, @RequestBody EraseRequest body) {
        erasureService.erase(id, body.confirmStudentId());
        log(AuditActionType.DELETE, id, "Erased the personal data of student record " + id);
        return ResponseEntity.ok(new ApiResponse<>("Personal data erased", null));
    }

    @PostMapping("/retention/erase")
    @RequirePermission(submodule = Submodule.STUDENT_ARCHIVE, action = "DELETE")
    public ResponseEntity<ApiResponse<Integer>> eraseDue(@RequestBody EraseDueRequest body) {
        int n = erasureService.eraseDue(body.studentIds());
        log(AuditActionType.DELETE, null, "Erased the personal data of " + n + " former students past the keeping time (records " + body.studentIds() + ")");
        return ResponseEntity.ok(new ApiResponse<>("Personal data erased", n));
    }

    private void log(AuditActionType action, Long id, String description) {
        auditLogService.log(AuditHelper.getUserId(), AuditHelper.getIp(), action, Submodule.STUDENT_ARCHIVE,
                "DataProtection", id == null ? null : id.toString(), description);
    }
}
