package com.example.academic_service.controller;

import com.example.academic_service.dto.admit_card_dtos.AdmitCardRoutineResponseDto;
import com.example.academic_service.service.AdmitCardPdfService;
import com.example.academic_service.service.impl.AdmitCardServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admit-card")
@RequiredArgsConstructor
@Slf4j
public class AdmitCardController {

    private final AdmitCardServiceImpl admitCardService;
    private final AdmitCardPdfService admitCardPdfService;

    @GetMapping
    public ResponseEntity<AdmitCardRoutineResponseDto> getAdmitCardData(
            @RequestParam Integer routineId,
            @RequestParam(required = false) Integer sessionId,
            @RequestParam(required = false) Integer classId,
            @RequestParam(required = false) Integer genderSectionId,
            @RequestParam(required = false) Long sectionId
    ) {
        return ResponseEntity.ok(
                admitCardService.getAdmitCardData(
                        routineId, sessionId, classId, genderSectionId, sectionId)
        );
    }
    @GetMapping("/by-section")
    public ResponseEntity<AdmitCardRoutineResponseDto> getAdmitCardDataBySection(
            @RequestParam Integer routineId,
            @RequestParam(required = false) Integer sessionId,
            @RequestParam(required = false) Integer classId,
            @RequestParam(required = false) Integer genderSectionId,
            @RequestParam(required = false) Long sectionId,
            @RequestParam(required = false) Integer groupId        // ← add
    ) {
        return ResponseEntity.ok(
                admitCardService.getAdmitCardDataBySection(
                        routineId, sessionId, classId, genderSectionId, sectionId, groupId)
        );
    }

    @GetMapping(value = "/download", produces = "application/pdf")
    public ResponseEntity<byte[]> downloadAdmitCards(
            @RequestParam Integer routineId,
            @RequestParam(required = false) Integer sessionId,
            @RequestParam(required = false) Integer classId,
            @RequestParam(required = false) Integer genderSectionId,
            @RequestParam(required = false) Long sectionId
    ) {
        try {
            byte[] pdf = admitCardPdfService.generateAdmitCards(
                    routineId, sessionId, classId, genderSectionId, sectionId);
            return withHeldBack(ResponseEntity.ok())
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"admit-cards.pdf\"")
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(pdf);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to generate admit cards", e);
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping(value = "/download/by-section", produces = "application/pdf")
    public ResponseEntity<byte[]> downloadAdmitCardsBySection(
            @RequestParam Integer routineId,
            @RequestParam(required = false) Integer sessionId,
            @RequestParam(required = false) Integer classId,
            @RequestParam(required = false) Integer genderSectionId,
            @RequestParam(required = false) Long sectionId,
            @RequestParam(required = false) Integer groupId,
            @RequestParam(required = false) Integer startRoll,
            @RequestParam(required = false) Integer endRoll
    ) {
        try {
            byte[] pdf = admitCardPdfService.generateAdmitCardsBySection(
                    routineId, sessionId, classId, genderSectionId, sectionId,
                    groupId, startRoll, endRoll);
            return withHeldBack(ResponseEntity.ok())
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"admit-cards-by-section.pdf\"")
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(pdf);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to generate admit cards by section", e);
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping(value = "/download/by-section/no-routine", produces = "application/pdf")
    public ResponseEntity<byte[]> downloadAdmitCardsBySectionNoRoutine(
            @RequestParam Integer routineId,
            @RequestParam(required = false) Integer sessionId,
            @RequestParam(required = false) Integer classId,
            @RequestParam(required = false) Integer genderSectionId,
            @RequestParam(required = false) Long sectionId,
            @RequestParam(required = false) Integer groupId,
            @RequestParam(required = false) Integer startRoll,
            @RequestParam(required = false) Integer endRoll
    ) {
        try {
            byte[] pdf = admitCardPdfService.generateAdmitCardsBySectionNoRoutine(
                    routineId, sessionId, classId, genderSectionId, sectionId,
                    groupId, startRoll, endRoll);
            return withHeldBack(ResponseEntity.ok())
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"admit-cards-no-routine.pdf\"")
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(pdf);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to generate admit cards by section (no routine)", e);
            return ResponseEntity.internalServerError().build();
        }
    }

    /** X-Held-Back: how many students were left out for an unpaid exam fee; X-Held-Back-Names: who (URL-encoded, comma-separated). */
    private ResponseEntity.BodyBuilder withHeldBack(ResponseEntity.BodyBuilder b) {
        java.util.List<String> held = admitCardPdfService.takeHeldBack();
        b.header("Access-Control-Expose-Headers", "X-Held-Back, X-Held-Back-Names");
        b.header("X-Held-Back", String.valueOf(held.size()));
        if (!held.isEmpty()) {
            String names = String.join(", ", held.subList(0, Math.min(held.size(), 40)));
            b.header("X-Held-Back-Names", java.net.URLEncoder.encode(names, java.nio.charset.StandardCharsets.UTF_8));
        }
        return b;
    }
}
