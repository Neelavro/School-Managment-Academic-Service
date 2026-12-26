package com.example.academic_service.service;

import com.example.academic_service.dto.result_dtos.AnnualProgressReportData;
import com.example.academic_service.dto.result_dtos.ProgressReportData;
import com.example.academic_service.entity.Enrollment;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Grand Final row: the average of the counted exams a student sat, ranked on those averages. */
class GrandFinalAverageTest {

    @Test
    void averagesTheExamsSatAndRanksOnTheAverage() {
        // Sample transcript: 899, 900 and 898 (2nd model test not sat) -> 899.
        // Student 2 sat all four with higher totals once added, but a lower average.
        Map<Long, List<ProgressReportData.StudentReport>> sat = Map.of(
                1L, List.of(exam(899, 5.0, true, 0), exam(900, 5.0, true, 0), exam(898, 5.0, true, 0)),
                2L, List.of(exam(880, 5.0, true, 0), exam(890, 5.0, true, 0), exam(885, 5.0, true, 0), exam(870, 5.0, true, 0)),
                3L, List.of(exam(950, 5.0, true, 0), exam(300, 0.0, false, 2)));
        Map<Long, AnnualProgressReportData.GrandFinal> gf = ResultService.buildGrandFinals(
                List.of(enrollment(1L, 1), enrollment(2L, 2), enrollment(3L, 3), enrollment(4L, 4)), sat, true, false);

        AnnualProgressReportData.GrandFinal a = gf.get(1L);
        assertEquals(0, new BigDecimal("899").compareTo(a.getTotalMarks()));
        assertEquals(5.0, a.getGpa());
        assertEquals(3, a.getExamsCounted());
        assertTrue(a.isPassed());
        assertEquals(1, a.getClassRank());

        AnnualProgressReportData.GrandFinal b = gf.get(2L);
        assertEquals(0, new BigDecimal("881.25").compareTo(b.getTotalMarks()));
        assertEquals(2, b.getClassRank(), "ranked on the average, not the sum (3525 > 2697)");

        AnnualProgressReportData.GrandFinal c = gf.get(3L);
        assertFalse(c.isPassed(), "a failed exam fails the Grand Final");
        assertEquals(0.0, c.getGpa());
        assertEquals(2, c.getFailedSubjectCount());
        assertNull(c.getClassRank());

        assertNull(gf.get(4L), "no exam sat: no Grand Final");
    }

    @Test
    void anExamMarkedAbsentFailsTheGrandFinalAndCountsAsZero() {
        // Sample LRDM transcript: Model Test 486, Half Yearly 489, absent from every Annual paper (Failed, 5 subjects).
        ProgressReportData.StudentReport annual = exam(0, 0.0, false, 5);
        annual.setSubjectResults(List.of(paper(false, "ABSENT"), paper(false, "ABSENT")));
        ProgressReportData.StudentReport model = exam(486, 5.0, true, 0);
        model.setSubjectResults(List.of(paper(true, null)));
        ProgressReportData.StudentReport notHeld = exam(0, 0.0, false, 2);
        notHeld.setSubjectResults(List.of(paper(false, null), paper(false, null)));

        assertTrue(ResultService.countsForGrandFinal(annual), "absent from the whole exam still counts");
        assertTrue(ResultService.countsForGrandFinal(model));
        assertTrue(ResultService.countsForGrandFinal(notHeld), "nothing entered: the exam row says Failed, so it counts");

        Map<Long, AnnualProgressReportData.GrandFinal> gf = ResultService.buildGrandFinals(
                List.of(enrollment(1L, 25), enrollment(2L, 26)),
                Map.of(1L, List.of(model, exam(489, 5.0, true, 0), annual),
                        2L, List.of(exam(400, 4.0, true, 0))), true, false);
        AnnualProgressReportData.GrandFinal g = gf.get(1L);
        assertFalse(g.isPassed());
        assertEquals(0, new BigDecimal("325").compareTo(g.getTotalMarks()), "(486 + 489 + 0) / 3");
        assertEquals(0.0, g.getGpa());
        assertEquals(0.0, g.getGpaWithout4th());
        assertEquals(5, g.getFailedSubjectCount());
        assertNull(g.getClassRank());
        assertNull(g.getSectionRank());
        assertEquals(1, gf.get(2L).getClassRank());
    }

    @Test
    void playToIbtedaieFourHifzAndNajiraRankOnTheAverageMarks() {
        assertTrue(ResultService.grandFinalRanksByAverage("PLAY"));
        assertTrue(ResultService.grandFinalRanksByAverage("G. NURSERY"));
        assertTrue(ResultService.grandFinalRanksByAverage("Ibtedaie  Three "));
        assertTrue(ResultService.grandFinalRanksByAverage("IBTEDAIE FOUR"));
        assertTrue(ResultService.grandFinalRanksByAverage("HIFZUL QURAN"));
        assertTrue(ResultService.grandFinalRanksByAverage("NAJIRA"));
        assertFalse(ResultService.grandFinalRanksByAverage("IBTEDAIE FIVE"));
        assertFalse(ResultService.grandFinalRanksByAverage("NURANI PLAY"));
        assertFalse(ResultService.grandFinalRanksByAverage(null));

        // Student 1: higher GPA, lower average. Student 2: lower GPA, higher average. Student 3 failed.
        Map<Long, List<ProgressReportData.StudentReport>> sat = Map.of(
                1L, List.of(exam(400, 5.0, true, 0), exam(410, 5.0, true, 0)),
                2L, List.of(exam(450, 4.5, true, 0), exam(460, 4.5, true, 0)),
                3L, List.of(exam(500, 5.0, true, 0), exam(100, 0.0, false, 3)));
        List<Enrollment> es = List.of(enrollment(1L, 1), enrollment(2L, 2), enrollment(3L, 3));

        Map<Long, AnnualProgressReportData.GrandFinal> byGpa = ResultService.buildGrandFinals(es, sat, true, false);
        assertEquals(1, byGpa.get(1L).getClassRank());
        assertEquals(2, byGpa.get(2L).getClassRank());

        Map<Long, AnnualProgressReportData.GrandFinal> byAverage = ResultService.buildGrandFinals(es, sat, false, false);
        assertEquals(1, byAverage.get(2L).getClassRank(), "455 average beats 405");
        assertEquals(2, byAverage.get(1L).getClassRank());
        assertFalse(byAverage.get(3L).isPassed(), "fail rule unchanged");
        assertNull(byAverage.get(3L).getClassRank());
    }

    @Test
    void dakhilNine2026RanksBySectionAcrossGroups() {
        assertTrue(ResultService.grandFinalMergesGroups("DAKHIL NINE", "2026"));
        assertFalse(ResultService.grandFinalMergesGroups("DAKHIL NINE", "2027"));
        assertFalse(ResultService.grandFinalMergesGroups("DAKHIL TEN", "2026"));

        // Science: boys 1, 2 (failed), girl 3. Humanities: boy 4, girl 5.
        List<Enrollment> science = List.of(enrollment(1L, 1, 1), enrollment(2L, 2, 1), enrollment(3L, 3, 2));
        List<Enrollment> humanities = List.of(enrollment(4L, 4, 1), enrollment(5L, 5, 2));
        Map<Long, AnnualProgressReportData.GrandFinal> sci = ResultService.buildGrandFinals(science, Map.of(
                1L, List.of(exam(800, 4.5, true, 0)), 2L, List.of(exam(900, 0.0, false, 1)),
                3L, List.of(exam(850, 5.0, true, 0))), true, true);
        Map<Long, AnnualProgressReportData.GrandFinal> hum = ResultService.buildGrandFinals(humanities, Map.of(
                4L, List.of(exam(700, 5.0, true, 0)), 5L, List.of(exam(840, 5.0, true, 0))), true, true);
        List<Enrollment> all = new java.util.ArrayList<>(science);
        all.addAll(humanities);

        // Only Humanities in the output (shift filter): still ranked against Science.
        ResultService.rankGrandFinalsAcrossGroups(all, List.of(sci, hum), List.of(hum), true);
        assertEquals(1, hum.get(4L).getSectionRank());
        assertEquals(2, hum.get(5L).getSectionRank());

        ResultService.rankGrandFinalsAcrossGroups(all, List.of(sci, hum), List.of(sci, hum), true);
        assertEquals(2, sci.get(1L).getSectionRank(), "GPA 4.5 after the Humanities boy's 5.0");
        assertEquals(1, sci.get(3L).getSectionRank());
        assertNull(sci.get(2L).getSectionRank(), "failed: no position");
        for (var part : List.of(sci, hum)) part.values().forEach(g ->
                assertEquals(g.getSectionRank(), g.getClassRank(), "class position is ranked within the section too"));
    }

    private static Enrollment enrollment(Long id, int roll, int genderSectionId) {
        Enrollment e = enrollment(id, roll);
        com.example.academic_service.entity.GenderSection gs = new com.example.academic_service.entity.GenderSection();
        gs.setId(genderSectionId);
        e.setGenderSection(gs);
        return e;
    }

    private static ProgressReportData.SubjectResult paper(boolean appeared, String status) {
        ProgressReportData.SubjectResult s = new ProgressReportData.SubjectResult();
        s.setAppeared(appeared);
        s.setStatus(status);
        return s;
    }

    private static ProgressReportData.StudentReport exam(int total, double gpa, boolean passed, int failed) {
        ProgressReportData.StudentReport r = new ProgressReportData.StudentReport();
        r.setTotalMarks(BigDecimal.valueOf(total));
        r.setOverallGpa(gpa);
        r.setGpaWithout4th(gpa);
        r.setPassed(passed);
        r.setFailedSubjectCount(failed);
        return r;
    }

    private static Enrollment enrollment(Long id, int roll) {
        Enrollment e = new Enrollment();
        e.setId(id);
        e.setClassRoll(roll);
        return e;
    }
}
