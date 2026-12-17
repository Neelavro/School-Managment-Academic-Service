package com.example.academic_service.dataprotection;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DataProtectionTest {

    @Test
    void dueOnlyAfterTheKeepingTime() {
        LocalDate left = StudentErasureService.leftOn(LocalDate.of(2018, 9, 1));
        assertEquals(LocalDate.of(2019, 9, 1), left);
        assertFalse(StudentErasureService.isDue(left, 7, LocalDate.of(2026, 8, 31)));
        assertTrue(StudentErasureService.isDue(left, 7, LocalDate.of(2026, 9, 1)));
        assertFalse(StudentErasureService.isDue(left, null, LocalDate.of(2090, 1, 1)));
        assertFalse(StudentErasureService.isDue(null, 7, LocalDate.of(2090, 1, 1)));
    }

    @Test
    void resultKeepsFiguresAndLosesNames() {
        String out = StudentErasureService.withoutIdentity("""
                {"gpa":1.50,"student":{"studentName":"Oliver Anderson","studentSystemId":"001001","fatherName":"Theo Anderson",
                "fatherPhone":"07700900525","totalMarks":189.50},"subjects":[{"subjectName":"Literacy"}]}""", "ERASED-5");
        assertFalse(out.contains("Anderson") || out.contains("07700900525") || out.contains("001001"), out);
        assertTrue(out.contains("189.50") && out.contains("Literacy") && out.contains("ERASED-5"), out);
    }

    @Test
    void exportPageEscapesValues() {
        String html = StudentDataExportService.html("001001", Map.of("Profile", List.of(Map.of("name_english", "<b>x</b>"))), LocalDate.of(2026, 12, 17));
        assertTrue(html.contains("&lt;b&gt;x&lt;/b&gt;") && html.contains("Name english"));
    }

    @Test
    void onlyFilesInTheImageFolder() {
        assertNull(StudentDataExportService.imageFile("http://h/images/.."));
        assertNull(StudentDataExportService.imageFile("http://h/other/a.jpg"));
        assertNotNull(StudentDataExportService.imageFile("http://h:8084/images/a.jpg"));
    }
}
