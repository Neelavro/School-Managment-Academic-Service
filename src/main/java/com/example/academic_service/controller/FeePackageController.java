package com.example.academic_service.controller;

import com.example.academic_service.config.RequirePermission;
import com.example.academic_service.entity.Submodule;
import com.example.academic_service.service.FeePackageService;
import com.example.academic_service.service.OtherReceiptService;
import com.example.academic_service.util.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Fee packages and Other Income receipts (2026-11-23). Packages share the Fee Categories permission. */
@RestController
@RequiredArgsConstructor
public class FeePackageController {

    private final FeePackageService packages;
    private final OtherReceiptService receipts;

    @GetMapping("/api/accounting/fee-packages")
    @RequirePermission(submodule = Submodule.ACCOUNTS_FEE_CATEGORIES, action = "READ")
    public ResponseEntity<ApiResponse<List<FeePackageService.PackageResponse>>> list() {
        return ResponseEntity.ok(new ApiResponse<>("OK", packages.list()));
    }

    @GetMapping("/api/accounting/fee-packages/options")
    @RequirePermission(submodule = Submodule.ACCOUNTS_FEE_CATEGORIES, action = "READ")
    public ResponseEntity<ApiResponse<FeePackageService.Options>> options() {
        return ResponseEntity.ok(new ApiResponse<>("OK", packages.options()));
    }

    @GetMapping("/api/accounting/fee-packages/{id}")
    @RequirePermission(submodule = Submodule.ACCOUNTS_FEE_CATEGORIES, action = "READ")
    public ResponseEntity<ApiResponse<FeePackageService.PackageResponse>> getOne(@PathVariable Long id) {
        return ResponseEntity.ok(new ApiResponse<>("OK", packages.getOne(id)));
    }

    @PostMapping("/api/accounting/fee-packages")
    @RequirePermission(submodule = Submodule.ACCOUNTS_FEE_CATEGORIES, action = "CREATE")
    public ResponseEntity<ApiResponse<FeePackageService.PackageResponse>> create(@RequestBody FeePackageService.PackageRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse<>("Fee package created", packages.create(req)));
    }

    @PutMapping("/api/accounting/fee-packages/{id}")
    @RequirePermission(submodule = Submodule.ACCOUNTS_FEE_CATEGORIES, action = "UPDATE")
    public ResponseEntity<ApiResponse<FeePackageService.PackageResponse>> update(@PathVariable Long id,
                                                                               @RequestBody FeePackageService.PackageRequest req) {
        return ResponseEntity.ok(new ApiResponse<>("Fee package updated", packages.update(id, req)));
    }

    @DeleteMapping("/api/accounting/fee-packages/{id}")
    @RequirePermission(submodule = Submodule.ACCOUNTS_FEE_CATEGORIES, action = "DELETE")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long id) {
        packages.delete(id);
        return ResponseEntity.ok(new ApiResponse<>("Fee package deleted", null));
    }

    // ── Other Income ───────────────────────────────────────────────────────

    @GetMapping("/api/accounting/other-receipts")
    @RequirePermission(submodule = Submodule.ACCOUNTS_PAYMENTS, action = "READ")
    public ResponseEntity<ApiResponse<Page<OtherReceiptService.ReceiptResponse>>> receipts(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "60") int size) {
        return ResponseEntity.ok(new ApiResponse<>("OK", receipts.search(from, to, search, page, size)));
    }

    @GetMapping("/api/accounting/other-receipts/{id}")
    @RequirePermission(submodule = Submodule.ACCOUNTS_PAYMENTS, action = "READ")
    public ResponseEntity<ApiResponse<OtherReceiptService.ReceiptResponse>> receipt(@PathVariable Long id) {
        return ResponseEntity.ok(new ApiResponse<>("OK", receipts.getOne(id)));
    }

    @PostMapping("/api/accounting/other-receipts")
    @RequirePermission(submodule = Submodule.ACCOUNTS_PAYMENTS, action = "CREATE")
    public ResponseEntity<ApiResponse<OtherReceiptService.ReceiptResponse>> createReceipt(@RequestBody OtherReceiptService.ReceiptRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse<>("Payment recorded", receipts.create(req, currentUser())));
    }

    @PostMapping("/api/accounting/other-receipts/{id}/cancel")
    @RequirePermission(submodule = Submodule.ACCOUNTS_PAYMENTS, action = "UPDATE")
    public ResponseEntity<ApiResponse<OtherReceiptService.ReceiptResponse>> cancelReceipt(@PathVariable Long id,
                                                                                        @RequestBody(required = false) Map<String, String> body) {
        return ResponseEntity.ok(new ApiResponse<>("Receipt cancelled",
                receipts.cancel(id, body != null ? body.get("reason") : null, currentUser())));
    }

    private String currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null ? auth.getName() : "system";
    }
}
