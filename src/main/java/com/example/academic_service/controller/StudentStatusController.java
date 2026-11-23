package com.example.academic_service.controller;

import com.example.academic_service.config.RequirePermission;
import com.example.academic_service.entity.StudentStatus;
import com.example.academic_service.entity.Submodule;
import com.example.academic_service.service.StudentStatusService;
import com.example.academic_service.util.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Institute Setup → Student Status. Reading is open to any signed-in user (fee packages and student forms use it). */
@RestController
@RequestMapping("/api/student-statuses")
@RequiredArgsConstructor
public class StudentStatusController {

    private final StudentStatusService service;

    @GetMapping
    public ResponseEntity<ApiResponse<List<StudentStatusService.StatusRow>>> list() {
        return ResponseEntity.ok(new ApiResponse<>("OK", service.list()));
    }

    @PostMapping
    @RequirePermission(submodule = Submodule.SYSTEM_SETTINGS, action = "CREATE")
    public ResponseEntity<ApiResponse<StudentStatus>> create(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new ApiResponse<>("Student status added", service.create(str(body.get("statusName")))));
    }

    @PutMapping("/{id}")
    @RequirePermission(submodule = Submodule.SYSTEM_SETTINGS, action = "UPDATE")
    public ResponseEntity<ApiResponse<StudentStatus>> update(@PathVariable Integer id, @RequestBody Map<String, Object> body) {
        Boolean active = body.get("isActive") instanceof Boolean b ? b : null;
        return ResponseEntity.ok(new ApiResponse<>("Student status updated",
                service.update(id, body.containsKey("statusName") ? str(body.get("statusName")) : null, active)));
    }

    @DeleteMapping("/{id}")
    @RequirePermission(submodule = Submodule.SYSTEM_SETTINGS, action = "DELETE")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Integer id) {
        service.delete(id);
        return ResponseEntity.ok(new ApiResponse<>("Student status deleted", null));
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
