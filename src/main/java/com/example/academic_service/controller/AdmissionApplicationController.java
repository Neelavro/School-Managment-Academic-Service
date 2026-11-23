package com.example.academic_service.controller;

import com.example.academic_service.config.RequirePermission;
import com.example.academic_service.entity.Submodule;
import com.example.academic_service.service.AdmissionApplicationService;
import com.example.academic_service.util.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Admin side of online admission: review submitted applications. Uses the Students permission. */
@RestController
@RequestMapping("/api/admission-applications")
@RequiredArgsConstructor
public class AdmissionApplicationController {

    private final AdmissionApplicationService service;
    private final com.example.academic_service.service.AdmissionFeeService feeService;

    // Online admission form fee (2026-11-23)

    @PostMapping("/{id}/payment/verify")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse> verifyPayment(@PathVariable Long id) {
        feeService.verify(id, reviewer());
        return ResponseEntity.ok(new ApiResponse("Payment verified", service.get(id)));
    }

    /** Body: {note?} */
    @PostMapping("/{id}/payment/reject")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse> rejectPayment(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        Object note = body == null ? null : body.get("note");
        feeService.reject(id, note == null ? null : note.toString(), reviewer());
        return ResponseEntity.ok(new ApiResponse("Payment marked not found", service.get(id)));
    }

    /** Body: {trxId, sender?}: the right TrxID; the payment goes back to be checked. */
    @PostMapping("/{id}/payment/correct")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse> correctPayment(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Object trx = body.get("trxId");
        Object sender = body.get("sender");
        feeService.correctTrx(id, trx == null ? null : trx.toString(), sender == null ? null : sender.toString(), reviewer());
        return ResponseEntity.ok(new ApiResponse("Transaction ID updated", service.get(id)));
    }

    @GetMapping("/fee-settings")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "READ")
    public ResponseEntity<ApiResponse> feeSettings() {
        return ResponseEntity.ok(new ApiResponse("OK", feeService.settingsView()));
    }

    /** Body: {bkashNumber?, accountId?, instructions?} */
    @PutMapping("/fee-settings")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse> updateFeeSettings(@RequestBody Map<String, Object> body) {
        Object acc = body.get("accountId");
        Long accountId = acc == null || acc.toString().isBlank() ? null : Long.valueOf(acc.toString());
        return ResponseEntity.ok(new ApiResponse("Payment settings saved", feeService.updateSettings(
                body.get("bkashNumber") == null ? null : body.get("bkashNumber").toString(), accountId,
                body.get("instructions") == null ? null : body.get("instructions").toString())));
    }

    @PostMapping(value = "/fee-settings/qr", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission(submodule = Submodule.STUDENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse> uploadQr(@RequestPart("file") org.springframework.web.multipart.MultipartFile file) {
        return ResponseEntity.ok(new ApiResponse("QR code saved", feeService.uploadQr(file)));
    }

    @DeleteMapping("/fee-settings/qr")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse> removeQr() {
        return ResponseEntity.ok(new ApiResponse("QR code removed", feeService.removeQr()));
    }

    @GetMapping
    @RequirePermission(submodule = Submodule.STUDENTS, action = "READ")
    public ResponseEntity<ApiResponse> list(@RequestParam(required = false) String status,
                                            @RequestParam(required = false) Integer classId,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(new ApiResponse("OK", service.list(status, classId, q, page, size)));
    }

    @GetMapping("/{id}")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "READ")
    public ResponseEntity<ApiResponse> get(@PathVariable Long id) {
        return ResponseEntity.ok(new ApiResponse("OK", service.get(id)));
    }

    @PostMapping("/{id}/approve")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse> approve(@PathVariable Long id) {
        return ResponseEntity.ok(new ApiResponse("Approved", service.approve(id, reviewer())));
    }

    /** Body: {note?} */
    @PostMapping("/{id}/reject")
    @RequirePermission(submodule = Submodule.STUDENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse> reject(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        Object note = body == null ? null : body.get("note");
        return ResponseEntity.ok(new ApiResponse("Rejected", service.reject(id, note == null ? null : note.toString(), reviewer())));
    }

    private static String reviewer() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth == null ? null : auth.getName();
    }
}
