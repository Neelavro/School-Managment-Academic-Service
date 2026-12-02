package com.example.academic_service.region;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class RegionController {

    private final RegionService regionService;

    /** The resolved region, for the panel after login. */
    @GetMapping("/api/system-settings/region")
    public ResponseEntity<Region> get() {
        return ResponseEntity.ok(regionService.current());
    }

    /** The same without login: the public admission form needs the currency and the phone format. */
    @GetMapping("/api/public/region")
    public ResponseEntity<Region> getPublic() {
        return ResponseEntity.ok(regionService.current());
    }

    @PutMapping("/api/system-settings/region")
    public ResponseEntity<?> update(@RequestBody RegionRequest request) {
        try {
            return ResponseEntity.ok(regionService.update(request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }
}
