package com.example.academic_service.service;

import com.example.academic_service.dto.result_dtos.*;
import com.example.academic_service.entity.*;
import com.example.academic_service.entity.Class;
import com.example.academic_service.entity.Section;
import com.example.academic_service.entity.StudentGroup;
import com.example.academic_service.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ResultService {

    private final ExamSessionRepository examSessionRepository;
    private final ExamRoutineRepository examRoutineRepository;
    private final EnrollmentRepository enrollmentRepository;
    private final StudentMarkRepository studentMarkRepository;
    private final MarkingStructureRepository markingStructureRepository;
    private final MarkingStructureComponentRepository markingStructureComponentRepository;
    private final ClassSubjectGroupRepository classSubjectGroupRepository;
    private final GradeRepository gradeRepository;
    private final AcademicYearRepository academicYearRepository;
    private final StudentFourthSubjectOverrideRepository studentFourthSubjectOverrideRepository;
    private final SubjectRepository subjectRepository;
    private final SubSubjects subSubjects;

    // ─── SESSION RESULT ──────────────────────────────────────────────────────────

    public SessionResultResponse getSessionResult(Integer routineId, Integer subjectId, Integer classId, Integer genderSectionId, Long sectionId, Integer groupId) {
        ExamRoutine routine = examRoutineRepository.findById(routineId)
                .orElseThrow(() -> new RuntimeException("Exam routine not found: " + routineId));
        Integer examTypeId = routine.getExamType().getId();

        MarkingStructure structure = resolveMarkingStructure(examTypeId, classId, subjectId, groupId);
        Map<Integer, Integer> parentOf = subSubjects.parentOf(classId);
        List<Integer> childIds = SubSubjects.childrenOf(parentOf).getOrDefault(subjectId, Collections.emptyList());
        List<MarkingStructureComponent> components = subSubjects.componentsFor(structure,
                markingStructureComponentRepository.findAllByMarkingStructureAndDeletedAtIsNull(structure), childIds, groupId);

        Class examClass = structure.getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);

        Integer routineAcademicYearId = routine.getAcademicYear() != null ? routine.getAcademicYear().getId() : null;
        List<Enrollment> enrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, routineAcademicYearId, null, genderSectionId, sectionId, groupId, null, null);
        List<Long> enrollmentIds = enrollments.stream().map(Enrollment::getId).collect(Collectors.toList());

        List<StudentMark> marks = loadSubjectMarks(enrollmentIds, routineId, subjectId, childIds, parentOf);

        Map<Long, Map<Integer, StudentMark>> markMap = new HashMap<>();
        Map<Long, String> enrollmentStatuses = new HashMap<>();
        for (StudentMark m : marks) {
            if ("EXPELLED".equals(m.getStatus())) enrollmentStatuses.put(m.getEnrollmentId(), "EXPELLED");
            else if ("ABSENT".equals(m.getStatus())) enrollmentStatuses.putIfAbsent(m.getEnrollmentId(), "ABSENT");
            if ("ABSENT".equals(m.getStatus()) || "EXPELLED".equals(m.getStatus())) continue;
            markMap.computeIfAbsent(m.getEnrollmentId(), k -> new HashMap<>())
                    .put(m.getExamComponent().getId(), m);
        }

        List<SessionResultResponse.ComponentInfo> componentInfos = components.stream().map(c -> {
            SessionResultResponse.ComponentInfo ci = new SessionResultResponse.ComponentInfo();
            ci.setExamComponentId(c.getExamComponent().getId());
            ci.setExamComponentName(c.getExamComponent().getName());
            ci.setMaxMarks(c.getMaxMarks());
            ci.setPassMarks(c.getPassMarks());
            return ci;
        }).collect(Collectors.toList());

        List<SessionResultResponse.StudentSessionResult> studentRows = enrollments.stream().map(enrollment -> {
            SessionResultResponse.StudentSessionResult row = new SessionResultResponse.StudentSessionResult();
            row.setEnrollmentId(enrollment.getId());
            row.setStudentSystemId(enrollment.getStudentSystemId());
            row.setStudentName(enrollment.getStudent() != null ? enrollment.getStudent().getNameEnglish() : null);
            row.setClassRoll(enrollment.getClassRoll());

            Map<Integer, StudentMark> studentMarkMap = markMap.getOrDefault(enrollment.getId(), Collections.emptyMap());
            boolean appeared = !studentMarkMap.isEmpty();
            row.setAppeared(appeared);
            if (!appeared) row.setStatus(enrollmentStatuses.get(enrollment.getId()));

            List<SessionResultResponse.ComponentMark> componentMarks = components.stream().map(c -> {
                SessionResultResponse.ComponentMark cm = new SessionResultResponse.ComponentMark();
                cm.setExamComponentId(c.getExamComponent().getId());
                cm.setExamComponentName(c.getExamComponent().getName());
                cm.setMaxMarks(c.getMaxMarks());
                cm.setPassMarks(c.getPassMarks());
                StudentMark m = studentMarkMap.get(c.getExamComponent().getId());
                if (m != null && m.getMarksObtained() != null) {
                    cm.setMarksObtained(m.getMarksObtained());
                    boolean compPassed = c.getPassMarks() != null
                            ? m.getMarksObtained().compareTo(BigDecimal.valueOf(c.getPassMarks())) >= 0
                            : true;
                    cm.setPassed(compPassed);
                }
                return cm;
            }).collect(Collectors.toList());

            row.setComponentMarks(componentMarks);

            if (appeared) {
                BigDecimal total = componentMarks.stream()
                        .filter(cm -> cm.getMarksObtained() != null)
                        .map(SessionResultResponse.ComponentMark::getMarksObtained)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                row.setMarksObtained(total);
                row.setMaxMarks(structure.getTotalMarks());

                Grade grade = resolveGradeByPercentage(total, structure.getTotalMarks(), sortedGrades);
                Map<Integer, BigDecimal> compMarkMap = new HashMap<>();
                for (SessionResultResponse.ComponentMark cm : componentMarks) {
                    if (cm.getMarksObtained() != null)
                        compMarkMap.put(cm.getExamComponentId(), cm.getMarksObtained());
                }
                boolean passed = isSubjectPassed(total, structure.getPassMarks(), grade, components, compMarkMap);
                if (!passed) grade = getFailGrade(sortedGrades);
                if (grade != null) {
                    row.setGradeName(grade.getName());
                    row.setGpaValue(grade.getGpaValue());
                }
                row.setPassed(passed);
            }
            return row;
        }).collect(Collectors.toList());

        studentRows.sort(Comparator.comparingInt(r -> r.getClassRoll() != null ? r.getClassRoll() : Integer.MAX_VALUE));

        SessionResultResponse response = new SessionResultResponse();
        response.setRoutineId(routineId);
        response.setSubjectId(subjectId);
        response.setClassName(examClass.getName());
        response.setSubjectName(structure.getSubject().getName());
        response.setExamTypeName(routine.getExamType().getName());
        response.setExamRoutineTitle(routine.getTitle());
        response.setTotalMarks(structure.getTotalMarks());
        response.setPassMarks(structure.getPassMarks());
        response.setUseGpaForResult(Boolean.TRUE.equals(examClass.getUseGpaForResult()));
        response.setComponents(componentInfos);
        response.setStudents(studentRows);
        return response;
    }

    // ─── ROUTINE RESULT ──────────────────────────────────────────────────────────

    public RoutineResultResponse getRoutineResult(Integer examRoutineId, Integer classId, Integer shiftId, Integer genderSectionId, Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        ExamRoutine routine = examRoutineRepository.findById(examRoutineId)
                .orElseThrow(() -> new RuntimeException("Exam routine not found: " + examRoutineId));

        List<ExamSession> rawSessions = deduplicateBySubject(examSessionRepository
                .findForRoutineAndClassWithGroupFilter(examRoutineId, classId, groupId));
        if (rawSessions.isEmpty()) throw new RuntimeException("No exam sessions found for this routine and class");

        Class examClass = rawSessions.get(0).getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> defaultFourthSubjectIds = loadFourthSubjectIds(classId, groupId);
        Map<Integer, Integer> mergeGroupMap = loadMergeGroupMap(classId, groupId);
        Map<Integer, Integer> mergeOrderMap = loadMergeOrderMap(classId, groupId);
        Map<Integer, Integer> subjectOrderMap = loadSubjectOrderMap();
        final List<ExamSession> sessions = sortSessionsByMergeOrder(rawSessions, mergeGroupMap, mergeOrderMap, subjectOrderMap);

        Integer routineAcademicYearId = routine.getAcademicYear() != null ? routine.getAcademicYear().getId() : null;
        // load ALL class enrollments for rank computation
        List<Enrollment> allEnrollments = enrollmentRepository.findAllByClassIdAndFilters(classId, routineAcademicYearId, null, null, null, groupId, null, null);
        SessionDataBundle bundle = loadSessionData(sessions, classId, allEnrollments);

        Map<Long, Integer> overrideMap = loadOverrideMap(allEnrollments);
        Map<Long, Set<Integer>> compulsoryMap = loadCompulsoryMap(allEnrollments);
        Set<Integer> includedFourthSubjectIds = buildIncludedFourthSubjectIds(overrideMap, compulsoryMap);

        // compute totals for every student in the class
        Map<Long, BigDecimal> totalMarksMap = new HashMap<>();
        Map<Long, Double> gpaMap = new HashMap<>();
        Map<Long, Boolean> passedMap = new HashMap<>();

        for (Enrollment enrollment : allEnrollments) {
            Set<Integer> fourthSubjectIds = buildStudentFourthSet(enrollment.getId(), overrideMap, compulsoryMap);
            List<Double> mandatoryGpas = new ArrayList<>();
            Double fourthGpa = null;
            BigDecimal grandTotal = BigDecimal.ZERO;
            BigDecimal fourthTotal = BigDecimal.ZERO;
            boolean overallPassed = true;
            Map<Integer, BigDecimal> mgObtained = new HashMap<>();
            Map<Integer, Integer> mgTotalMax = new HashMap<>();
            Map<Integer, Integer> mgPassMarks = new HashMap<>();
            Map<Integer, Boolean> mgAnyAppeared = new HashMap<>();
            Map<Integer, Map<Integer, BigDecimal>> mgCompObtained = new HashMap<>();
            Map<Integer, Map<Integer, Integer>> mgCompPassMarks = new HashMap<>();

            for (ExamSession s : sessions) {
                if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
                if (defaultFourthSubjectIds.contains(s.getSubject().getId()) && !fourthSubjectIds.contains(s.getSubject().getId())) continue;
                if (!sessionAppliesToStudent(s, enrollment)) continue;
                MarkingStructure structure = bundle.sessionStructureMap.get(s.getId());
                List<MarkingStructureComponent> components = bundle.sessionComponentsMap.get(s.getId());
                boolean isFourth = isChosenFourth(enrollment.getId(), s.getSubject().getId(), overrideMap);
                Integer mergeGroupId = isFourth ? null : mergeGroupMap.get(s.getSubject().getId());
                Map<Integer, BigDecimal> compMarks = bundle.markMap
                        .getOrDefault(enrollment.getId(), Collections.emptyMap())
                        .getOrDefault(s.getSubject().getId(), Collections.emptyMap());
                boolean appeared = !compMarks.isEmpty();
                BigDecimal total = sumComponentMarks(components, compMarks);

                if (mergeGroupId != null) {
                    if (appeared) grandTotal = grandTotal.add(total);
                    mgObtained.merge(mergeGroupId, total, BigDecimal::add);
                    mgTotalMax.merge(mergeGroupId, structure.getTotalMarks(), Integer::sum);
                    if (structure.getPassMarks() != null) mgPassMarks.merge(mergeGroupId, structure.getPassMarks(), Integer::sum);
                    mgAnyAppeared.merge(mergeGroupId, appeared, Boolean::logicalOr);
                    for (MarkingStructureComponent comp : components) {
                        if (comp.getPassMarks() != null && appeared) {
                            int cid = comp.getExamComponent().getId();
                            BigDecimal cm = compMarks.getOrDefault(cid, BigDecimal.ZERO);
                            mgCompObtained.computeIfAbsent(mergeGroupId, k -> new HashMap<>()).merge(cid, cm, BigDecimal::add);
                            mgCompPassMarks.computeIfAbsent(mergeGroupId, k -> new HashMap<>()).merge(cid, comp.getPassMarks(), Integer::sum);
                        }
                    }
                } else if (appeared) {
                    Grade grade = resolveGradeByPercentage(total, structure.getTotalMarks(), sortedGrades);
                    boolean passed = isSubjectPassed(total, structure.getPassMarks(), grade, components, compMarks);
                    if (!passed) grade = getFailGrade(sortedGrades);
                    if (!isFourth) {
                        grandTotal = grandTotal.add(total);
                        if (grade != null) mandatoryGpas.add(grade.getGpaValue());
                        if (!passed) overallPassed = false;
                    } else {
                        fourthTotal = fourthTotal.add(total);
                        if (grade != null && s.getSubject().getId().equals(overrideMap.get(enrollment.getId())))
                            fourthGpa = grade.getGpaValue();
                    }
                } else if (!isFourth) {
                    overallPassed = false;
                }
            }

            for (Integer subId : bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet())) {
                Integer gid = mergeGroupMap.get(subId);
                if (gid != null && mgObtained.containsKey(gid)) {
                    mgObtained.remove(gid); mgTotalMax.remove(gid); mgPassMarks.remove(gid);
                    mgAnyAppeared.remove(gid); mgCompObtained.remove(gid); mgCompPassMarks.remove(gid);
                    overallPassed = false;
                }
            }
            if (applyMergeGroupGpas(mgObtained, mgTotalMax, mgPassMarks, mgCompObtained, mgCompPassMarks, mgAnyAppeared, sortedGrades, mandatoryGpas) > 0)
                overallPassed = false;

            totalMarksMap.put(enrollment.getId(), withFourth(grandTotal, fourthTotal, overallPassed));
            passedMap.put(enrollment.getId(), overallPassed);
            if (!mandatoryGpas.isEmpty())
                gpaMap.put(enrollment.getId(), round2(computeOverallGpa(mandatoryGpas, fourthGpa, sortedGrades)));
        }

        // compute rank maps across all scopes
        RankMaps rankMaps = computeRankMaps(allEnrollments, totalMarksMap, gpaMap, passedMap, examClass, routineAcademicYearId);

        // build subject infos (group-level default for the column header)
        List<RoutineResultResponse.SubjectInfo> subjectInfos = sessions.stream()
                .filter(s -> bundle.sessionStructureMap.containsKey(s.getId()))
                .filter(s -> !defaultFourthSubjectIds.contains(s.getSubject().getId()) || includedFourthSubjectIds.contains(s.getSubject().getId()))
                .map(s -> {
                    MarkingStructure ms = bundle.sessionStructureMap.get(s.getId());
                    RoutineResultResponse.SubjectInfo si = new RoutineResultResponse.SubjectInfo();
                    si.setSubjectId(s.getSubject().getId());
                    si.setSubjectName(s.getSubject().getName());
                    si.setFourthSubject(defaultFourthSubjectIds.contains(s.getSubject().getId()));
                    si.setTotalMarks(ms.getTotalMarks());
                    si.setPassMarks(ms.getPassMarks());
                    return si;
                }).collect(Collectors.toList());

        // filter enrollments for display
        List<Enrollment> filteredEnrollments = allEnrollments.stream()
                .filter(e -> matchesFilter(e, shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll))
                .collect(Collectors.toList());

        // build student rows for filtered enrollments
        List<RoutineResultResponse.StudentResultRow> studentRows = filteredEnrollments.stream().map(enrollment -> {
            Set<Integer> fourthSubjectIds = buildStudentFourthSet(enrollment.getId(), overrideMap, compulsoryMap);
            RoutineResultResponse.StudentResultRow row = new RoutineResultResponse.StudentResultRow();
            row.setEnrollmentId(enrollment.getId());
            row.setStudentSystemId(enrollment.getStudentSystemId());
            row.setStudentName(enrollment.getStudent() != null ? enrollment.getStudent().getNameEnglish() : null);
            row.setClassRoll(enrollment.getClassRoll());
            if (enrollment.getGenderSection() != null) {
                row.setGenderSectionId(enrollment.getGenderSection().getId());
                row.setGenderSectionName(enrollment.getGenderSection().getGenderName());
            }
            if (enrollment.getSection() != null) {
                row.setSectionId(enrollment.getSection().getId());
                row.setSectionName(enrollment.getSection().getSectionName());
            }
            if (enrollment.getStudentGroup() != null) {
                row.setGroupId(enrollment.getStudentGroup().getId());
                row.setGroupName(enrollment.getStudentGroup().getGroupName());
            }
            RoutineResultResponse.Merit merit = new RoutineResultResponse.Merit();
            merit.setClassRank(rankMaps.classRankMap.get(enrollment.getId()));
            merit.setGenderSectionRank(rankMaps.genderSectionRankMap.get(enrollment.getId()));
            merit.setSectionRank(rankMaps.sectionRankMap.get(enrollment.getId()));
            merit.setGroupRank(rankMaps.groupRankMap.get(enrollment.getId()));
            row.setMerit(merit);

            List<RoutineResultResponse.SubjectResult> subjectResults = new ArrayList<>();
            List<Double> mandatoryGpas = new ArrayList<>();
            Double fourthGpa = null;
            BigDecimal grandTotal = BigDecimal.ZERO;
            BigDecimal fourthTotal = BigDecimal.ZERO;
            boolean overallPassed = true;
            Map<Integer, BigDecimal> mgObtained = new HashMap<>();
            Map<Integer, Integer> mgTotalMax = new HashMap<>();
            Map<Integer, Integer> mgPassMarks = new HashMap<>();
            Map<Integer, Boolean> mgAnyAppeared = new HashMap<>();
            Map<Integer, Map<Integer, BigDecimal>> mgCompObtained = new HashMap<>();
            Map<Integer, Map<Integer, Integer>> mgCompPassMarks = new HashMap<>();
            Map<Integer, Grade> mergedGrades = new HashMap<>();

            for (ExamSession s : sessions) {
                if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
                if (defaultFourthSubjectIds.contains(s.getSubject().getId()) && !fourthSubjectIds.contains(s.getSubject().getId())) continue;
                if (!sessionAppliesToStudent(s, enrollment)) continue;
                MarkingStructure structure = bundle.sessionStructureMap.get(s.getId());
                List<MarkingStructureComponent> components = bundle.sessionComponentsMap.get(s.getId());
                boolean isFourth = isChosenFourth(enrollment.getId(), s.getSubject().getId(), overrideMap);
                Integer mergeGroupId = isFourth ? null : mergeGroupMap.get(s.getSubject().getId());
                Map<Integer, BigDecimal> compMarks = bundle.markMap
                        .getOrDefault(enrollment.getId(), Collections.emptyMap())
                        .getOrDefault(s.getSubject().getId(), Collections.emptyMap());
                boolean appeared = !compMarks.isEmpty();
                BigDecimal total = sumComponentMarks(components, compMarks);

                RoutineResultResponse.SubjectResult sr = new RoutineResultResponse.SubjectResult();
                sr.setSubjectId(s.getSubject().getId());
                sr.setMaxMarks(structure.getTotalMarks());
                sr.setFourthSubject(isFourth);
                sr.setAppeared(appeared);
                if (!appeared) {
                    int sid = s.getSubject().getId();
                    if (bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet()).contains(sid))
                        sr.setStatus("EXPELLED");
                    else if (bundle.absentSubjects.getOrDefault(enrollment.getId(), Collections.emptySet()).contains(sid))
                        sr.setStatus("ABSENT");
                }

                if (appeared) {
                    sr.setMarksObtained(total);
                    Grade grade = resolveGradeByPercentage(total, structure.getTotalMarks(), sortedGrades);
                    boolean passed = isSubjectPassed(total, structure.getPassMarks(), grade, components, compMarks);
                    if (!passed) grade = getFailGrade(sortedGrades);
                    if (grade != null) { sr.setGradeName(grade.getName()); sr.setGpaValue(grade.getGpaValue()); }
                    sr.setPassed(passed);
                    if (mergeGroupId != null) {
                        grandTotal = grandTotal.add(total);
                        mgObtained.merge(mergeGroupId, total, BigDecimal::add);
                        mgTotalMax.merge(mergeGroupId, structure.getTotalMarks(), Integer::sum);
                        if (structure.getPassMarks() != null) mgPassMarks.merge(mergeGroupId, structure.getPassMarks(), Integer::sum);
                        mgAnyAppeared.merge(mergeGroupId, true, Boolean::logicalOr);
                        for (MarkingStructureComponent comp : components) {
                            if (comp.getPassMarks() != null) {
                                int cid = comp.getExamComponent().getId();
                                BigDecimal cm = compMarks.getOrDefault(cid, BigDecimal.ZERO);
                                mgCompObtained.computeIfAbsent(mergeGroupId, k -> new HashMap<>()).merge(cid, cm, BigDecimal::add);
                                mgCompPassMarks.computeIfAbsent(mergeGroupId, k -> new HashMap<>()).merge(cid, comp.getPassMarks(), Integer::sum);
                            }
                        }
                    } else if (!isFourth) {
                        grandTotal = grandTotal.add(total);
                        if (grade != null) mandatoryGpas.add(grade.getGpaValue());
                        if (!passed) overallPassed = false;
                    } else {
                        fourthTotal = fourthTotal.add(total);
                        if (grade != null && s.getSubject().getId().equals(overrideMap.get(enrollment.getId())))
                            fourthGpa = grade.getGpaValue();
                    }
                } else if (mergeGroupId != null) {
                    mgObtained.merge(mergeGroupId, BigDecimal.ZERO, BigDecimal::add);
                    mgTotalMax.merge(mergeGroupId, structure.getTotalMarks(), Integer::sum);
                    if (structure.getPassMarks() != null) mgPassMarks.merge(mergeGroupId, structure.getPassMarks(), Integer::sum);
                    mgAnyAppeared.merge(mergeGroupId, false, Boolean::logicalOr);
                } else if (!isFourth) {
                    overallPassed = false;
                }
                subjectResults.add(sr);
            }

            for (Integer subId : bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet())) {
                Integer gid = mergeGroupMap.get(subId);
                if (gid != null && mgObtained.containsKey(gid)) {
                    mgObtained.remove(gid); mgTotalMax.remove(gid); mgPassMarks.remove(gid);
                    mgAnyAppeared.remove(gid); mgCompObtained.remove(gid); mgCompPassMarks.remove(gid);
                    overallPassed = false;
                    putIfNotNull(mergedGrades, gid, getFailGrade(sortedGrades));
                }
            }
            if (applyMergeGroupGpas(mgObtained, mgTotalMax, mgPassMarks, mgCompObtained, mgCompPassMarks, mgAnyAppeared, sortedGrades, mandatoryGpas, mergedGrades) > 0)
                overallPassed = false;
            for (RoutineResultResponse.SubjectResult sr : subjectResults) {
                Integer gid = sr.isFourthSubject() ? null : mergeGroupMap.get(sr.getSubjectId());
                if (gid == null) continue;
                sr.setMergeGroupId(gid);
                Grade g = mergedGrades.get(gid);
                if (g != null) { sr.setMergedGradeName(g.getName()); sr.setMergedGpaValue(g.getGpaValue()); }
            }

            row.setSubjectResults(subjectResults);
            row.setTotalMarks(withFourth(grandTotal, fourthTotal, overallPassed));
            row.setOverallGpa(overallPassed && !mandatoryGpas.isEmpty()
                    ? round2(computeOverallGpa(mandatoryGpas, fourthGpa, sortedGrades)) : 0.0);
            row.setPassed(overallPassed);
            if (!overallPassed) {
                merit.setClassRank(null); merit.setGenderSectionRank(null);
                merit.setSectionRank(null); merit.setGroupRank(null);
            }
            return row;
        }).collect(Collectors.toList());

        studentRows.sort(Comparator.comparingInt(r -> r.getClassRoll() != null ? r.getClassRoll() : Integer.MAX_VALUE));

        RoutineResultResponse response = new RoutineResultResponse();
        response.setExamRoutineId(examRoutineId);
        response.setRoutineTitle(routine.getTitle());
        response.setExamTypeName(routine.getExamType().getName());
        response.setClassName(examClass.getName());
        response.setUseGpaForResult(Boolean.TRUE.equals(examClass.getUseGpaForResult()));
        response.setSubjects(subjectInfos);
        response.setStudents(studentRows);
        return response;
    }

    // ─── ANNUAL RESULT ───────────────────────────────────────────────────────────

    public AnnualResultResponse getAnnualResult(Integer academicYearId, Integer classId, Integer shiftId, Integer genderSectionId, Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        AcademicYear year = academicYearRepository.findById(academicYearId)
                .orElseThrow(() -> new RuntimeException("Academic year not found: " + academicYearId));

        List<ExamSession> sessions = deduplicateByRoutineAndSubject(examSessionRepository
                .findForAnnualByClassWithGroupFilter(academicYearId, classId, groupId));
        if (sessions.isEmpty()) throw new RuntimeException("No exam sessions found for this academic year and class");

        Class examClass = sessions.get(0).getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> defaultFourthSubjectIds = loadFourthSubjectIds(classId, groupId);
        Map<Integer, Integer> mergeGroupMap = loadMergeGroupMap(classId, groupId);
        Map<Integer, Integer> mergeOrderMap = loadMergeOrderMap(classId, groupId);
        Map<Integer, Integer> subjectOrderMap = loadSubjectOrderMap();

        // load ALL class enrollments for rank computation
        List<Enrollment> allEnrollments = enrollmentRepository.findAllByClassIdAndFilters(classId, academicYearId, null, null, null, groupId, null, null);
        AnnualDataBundle bundle = loadAnnualData(sessions, classId, allEnrollments);

        Map<Long, Integer> overrideMap = loadOverrideMap(allEnrollments);
        Map<Long, Set<Integer>> compulsoryMap = loadCompulsoryMap(allEnrollments);
        Set<Integer> includedFourthSubjectIds = buildIncludedFourthSubjectIds(overrideMap, compulsoryMap);

        Map<Integer, String> subjectNameMap = sessions.stream()
                .collect(Collectors.toMap(s -> s.getSubject().getId(), s -> s.getSubject().getName(), (a, b) -> a));
        List<Integer> orderedSubjectIds = sortSubjectIdsByMergeOrder(
                bundle.sessionsBySubject.keySet().stream()
                        .filter(sid -> !defaultFourthSubjectIds.contains(sid) || includedFourthSubjectIds.contains(sid))
                        .sorted().collect(Collectors.toList()),
                mergeGroupMap, mergeOrderMap, subjectOrderMap);

        List<AnnualResultResponse.RoutineInfo> routineInfos = sessions.stream()
                .map(ExamSession::getExamRoutine)
                .collect(Collectors.toMap(ExamRoutine::getId, r -> r, (a, b) -> a))
                .entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> {
                    AnnualResultResponse.RoutineInfo ri = new AnnualResultResponse.RoutineInfo();
                    ri.setRoutineId(entry.getValue().getId());
                    ri.setRoutineTitle(entry.getValue().getTitle());
                    ri.setExamTypeName(entry.getValue().getExamType().getName());
                    return ri;
                }).collect(Collectors.toList());

        // compute totals for every student in the class
        Map<Long, BigDecimal> totalScaledMap = new HashMap<>();
        Map<Long, Double> gpaMap = new HashMap<>();
        Map<Long, Boolean> passedMap = new HashMap<>();

        for (Enrollment enrollment : allEnrollments) {
            Set<Integer> fourthSubjectIds = buildStudentFourthSet(enrollment.getId(), overrideMap, compulsoryMap);
            List<Double> mandatoryGpas = new ArrayList<>();
            Double fourthGpa = null;
            BigDecimal grandTotalRaw = BigDecimal.ZERO;
            int grandMaxRaw = 0;
            BigDecimal fourthRaw = BigDecimal.ZERO;
            int fourthMax = 0;
            boolean overallPassed = true;
            Map<Integer, BigDecimal> mgObtained = new HashMap<>();
            Map<Integer, Integer> mgTotalMax = new HashMap<>();
            Map<Integer, Boolean> mgAnyAppeared = new HashMap<>();

            for (Integer subjectId : orderedSubjectIds) {
                if (defaultFourthSubjectIds.contains(subjectId) && !fourthSubjectIds.contains(subjectId)) continue;
                if (!subjectAppliesToStudent(subjectId, bundle.sessionsBySubject, enrollment)) continue;
                AnnualSubjectData asd = computeAnnualSubjectData(subjectId, bundle, enrollment.getId(), sortedGrades);
                if (asd == null) continue;
                boolean isFourth = isChosenFourth(enrollment.getId(), subjectId, overrideMap);
                Integer mergeGroupId = isFourth ? null : mergeGroupMap.get(subjectId);
                if (mergeGroupId != null) {
                    if (asd.appeared && asd.totalMax > 0) {
                        grandTotalRaw = grandTotalRaw.add(asd.totalObtained);
                        grandMaxRaw += asd.totalMax;
                        mgObtained.merge(mergeGroupId, asd.totalObtained, BigDecimal::add);
                        mgTotalMax.merge(mergeGroupId, asd.totalMax, Integer::sum);
                        mgAnyAppeared.merge(mergeGroupId, true, Boolean::logicalOr);
                    } else {
                        mgObtained.merge(mergeGroupId, BigDecimal.ZERO, BigDecimal::add);
                        mgTotalMax.merge(mergeGroupId, asd.totalMax, Integer::sum);
                        mgAnyAppeared.merge(mergeGroupId, false, Boolean::logicalOr);
                    }
                } else if (asd.appeared && asd.totalMax > 0) {
                    if (!isFourth) {
                        grandTotalRaw = grandTotalRaw.add(asd.totalObtained);
                        grandMaxRaw += asd.totalMax;
                        if (asd.grade != null) mandatoryGpas.add(asd.grade.getGpaValue());
                        if (!asd.passed) overallPassed = false;
                    } else {
                        fourthRaw = fourthRaw.add(asd.totalObtained);
                        fourthMax += asd.totalMax;
                        if (asd.grade != null && subjectId.equals(overrideMap.get(enrollment.getId())))
                            fourthGpa = asd.grade.getGpaValue();
                    }
                } else if (!isFourth) {
                    overallPassed = false;
                }
            }

            for (Integer subId : bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet())) {
                Integer gid = mergeGroupMap.get(subId);
                if (gid != null && mgObtained.containsKey(gid)) {
                    mgObtained.remove(gid); mgTotalMax.remove(gid); mgAnyAppeared.remove(gid);
                    overallPassed = false;
                }
            }
            if (applyMergeGroupGpas(mgObtained, mgTotalMax, Collections.emptyMap(), new HashMap<>(), new HashMap<>(), mgAnyAppeared, sortedGrades, mandatoryGpas) > 0)
                overallPassed = false;

            if (overallPassed) { grandTotalRaw = grandTotalRaw.add(fourthRaw); grandMaxRaw += fourthMax; }
            BigDecimal scaled = grandMaxRaw > 0
                    ? grandTotalRaw.multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(grandMaxRaw), 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            totalScaledMap.put(enrollment.getId(), scaled);
            passedMap.put(enrollment.getId(), overallPassed);
            if (!mandatoryGpas.isEmpty())
                gpaMap.put(enrollment.getId(), round2(computeOverallGpa(mandatoryGpas, fourthGpa, sortedGrades)));
        }

        // compute rank maps
        RankMaps rankMaps = computeRankMaps(allEnrollments, totalScaledMap, gpaMap, passedMap, examClass, academicYearId);

        // group-level default for column headers
        List<AnnualResultResponse.SubjectInfo> subjectInfos = orderedSubjectIds.stream()
                .filter(sid -> bundle.sessionsBySubject.get(sid).stream().anyMatch(s -> bundle.sessionStructureMap.containsKey(s.getId())))
                .map(sid -> {
                    AnnualResultResponse.SubjectInfo si = new AnnualResultResponse.SubjectInfo();
                    si.setSubjectId(sid);
                    si.setSubjectName(subjectNameMap.get(sid));
                    si.setFourthSubject(defaultFourthSubjectIds.contains(sid));
                    return si;
                }).collect(Collectors.toList());

        // filter enrollments for display
        List<Enrollment> filteredEnrollments = allEnrollments.stream()
                .filter(e -> matchesFilter(e, shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll))
                .collect(Collectors.toList());

        List<AnnualResultResponse.StudentResultRow> studentRows = filteredEnrollments.stream().map(enrollment -> {
            Set<Integer> fourthSubjectIds = buildStudentFourthSet(enrollment.getId(), overrideMap, compulsoryMap);
            AnnualResultResponse.StudentResultRow row = new AnnualResultResponse.StudentResultRow();
            row.setEnrollmentId(enrollment.getId());
            row.setStudentSystemId(enrollment.getStudentSystemId());
            row.setStudentName(enrollment.getStudent() != null ? enrollment.getStudent().getNameEnglish() : null);
            row.setClassRoll(enrollment.getClassRoll());
            if (enrollment.getGenderSection() != null) {
                row.setGenderSectionId(enrollment.getGenderSection().getId());
                row.setGenderSectionName(enrollment.getGenderSection().getGenderName());
            }
            if (enrollment.getSection() != null) {
                row.setSectionId(enrollment.getSection().getId());
                row.setSectionName(enrollment.getSection().getSectionName());
            }
            if (enrollment.getStudentGroup() != null) {
                row.setGroupId(enrollment.getStudentGroup().getId());
                row.setGroupName(enrollment.getStudentGroup().getGroupName());
            }
            AnnualResultResponse.Merit merit = new AnnualResultResponse.Merit();
            merit.setClassRank(rankMaps.classRankMap.get(enrollment.getId()));
            merit.setGenderSectionRank(rankMaps.genderSectionRankMap.get(enrollment.getId()));
            merit.setSectionRank(rankMaps.sectionRankMap.get(enrollment.getId()));
            merit.setGroupRank(rankMaps.groupRankMap.get(enrollment.getId()));
            row.setMerit(merit);

            List<AnnualResultResponse.SubjectResult> subjectResults = new ArrayList<>();
            List<Double> mandatoryGpas = new ArrayList<>();
            Double fourthGpa = null;
            BigDecimal grandTotalRaw = BigDecimal.ZERO;
            int grandMaxRaw = 0;
            BigDecimal fourthRaw = BigDecimal.ZERO;
            int fourthMax = 0;
            boolean overallPassed = true;
            int failedCount = 0;
            Map<Integer, BigDecimal> mgObtained = new HashMap<>();
            Map<Integer, Integer> mgTotalMax = new HashMap<>();
            Map<Integer, Boolean> mgAnyAppeared = new HashMap<>();
            Map<Integer, Grade> mergedGrades = new HashMap<>();

            for (Integer subjectId : orderedSubjectIds) {
                if (defaultFourthSubjectIds.contains(subjectId) && !fourthSubjectIds.contains(subjectId)) continue;
                if (!subjectAppliesToStudent(subjectId, bundle.sessionsBySubject, enrollment)) continue;
                AnnualSubjectData asd = computeAnnualSubjectData(subjectId, bundle, enrollment.getId(), sortedGrades);
                if (asd == null) continue;
                boolean isFourth = isChosenFourth(enrollment.getId(), subjectId, overrideMap);
                Integer mergeGroupId = isFourth ? null : mergeGroupMap.get(subjectId);

                AnnualResultResponse.SubjectResult sr = new AnnualResultResponse.SubjectResult();
                sr.setSubjectId(subjectId);
                sr.setMaxMarksRaw(asd.totalMax);
                sr.setFourthSubject(isFourth);
                sr.setAppeared(asd.appeared);
                if (!asd.appeared && bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet()).contains(subjectId))
                    sr.setStatus("EXPELLED");
                else if (!asd.appeared)
                    sr.setStatus(asd.routineBreakdowns.stream().map(r -> r.status).filter(Objects::nonNull).findFirst().orElse(null));
                sr.setRoutineBreakdowns(asd.routineBreakdowns.stream().map(rbd -> {
                    AnnualResultResponse.RoutineBreakdown rb = new AnnualResultResponse.RoutineBreakdown();
                    rb.setRoutineId(rbd.routineId);
                    rb.setMarksObtained(rbd.marksObtained);
                    rb.setMaxMarks(rbd.maxMarks);
                    rb.setAppeared(rbd.appeared);
                    rb.setStatus(rbd.status);
                    if (rbd.grade != null) { rb.setGradeName(rbd.grade.getName()); rb.setGpaValue(rbd.grade.getGpaValue()); }
                    rb.setPassed(rbd.passed);
                    return rb;
                }).collect(Collectors.toList()));

                if (asd.appeared && asd.totalMax > 0) {
                    sr.setMarksRaw(asd.totalObtained);
                    sr.setMarksScaled(asd.scaled);
                    if (asd.grade != null) { sr.setGradeName(asd.grade.getName()); sr.setGpaValue(asd.grade.getGpaValue()); }
                    sr.setPassed(asd.passed);
                    if (mergeGroupId != null) {
                        grandTotalRaw = grandTotalRaw.add(asd.totalObtained);
                        grandMaxRaw += asd.totalMax;
                        mgObtained.merge(mergeGroupId, asd.totalObtained, BigDecimal::add);
                        mgTotalMax.merge(mergeGroupId, asd.totalMax, Integer::sum);
                        mgAnyAppeared.merge(mergeGroupId, true, Boolean::logicalOr);
                    } else if (!isFourth) {
                        grandTotalRaw = grandTotalRaw.add(asd.totalObtained);
                        grandMaxRaw += asd.totalMax;
                        if (asd.grade != null) mandatoryGpas.add(asd.grade.getGpaValue());
                        if (!asd.passed) { overallPassed = false; failedCount++; }
                    } else {
                        fourthRaw = fourthRaw.add(asd.totalObtained);
                        fourthMax += asd.totalMax;
                        if (asd.grade != null && subjectId.equals(overrideMap.get(enrollment.getId())))
                            fourthGpa = asd.grade.getGpaValue();
                    }
                } else if (mergeGroupId != null) {
                    mgObtained.merge(mergeGroupId, BigDecimal.ZERO, BigDecimal::add);
                    mgTotalMax.merge(mergeGroupId, asd.totalMax, Integer::sum);
                    mgAnyAppeared.merge(mergeGroupId, false, Boolean::logicalOr);
                } else if (!isFourth) {
                    overallPassed = false;
                    failedCount++;
                }
                subjectResults.add(sr);
            }

            for (Integer subId : bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet())) {
                Integer gid = mergeGroupMap.get(subId);
                if (gid != null && mgObtained.containsKey(gid)) {
                    mgObtained.remove(gid); mgTotalMax.remove(gid); mgAnyAppeared.remove(gid);
                    overallPassed = false;
                    failedCount++;
                    putIfNotNull(mergedGrades, gid, getFailGrade(sortedGrades));
                }
            }
            int mergedFailed = applyMergeGroupGpas(mgObtained, mgTotalMax, Collections.emptyMap(), new HashMap<>(), new HashMap<>(), mgAnyAppeared, sortedGrades, mandatoryGpas, mergedGrades);
            for (AnnualResultResponse.SubjectResult sr : subjectResults) {
                Integer gid = sr.isFourthSubject() ? null : mergeGroupMap.get(sr.getSubjectId());
                if (gid == null) continue;
                sr.setMergeGroupId(gid);
                Grade g = mergedGrades.get(gid);
                if (g != null) { sr.setMergedGradeName(g.getName()); sr.setMergedGpaValue(g.getGpaValue()); }
            }
            if (mergedFailed > 0) { overallPassed = false; failedCount += mergedFailed; }
            row.setFailedSubjectCount(failedCount);
            row.setGpaWithout4th(overallPassed && !mandatoryGpas.isEmpty()
                    ? round2(Math.min(topGpa(sortedGrades), mandatoryGpas.stream().mapToDouble(Double::doubleValue).average().orElse(0)))
                    : 0.0);

            Map<Integer, Boolean> mergePassMap = buildMergePassMap(mgObtained, mgTotalMax, Collections.emptyMap(), new HashMap<>(), new HashMap<>(), mgAnyAppeared, sortedGrades);
            for (AnnualResultResponse.SubjectResult sr : subjectResults) {
                Integer mgId = mergeGroupMap.get(sr.getSubjectId());
                if (mgId != null && sr.isAppeared()) sr.setPassed(mergePassMap.getOrDefault(mgId, false));
            }

            row.setSubjectResults(subjectResults);
            if (overallPassed) { grandTotalRaw = grandTotalRaw.add(fourthRaw); grandMaxRaw += fourthMax; }
            row.setTotalMarksRaw(grandTotalRaw);
            if (grandMaxRaw > 0) {
                row.setTotalMarksScaled(grandTotalRaw.multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(grandMaxRaw), 2, RoundingMode.HALF_UP));
            }
            row.setOverallGpa(overallPassed && !mandatoryGpas.isEmpty()
                    ? round2(computeOverallGpa(mandatoryGpas, fourthGpa, sortedGrades)) : 0.0);
            row.setPassed(overallPassed);
            if (!overallPassed) {
                merit.setClassRank(null); merit.setGenderSectionRank(null);
                merit.setSectionRank(null); merit.setGroupRank(null);
            }
            return row;
        }).collect(Collectors.toList());

        studentRows.sort(Comparator.comparingInt(r -> r.getClassRoll() != null ? r.getClassRoll() : Integer.MAX_VALUE));

        AnnualResultResponse response = new AnnualResultResponse();
        response.setAcademicYearId(academicYearId);
        response.setAcademicYearName(year.getYearName());
        response.setClassName(examClass.getName());
        response.setUseGpaForResult(Boolean.TRUE.equals(examClass.getUseGpaForResult()));
        response.setRoutines(routineInfos);
        response.setSubjects(subjectInfos);
        response.setStudents(studentRows);
        return response;
    }

    // ─── STUDENT ROUTINE RESULT ──────────────────────────────────────────────────

    // Not cached: the student portal reads the stored copy in published_result
    // (see ResultPublishService). Read-only transaction so the eager entities
    // loaded by each query are shared instead of re-fetched per repository call.
    @Transactional(readOnly = true)
    public StudentRoutineResultResponse getStudentRoutineResult(Long enrollmentId, Integer examRoutineId) {
        Enrollment enrollment = enrollmentRepository.findById(enrollmentId)
                .orElseThrow(() -> new RuntimeException("Enrollment not found: " + enrollmentId));
        ExamRoutine routine = examRoutineRepository.findById(examRoutineId)
                .orElseThrow(() -> new RuntimeException("Exam routine not found: " + examRoutineId));

        Integer classId = enrollment.getStudentClass().getId();
        Integer groupId = enrollment.getStudentGroup() != null ? enrollment.getStudentGroup().getId() : null;

        Class examClass = enrollment.getStudentClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> defaultFourthSubjectIds = loadFourthSubjectIds(classId, groupId);
        Map<Integer, Integer> mergeGroupMap = loadMergeGroupMap(classId, groupId);
        Map<Integer, Integer> mergeOrderMap = loadMergeOrderMap(classId, groupId);
        Map<Integer, Integer> subjectOrderMap = loadSubjectOrderMap();
        Map<Long, Integer> overrideMap = loadOverrideMap(List.of(enrollment));
        Map<Long, Set<Integer>> compulsoryMap = loadCompulsoryMap(List.of(enrollment));
        Set<Integer> fourthSubjectIds = buildStudentFourthSet(enrollment.getId(), overrideMap, compulsoryMap);
        final List<ExamSession> sessions = sortSessionsByMergeOrder(
                deduplicateBySubject(examSessionRepository.findForRoutineAndClassWithGroupFilter(examRoutineId, classId, groupId)),
                mergeGroupMap, mergeOrderMap, subjectOrderMap);

        SessionDataBundle bundle = loadSessionData(sessions, classId, List.of(enrollment));

        List<StudentRoutineResultResponse.SubjectResult> subjectResults = new ArrayList<>();
        List<Double> mandatoryGpas = new ArrayList<>();
        Double fourthGpa = null;
        BigDecimal grandTotal = BigDecimal.ZERO;
        BigDecimal fourthTotal = BigDecimal.ZERO;
        boolean overallPassed = true;
        Map<Integer, BigDecimal> mgObtained = new HashMap<>();
        Map<Integer, Integer> mgTotalMax = new HashMap<>();
        Map<Integer, Integer> mgPassMarks = new HashMap<>();
        Map<Integer, Boolean> mgAnyAppeared = new HashMap<>();
        Map<Integer, Map<Integer, BigDecimal>> mgCompObtained = new HashMap<>();
        Map<Integer, Map<Integer, Integer>> mgCompPassMarks = new HashMap<>();

        for (ExamSession s : sessions) {
            if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
            if (defaultFourthSubjectIds.contains(s.getSubject().getId()) && !fourthSubjectIds.contains(s.getSubject().getId())) continue;
            if (!sessionAppliesToStudent(s, enrollment)) continue;
            MarkingStructure structure = bundle.sessionStructureMap.get(s.getId());
            List<MarkingStructureComponent> components = bundle.sessionComponentsMap.get(s.getId());
            boolean isFourth = isChosenFourth(enrollment.getId(), s.getSubject().getId(), overrideMap);
            Integer mergeGroupId = isFourth ? null : mergeGroupMap.get(s.getSubject().getId());

            Map<Integer, BigDecimal> compMarks = bundle.markMap
                    .getOrDefault(enrollmentId, Collections.emptyMap())
                    .getOrDefault(s.getSubject().getId(), Collections.emptyMap());

            boolean appeared = !compMarks.isEmpty();
            BigDecimal total = sumComponentMarks(components, compMarks);

            StudentRoutineResultResponse.SubjectResult sr = new StudentRoutineResultResponse.SubjectResult();
            sr.setSubjectId(s.getSubject().getId());
            sr.setSubjectName(s.getSubject().getName());
            sr.setFourthSubject(isFourth);
            sr.setMaxMarks(structure.getTotalMarks());
            sr.setPassMarks(structure.getPassMarks());
            sr.setAppeared(appeared);
            if (!appeared) {
                int sid = s.getSubject().getId();
                if (bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet()).contains(sid))
                    sr.setStatus("EXPELLED");
                else if (bundle.absentSubjects.getOrDefault(enrollment.getId(), Collections.emptySet()).contains(sid))
                    sr.setStatus("ABSENT");
            }

            List<StudentRoutineResultResponse.ComponentMark> componentMarks = new ArrayList<>();
            for (MarkingStructureComponent comp : components) {
                StudentRoutineResultResponse.ComponentMark cm = new StudentRoutineResultResponse.ComponentMark();
                cm.setComponentName(comp.getExamComponent().getName());
                cm.setMax(comp.getMaxMarks());
                cm.setObtained(appeared ? compMarks.get(comp.getExamComponent().getId()) : null);
                componentMarks.add(cm);
            }
            sr.setComponents(componentMarks);

            if (appeared) {
                sr.setMarksObtained(total);
                Grade grade = resolveGradeByPercentage(total, structure.getTotalMarks(), sortedGrades);
                boolean passed = isSubjectPassed(total, structure.getPassMarks(), grade, components, compMarks);
                if (!passed) grade = getFailGrade(sortedGrades);
                if (grade != null) { sr.setGradeName(grade.getName()); sr.setGpaValue(grade.getGpaValue()); }
                sr.setPassed(passed);
                if (mergeGroupId != null) {
                    grandTotal = grandTotal.add(total);
                    mgObtained.merge(mergeGroupId, total, BigDecimal::add);
                    mgTotalMax.merge(mergeGroupId, structure.getTotalMarks(), Integer::sum);
                    if (structure.getPassMarks() != null) mgPassMarks.merge(mergeGroupId, structure.getPassMarks(), Integer::sum);
                    mgAnyAppeared.merge(mergeGroupId, true, Boolean::logicalOr);
                    for (MarkingStructureComponent comp : components) {
                        if (comp.getPassMarks() != null) {
                            int cid = comp.getExamComponent().getId();
                            BigDecimal cm = compMarks.getOrDefault(cid, BigDecimal.ZERO);
                            mgCompObtained.computeIfAbsent(mergeGroupId, k -> new HashMap<>()).merge(cid, cm, BigDecimal::add);
                            mgCompPassMarks.computeIfAbsent(mergeGroupId, k -> new HashMap<>()).merge(cid, comp.getPassMarks(), Integer::sum);
                        }
                    }
                } else if (!isFourth) {
                    grandTotal = grandTotal.add(total);
                    if (grade != null) mandatoryGpas.add(grade.getGpaValue());
                    if (!passed) overallPassed = false;
                } else {
                    fourthTotal = fourthTotal.add(total);
                    if (grade != null && s.getSubject().getId().equals(overrideMap.get(enrollment.getId())))
                        fourthGpa = grade.getGpaValue();
                }
            } else if (mergeGroupId != null) {
                mgObtained.merge(mergeGroupId, BigDecimal.ZERO, BigDecimal::add);
                mgTotalMax.merge(mergeGroupId, structure.getTotalMarks(), Integer::sum);
                if (structure.getPassMarks() != null) mgPassMarks.merge(mergeGroupId, structure.getPassMarks(), Integer::sum);
                mgAnyAppeared.merge(mergeGroupId, false, Boolean::logicalOr);
            } else if (!isFourth) {
                overallPassed = false;
            }
            subjectResults.add(sr);
        }

        for (Integer subId : bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet())) {
            Integer gid = mergeGroupMap.get(subId);
            if (gid != null && mgObtained.containsKey(gid)) {
                mgObtained.remove(gid); mgTotalMax.remove(gid); mgPassMarks.remove(gid);
                mgAnyAppeared.remove(gid); mgCompObtained.remove(gid); mgCompPassMarks.remove(gid);
                overallPassed = false;
            }
        }
        if (applyMergeGroupGpas(mgObtained, mgTotalMax, mgPassMarks, mgCompObtained, mgCompPassMarks, mgAnyAppeared, sortedGrades, mandatoryGpas) > 0)
            overallPassed = false;

        StudentRoutineResultResponse response = new StudentRoutineResultResponse();
        response.setEnrollmentId(enrollmentId);
        response.setStudentSystemId(enrollment.getStudentSystemId());
        response.setStudentName(enrollment.getStudent() != null ? enrollment.getStudent().getNameEnglish() : null);
        response.setClassRoll(enrollment.getClassRoll());
        response.setClassName(examClass.getName());
        response.setExamRoutineId(examRoutineId);
        response.setRoutineTitle(routine.getTitle());
        response.setExamTypeName(routine.getExamType().getName());
        response.setUseGpaForResult(Boolean.TRUE.equals(examClass.getUseGpaForResult()));
        response.setSubjectResults(subjectResults);
        response.setTotalMarks(withFourth(grandTotal, fourthTotal, overallPassed));
        response.setOverallGpa(overallPassed && !mandatoryGpas.isEmpty()
                ? round2(computeOverallGpa(mandatoryGpas, fourthGpa, sortedGrades)) : 0.0);
        response.setPassed(overallPassed);
        return response;
    }

    // ─── GRAND FINAL RESULT ──────────────────────────────────────────────────────

    /**
     * Grand Final Results (user, 2026-11-17: "it should show like how the pdf shows"): the annual result with each
     * student's total, GPA, GPA without 4th, failed subjects, result and positions replaced by the Grand Final row of
     * the transcript (getAnnualProgressReportData: the averages of the counted exams the student sat, positions ranked
     * on those). Both totals (raw and scaled) carry the average. A student who sat none of the exams has no total and
     * no position. Subject columns stay the annual subject results.
     */
    public AnnualResultResponse getGrandFinalResult(Integer academicYearId, Integer classId, Integer shiftId, Integer genderSectionId,
                                                    Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        AnnualResultResponse annual = getAnnualResult(academicYearId, classId, shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll);
        Map<Long, AnnualProgressReportData.GrandFinal> grandFinals = new HashMap<>();
        for (AnnualProgressReportData part : getAnnualProgressReportDataPartitioned(
                academicYearId, classId, null, null, null, groupId, null, null)) {
            if (part.getGrandFinals() != null) grandFinals.putAll(part.getGrandFinals());
        }
        for (AnnualResultResponse.StudentResultRow row : annual.getStudents()) {
            AnnualProgressReportData.GrandFinal g = grandFinals.get(row.getEnrollmentId());
            row.setTotalMarksRaw(g != null ? g.getTotalMarks() : null);
            row.setTotalMarksScaled(g != null ? g.getTotalMarks() : null);
            row.setOverallGpa(g != null ? g.getGpa() : 0.0);
            row.setGpaWithout4th(g != null ? g.getGpaWithout4th() : 0.0);
            row.setFailedSubjectCount(g != null ? g.getFailedSubjectCount() : row.getFailedSubjectCount());
            row.setPassed(g != null && g.isPassed());
            AnnualResultResponse.Merit m = new AnnualResultResponse.Merit();
            if (g != null && g.isPassed()) {
                m.setClassRank(g.getClassRank());
                m.setGroupRank(g.getClassRank());
                m.setGenderSectionRank(g.getGenderSectionRank());
                m.setSectionRank(g.getSectionRank());
            }
            row.setMerit(m);
        }
        return annual;
    }

    // ─── STUDENT ANNUAL RESULT ───────────────────────────────────────────────────

    public StudentAnnualResultResponse getStudentAnnualResult(Long enrollmentId, Integer academicYearId) {
        Enrollment enrollment = enrollmentRepository.findById(enrollmentId)
                .orElseThrow(() -> new RuntimeException("Enrollment not found: " + enrollmentId));
        AcademicYear year = academicYearRepository.findById(academicYearId)
                .orElseThrow(() -> new RuntimeException("Academic year not found: " + academicYearId));

        Integer classId = enrollment.getStudentClass().getId();
        Integer groupId = enrollment.getStudentGroup() != null ? enrollment.getStudentGroup().getId() : null;

        List<ExamSession> sessions = deduplicateByRoutineAndSubject(examSessionRepository
                .findForAnnualByClassWithGroupFilter(academicYearId, classId, groupId));

        Class examClass = enrollment.getStudentClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> defaultFourthSubjectIds = loadFourthSubjectIds(classId, groupId);
        Map<Integer, Integer> mergeGroupMap = loadMergeGroupMap(classId, groupId);
        Map<Integer, Integer> mergeOrderMap = loadMergeOrderMap(classId, groupId);
        Map<Long, Integer> overrideMap = loadOverrideMap(List.of(enrollment));
        Map<Long, Set<Integer>> compulsoryMap = loadCompulsoryMap(List.of(enrollment));
        Set<Integer> fourthSubjectIds = buildStudentFourthSet(enrollment.getId(), overrideMap, compulsoryMap);
        Map<Integer, Integer> subjectOrderMap = loadSubjectOrderMap();

        AnnualDataBundle bundle = loadAnnualData(sessions, classId, List.of(enrollment));
        List<Integer> orderedSubjectIds = sortSubjectIdsByMergeOrder(
                bundle.sessionsBySubject.keySet().stream()
                        .filter(sid -> !defaultFourthSubjectIds.contains(sid) || fourthSubjectIds.contains(sid))
                        .sorted().collect(Collectors.toList()),
                mergeGroupMap, mergeOrderMap, subjectOrderMap);

        Map<Integer, String> subjectNameMap = sessions.stream()
                .collect(Collectors.toMap(s -> s.getSubject().getId(), s -> s.getSubject().getName(), (a, b) -> a));

        List<StudentAnnualResultResponse.RoutineInfo> studentRoutineInfos = sessions.stream()
                .map(ExamSession::getExamRoutine)
                .collect(Collectors.toMap(ExamRoutine::getId, r -> r, (a, b) -> a))
                .entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> {
                    StudentAnnualResultResponse.RoutineInfo ri = new StudentAnnualResultResponse.RoutineInfo();
                    ri.setRoutineId(entry.getValue().getId());
                    ri.setRoutineTitle(entry.getValue().getTitle());
                    ri.setExamTypeName(entry.getValue().getExamType().getName());
                    return ri;
                }).collect(Collectors.toList());

        List<StudentAnnualResultResponse.SubjectResult> subjectResults = new ArrayList<>();
        List<Double> mandatoryGpas = new ArrayList<>();
        Double fourthGpa = null;
        BigDecimal grandTotalRaw = BigDecimal.ZERO;
        int grandMaxRaw = 0;
        BigDecimal fourthRaw = BigDecimal.ZERO;
        int fourthMax = 0;
        boolean overallPassed = true;
        Map<Integer, BigDecimal> mgObtained = new HashMap<>();
        Map<Integer, Integer> mgTotalMax = new HashMap<>();
        Map<Integer, Boolean> mgAnyAppeared = new HashMap<>();

        for (Integer subjectId : orderedSubjectIds) {
            if (!subjectAppliesToStudent(subjectId, bundle.sessionsBySubject, enrollment)) continue;
            AnnualSubjectData asd = computeAnnualSubjectData(subjectId, bundle, enrollmentId, sortedGrades);
            if (asd == null) continue;

            boolean isFourth = isChosenFourth(enrollment.getId(), subjectId, overrideMap);
            Integer mergeGroupId = isFourth ? null : mergeGroupMap.get(subjectId);
            StudentAnnualResultResponse.SubjectResult sr = new StudentAnnualResultResponse.SubjectResult();
            sr.setSubjectId(subjectId);
            sr.setSubjectName(subjectNameMap.getOrDefault(subjectId, ""));
            sr.setFourthSubject(isFourth);
            sr.setMaxMarksRaw(asd.totalMax);
            sr.setAppeared(asd.appeared);
            if (!asd.appeared && bundle.expelledSubjects.getOrDefault(enrollmentId, Collections.emptySet()).contains(subjectId))
                sr.setStatus("EXPELLED");
            else if (!asd.appeared)
                sr.setStatus(asd.routineBreakdowns.stream().map(r -> r.status).filter(Objects::nonNull).findFirst().orElse(null));
            sr.setRoutineBreakdowns(asd.routineBreakdowns.stream().map(rbd -> {
                StudentAnnualResultResponse.RoutineBreakdown rb = new StudentAnnualResultResponse.RoutineBreakdown();
                rb.setRoutineId(rbd.routineId);
                rb.setMarksObtained(rbd.marksObtained);
                rb.setMaxMarks(rbd.maxMarks);
                rb.setAppeared(rbd.appeared);
                rb.setStatus(rbd.status);
                if (rbd.grade != null) { rb.setGradeName(rbd.grade.getName()); rb.setGpaValue(rbd.grade.getGpaValue()); }
                rb.setPassed(rbd.passed);
                return rb;
            }).collect(Collectors.toList()));

            if (asd.appeared && asd.totalMax > 0) {
                sr.setMarksRaw(asd.totalObtained);
                sr.setMarksScaled(asd.scaled);
                if (asd.grade != null) { sr.setGradeName(asd.grade.getName()); sr.setGpaValue(asd.grade.getGpaValue()); }
                sr.setPassed(asd.passed);
                if (mergeGroupId != null) {
                    grandTotalRaw = grandTotalRaw.add(asd.totalObtained);
                    grandMaxRaw += asd.totalMax;
                    mgObtained.merge(mergeGroupId, asd.totalObtained, BigDecimal::add);
                    mgTotalMax.merge(mergeGroupId, asd.totalMax, Integer::sum);
                    mgAnyAppeared.merge(mergeGroupId, true, Boolean::logicalOr);
                } else if (!isFourth) {
                    grandTotalRaw = grandTotalRaw.add(asd.totalObtained);
                    grandMaxRaw += asd.totalMax;
                    if (asd.grade != null) mandatoryGpas.add(asd.grade.getGpaValue());
                    if (!asd.passed) overallPassed = false;
                } else {
                    fourthRaw = fourthRaw.add(asd.totalObtained);
                    fourthMax += asd.totalMax;
                    if (asd.grade != null && subjectId.equals(overrideMap.get(enrollment.getId())))
                        fourthGpa = asd.grade.getGpaValue();
                }
            } else if (mergeGroupId != null) {
                mgObtained.merge(mergeGroupId, BigDecimal.ZERO, BigDecimal::add);
                mgTotalMax.merge(mergeGroupId, asd.totalMax, Integer::sum);
                mgAnyAppeared.merge(mergeGroupId, false, Boolean::logicalOr);
            } else if (!isFourth) {
                overallPassed = false;
            }
            subjectResults.add(sr);
        }

        for (Integer subId : bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet())) {
            Integer gid = mergeGroupMap.get(subId);
            if (gid != null && mgObtained.containsKey(gid)) {
                mgObtained.remove(gid); mgTotalMax.remove(gid); mgAnyAppeared.remove(gid);
                overallPassed = false;
            }
        }
        if (applyMergeGroupGpas(mgObtained, mgTotalMax, Collections.emptyMap(), new HashMap<>(), new HashMap<>(), mgAnyAppeared, sortedGrades, mandatoryGpas) > 0)
            overallPassed = false;

        Map<Integer, Boolean> mergePassMap = buildMergePassMap(mgObtained, mgTotalMax, Collections.emptyMap(), new HashMap<>(), new HashMap<>(), mgAnyAppeared, sortedGrades);
        for (StudentAnnualResultResponse.SubjectResult sr : subjectResults) {
            Integer mgId = mergeGroupMap.get(sr.getSubjectId());
            if (mgId != null && sr.isAppeared()) sr.setPassed(mergePassMap.getOrDefault(mgId, false));
        }


        StudentAnnualResultResponse response = new StudentAnnualResultResponse();
        response.setEnrollmentId(enrollmentId);
        response.setStudentSystemId(enrollment.getStudentSystemId());
        response.setStudentName(enrollment.getStudent() != null ? enrollment.getStudent().getNameEnglish() : null);
        response.setClassRoll(enrollment.getClassRoll());
        response.setClassName(examClass.getName());
        response.setAcademicYearId(academicYearId);
        response.setAcademicYearName(year.getYearName());
        response.setUseGpaForResult(Boolean.TRUE.equals(examClass.getUseGpaForResult()));
        response.setRoutines(studentRoutineInfos);
        response.setSubjectResults(subjectResults);
        if (overallPassed) { grandTotalRaw = grandTotalRaw.add(fourthRaw); grandMaxRaw += fourthMax; }
        response.setTotalMarksRaw(grandTotalRaw);
        if (grandMaxRaw > 0) {
            response.setTotalMarksScaled(grandTotalRaw.multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(grandMaxRaw), 2, RoundingMode.HALF_UP));
        }
        response.setOverallGpa(overallPassed && !mandatoryGpas.isEmpty()
                ? round2(computeOverallGpa(mandatoryGpas, fourthGpa, sortedGrades)) : 0.0);
        response.setPassed(overallPassed);
        return response;
    }

    // ─── MERIT LIST ──────────────────────────────────────────────────────────────

    public MeritListResponse getMeritList(Integer academicYearId, Integer classId, Integer shiftId, Integer genderSectionId, Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        AcademicYear year = academicYearRepository.findById(academicYearId)
                .orElseThrow(() -> new RuntimeException("Academic year not found: " + academicYearId));

        List<ExamSession> sessions = deduplicateByRoutineAndSubject(examSessionRepository
                .findForAnnualByClassWithGroupFilter(academicYearId, classId, groupId));
        if (sessions.isEmpty()) throw new RuntimeException("No exam sessions found for this academic year and class");

        Class examClass = sessions.get(0).getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> defaultFourthSubjectIds = loadFourthSubjectIds(classId, groupId);
        Map<Integer, Integer> mergeGroupMap = loadMergeGroupMap(classId, groupId);

        // The whole class (or group): positions don't depend on the display filters, which are applied after ranking.
        List<Enrollment> enrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, academicYearId, null, null, null, groupId, null, null);
        AnnualDataBundle bundle = loadAnnualData(sessions, classId, enrollments);
        List<Integer> orderedSubjectIds = bundle.sessionsBySubject.keySet().stream().sorted().collect(Collectors.toList());

        Map<Long, Integer> overrideMap = loadOverrideMap(enrollments);
        Map<Long, Set<Integer>> compulsoryMap = loadCompulsoryMap(enrollments);

        List<MeritListResponse.MeritEntry> entries = enrollments.stream().map(enrollment -> {
            Set<Integer> fourthSubjectIds = buildStudentFourthSet(enrollment.getId(), overrideMap, compulsoryMap);
            BigDecimal totalRaw = BigDecimal.ZERO;
            int totalMax = 0;
            BigDecimal fourthRaw = BigDecimal.ZERO;
            int fourthMax = 0;
            List<Double> mandatoryGpas = new ArrayList<>();
            Double fourthGpa = null;
            boolean passed = true;
            Map<Integer, BigDecimal> mgObtained = new HashMap<>();
            Map<Integer, Integer> mgTotalMax = new HashMap<>();
            Map<Integer, Boolean> mgAnyAppeared = new HashMap<>();

            for (Integer subjectId : orderedSubjectIds) {
                if (defaultFourthSubjectIds.contains(subjectId) && !fourthSubjectIds.contains(subjectId)) continue;
                if (!subjectAppliesToStudent(subjectId, bundle.sessionsBySubject, enrollment)) continue;
                AnnualSubjectData asd = computeAnnualSubjectData(subjectId, bundle, enrollment.getId(), sortedGrades);
                if (asd == null) continue;
                boolean isFourth = isChosenFourth(enrollment.getId(), subjectId, overrideMap);
                Integer mergeGroupId = isFourth ? null : mergeGroupMap.get(subjectId);

                if (mergeGroupId != null) {
                    if (asd.appeared && asd.totalMax > 0) {
                        totalRaw = totalRaw.add(asd.totalObtained);
                        totalMax += asd.totalMax;
                        mgObtained.merge(mergeGroupId, asd.totalObtained, BigDecimal::add);
                        mgTotalMax.merge(mergeGroupId, asd.totalMax, Integer::sum);
                        mgAnyAppeared.merge(mergeGroupId, true, Boolean::logicalOr);
                    } else {
                        mgObtained.merge(mergeGroupId, BigDecimal.ZERO, BigDecimal::add);
                        mgTotalMax.merge(mergeGroupId, asd.totalMax, Integer::sum);
                        mgAnyAppeared.merge(mergeGroupId, false, Boolean::logicalOr);
                    }
                } else if (asd.appeared && asd.totalMax > 0) {
                    if (!isFourth) {
                        totalRaw = totalRaw.add(asd.totalObtained);
                        totalMax += asd.totalMax;
                        if (asd.grade != null) mandatoryGpas.add(asd.grade.getGpaValue());
                        if (!asd.passed) passed = false;
                    } else {
                        fourthRaw = fourthRaw.add(asd.totalObtained);
                        fourthMax += asd.totalMax;
                        if (asd.grade != null && subjectId.equals(overrideMap.get(enrollment.getId())))
                            fourthGpa = asd.grade.getGpaValue();
                    }
                } else if (!isFourth) {
                    passed = false;
                }
            }

            for (Integer subId : bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet())) {
                Integer gid = mergeGroupMap.get(subId);
                if (gid != null && mgObtained.containsKey(gid)) {
                    mgObtained.remove(gid); mgTotalMax.remove(gid); mgAnyAppeared.remove(gid);
                    passed = false;
                }
            }
            if (applyMergeGroupGpas(mgObtained, mgTotalMax, Collections.emptyMap(), new HashMap<>(), new HashMap<>(), mgAnyAppeared, sortedGrades, mandatoryGpas) > 0)
                passed = false;

            MeritListResponse.MeritEntry entry = new MeritListResponse.MeritEntry();
            entry.setEnrollmentId(enrollment.getId());
            entry.setStudentSystemId(enrollment.getStudentSystemId());
            entry.setStudentName(enrollment.getStudent() != null ? enrollment.getStudent().getNameEnglish() : null);
            entry.setClassRoll(enrollment.getClassRoll());
            if (passed) { totalRaw = totalRaw.add(fourthRaw); totalMax += fourthMax; }
            entry.setTotalMarksRaw(totalRaw);
            if (totalMax > 0) {
                entry.setTotalMarksScaled(totalRaw.multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(totalMax), 2, RoundingMode.HALF_UP));
            }
            entry.setOverallGpa(passed && !mandatoryGpas.isEmpty()
                    ? round2(computeOverallGpa(mandatoryGpas, fourthGpa, sortedGrades)) : 0.0);
            entry.setPassed(passed);
            return entry;
        }).collect(Collectors.toList());

        // Rank the whole class (MeritRanking: class position within the group), then apply the display filters.
        // rank stays 0 for failed students, as this endpoint always sent.
        Map<Long, Enrollment> byId = enrollments.stream().collect(Collectors.toMap(Enrollment::getId, e -> e));
        Map<Long, BigDecimal> totals = new HashMap<>();
        Map<Long, Double> gpas = new HashMap<>();
        Map<Long, Boolean> passedMap = new HashMap<>();
        for (MeritListResponse.MeritEntry e : entries) {
            totals.put(e.getEnrollmentId(), e.getTotalMarksRaw());
            gpas.put(e.getEnrollmentId(), e.getOverallGpa());
            passedMap.put(e.getEnrollmentId(), e.isPassed());
        }
        RankMaps rankMaps = computeRankMaps(enrollments, totals, gpas, passedMap, examClass, academicYearId);
        for (MeritListResponse.MeritEntry entry : entries)
            entry.setRank(rankMaps.classRankMap.getOrDefault(entry.getEnrollmentId(), 0));
        entries.removeIf(e -> !matchesFilter(byId.get(e.getEnrollmentId()), shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll));

        // Group by group, then passed by rank, then failed by roll.
        entries.sort(Comparator.comparing((MeritListResponse.MeritEntry e) -> {
                    Enrollment en = byId.get(e.getEnrollmentId());
                    return en.getStudentGroup() != null ? en.getStudentGroup().getId() : Integer.MIN_VALUE;
                })
                .thenComparing(e -> e.isPassed() ? 0 : 1)
                .thenComparing(e -> e.getRank() > 0 ? e.getRank() : Integer.MAX_VALUE)
                .thenComparing(e -> e.getClassRoll() != null ? e.getClassRoll() : Integer.MAX_VALUE));

        MeritListResponse response = new MeritListResponse();
        response.setAcademicYearId(academicYearId);
        response.setAcademicYearName(year.getYearName());
        response.setClassName(examClass.getName());
        response.setUseGpaForResult(Boolean.TRUE.equals(examClass.getUseGpaForResult()));
        response.setEntries(entries);
        return response;
    }

    // ─── OVERVIEW – ROUTINE ──────────────────────────────────────────────────────

    public ResultOverviewResponse getRoutineOverview(Integer examRoutineId, Integer classId, Integer shiftId, Integer genderSectionId, Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        ExamRoutine routine = examRoutineRepository.findById(examRoutineId)
                .orElseThrow(() -> new RuntimeException("Exam routine not found: " + examRoutineId));

        List<ExamSession> sessions = deduplicateBySubject(examSessionRepository
                .findForRoutineAndClassWithGroupFilter(examRoutineId, classId, groupId));
        if (sessions.isEmpty()) throw new RuntimeException("No exam sessions found for this routine and class");

        Class examClass = sessions.get(0).getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> fourthSubjectIds = loadFourthSubjectIds(classId, groupId);

        Integer routineAcademicYearId = routine.getAcademicYear() != null ? routine.getAcademicYear().getId() : null;
        List<Enrollment> enrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, routineAcademicYearId, shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll);
        SessionDataBundle bundle = loadSessionData(sessions, classId, enrollments);

        List<ResultOverviewResponse.SubjectOverview> subjects = new ArrayList<>();
        for (ExamSession s : sessions) {
            if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
            MarkingStructure structure = bundle.sessionStructureMap.get(s.getId());
            List<MarkingStructureComponent> components = bundle.sessionComponentsMap.get(s.getId());
            StatsAggregator agg = new StatsAggregator();

            for (Enrollment enrollment : enrollments) {
                Map<Integer, BigDecimal> compMarks = bundle.markMap
                        .getOrDefault(enrollment.getId(), Collections.emptyMap())
                        .getOrDefault(s.getSubject().getId(), Collections.emptyMap());
                if (compMarks.isEmpty()) continue;
                BigDecimal total = sumComponentMarks(components, compMarks);
                Grade grade = resolveGradeByPercentage(total, structure.getTotalMarks(), sortedGrades);
                agg.add(total.doubleValue(), grade != null ? grade.getName() : "F",
                        isSubjectPassed(total, structure.getPassMarks(), grade));
            }

            ResultOverviewResponse.SubjectOverview ov = new ResultOverviewResponse.SubjectOverview();
            ov.setSubjectId(s.getSubject().getId());
            ov.setSubjectName(s.getSubject().getName());
            ov.setFourthSubject(fourthSubjectIds.contains(s.getSubject().getId()));
            ov.setAppeared(agg.appeared);
            ov.setAbsent(enrollments.size() - agg.appeared);
            ov.setPassed(agg.passed);
            ov.setFailed(agg.failed);
            ov.setPassRate(agg.appeared > 0 ? round2(agg.passed * 100.0 / agg.appeared) : 0.0);
            ov.setGradeDistribution(agg.gradeDistribution);
            subjects.add(ov);
        }

        ResultOverviewResponse response = new ResultOverviewResponse();
        response.setExamRoutineId(examRoutineId);
        response.setRoutineTitle(routine.getTitle());
        response.setExamTypeName(routine.getExamType().getName());
        response.setClassName(examClass.getName());
        response.setTotalEnrolled(enrollments.size());
        response.setSubjects(subjects);
        return response;
    }

    // ─── OVERVIEW – ANNUAL ───────────────────────────────────────────────────────

    public ResultOverviewResponse getAnnualOverview(Integer academicYearId, Integer classId, Integer shiftId, Integer genderSectionId, Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        AcademicYear year = academicYearRepository.findById(academicYearId)
                .orElseThrow(() -> new RuntimeException("Academic year not found: " + academicYearId));

        List<ExamSession> sessions = deduplicateByRoutineAndSubject(examSessionRepository
                .findForAnnualByClassWithGroupFilter(academicYearId, classId, groupId));
        if (sessions.isEmpty()) throw new RuntimeException("No sessions found for this academic year");

        Class examClass = sessions.get(0).getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> fourthSubjectIds = loadFourthSubjectIds(classId, groupId);

        List<Enrollment> enrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, academicYearId, shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll);
        AnnualDataBundle bundle = loadAnnualData(sessions, classId, enrollments);
        List<Integer> orderedSubjectIds = bundle.sessionsBySubject.keySet().stream().sorted().collect(Collectors.toList());

        Map<Integer, String> subjectNameMap = sessions.stream()
                .collect(Collectors.toMap(s -> s.getSubject().getId(), s -> s.getSubject().getName(), (a, b) -> a));

        List<ResultOverviewResponse.SubjectOverview> subjects = new ArrayList<>();
        for (Integer subjectId : orderedSubjectIds) {
            List<ExamSession> subjectSessions = bundle.sessionsBySubject.get(subjectId).stream()
                    .filter(s -> bundle.sessionStructureMap.containsKey(s.getId()))
                    .collect(Collectors.toList());
            if (subjectSessions.isEmpty()) continue;

            MarkingStructure refStructure = bundle.sessionStructureMap.get(subjectSessions.get(0).getId());
            StatsAggregator agg = new StatsAggregator();

            for (Enrollment enrollment : enrollments) {
                AnnualSubjectData asd = computeAnnualSubjectData(subjectId, bundle, enrollment.getId(), sortedGrades);
                if (asd == null || !asd.appeared || asd.totalMax == 0) continue;
                agg.add(asd.scaled.doubleValue(), asd.grade != null ? asd.grade.getName() : "F", asd.passed);
            }

            ResultOverviewResponse.SubjectOverview ov = new ResultOverviewResponse.SubjectOverview();
            ov.setSubjectId(subjectId);
            ov.setSubjectName(subjectNameMap.getOrDefault(subjectId, ""));
            ov.setFourthSubject(fourthSubjectIds.contains(subjectId));
            ov.setAppeared(agg.appeared);
            ov.setAbsent(enrollments.size() - agg.appeared);
            ov.setPassed(agg.passed);
            ov.setFailed(agg.failed);
            ov.setPassRate(agg.appeared > 0 ? round2(agg.passed * 100.0 / agg.appeared) : 0.0);
            ov.setGradeDistribution(agg.gradeDistribution);
            subjects.add(ov);
        }

        ResultOverviewResponse response = new ResultOverviewResponse();
        response.setAcademicYearId(academicYearId);
        response.setAcademicYearName(year.getYearName());
        response.setClassName(examClass.getName());
        response.setTotalEnrolled(enrollments.size());
        response.setSubjects(subjects);
        return response;
    }

    // ─── STATS – SESSION ─────────────────────────────────────────────────────────

    public SessionStatsResponse getSessionStats(Integer routineId, Integer subjectId, Integer classId, Integer genderSectionId, Long sectionId, Integer groupId) {
        ExamRoutine routine = examRoutineRepository.findById(routineId)
                .orElseThrow(() -> new RuntimeException("Exam routine not found: " + routineId));
        Integer examTypeId = routine.getExamType().getId();

        MarkingStructure structure = resolveMarkingStructure(examTypeId, classId, subjectId, groupId);
        Class examClass = structure.getExamClass();

        Integer routineAcademicYearId = routine.getAcademicYear() != null ? routine.getAcademicYear().getId() : null;
        List<Enrollment> enrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, routineAcademicYearId, null, genderSectionId, sectionId, groupId, null, null);
        List<Long> enrollmentIds = enrollments.stream().map(Enrollment::getId).collect(Collectors.toList());

        Map<Integer, Integer> parentOf = subSubjects.parentOf(classId);
        List<Integer> childIds = SubSubjects.childrenOf(parentOf).getOrDefault(subjectId, Collections.emptyList());
        List<StudentMark> marks = loadSubjectMarks(enrollmentIds, routineId, subjectId, childIds, parentOf);

        Map<Long, BigDecimal> totalByEnrollment = new HashMap<>();
        Set<Long> appearedSet = new HashSet<>();
        for (StudentMark m : marks) {
            if (m.getMarksObtained() != null) {
                appearedSet.add(m.getEnrollmentId());
                totalByEnrollment.merge(m.getEnrollmentId(), m.getMarksObtained(), BigDecimal::add);
            }
        }

        List<Grade> sortedGrades = loadSortedGrades(examClass);
        StatsAggregator agg = new StatsAggregator();

        for (Long eid : enrollmentIds) {
            if (!appearedSet.contains(eid)) continue;
            BigDecimal total = totalByEnrollment.getOrDefault(eid, BigDecimal.ZERO);
            Grade grade = resolveGradeByPercentage(total, structure.getTotalMarks(), sortedGrades);
            boolean subjectPassed = isSubjectPassed(total, structure.getPassMarks(), grade);
            agg.add(total.doubleValue(), grade != null ? grade.getName() : "F", subjectPassed);
        }

        SessionStatsResponse response = new SessionStatsResponse();
        response.setRoutineId(routineId);
        response.setSubjectId(subjectId);
        response.setClassName(examClass.getName());
        response.setSubjectName(structure.getSubject().getName());
        response.setExamTypeName(routine.getExamType().getName());
        response.setTotalEnrolled(enrollments.size());
        response.setAppeared(agg.appeared);
        response.setPassed(agg.passed);
        response.setFailed(agg.failed);
        response.setAverageMarks(agg.average());
        response.setHighestMarks(agg.highest());
        response.setLowestMarks(agg.lowest());
        response.setGradeDistribution(agg.gradeDistribution);
        return response;
    }

    // ─── PROGRESS REPORT DATA ────────────────────────────────────────────────────

    public ProgressReportData getProgressReportData(Integer examRoutineId, Integer classId, Integer shiftId,
                                                    Integer genderSectionId, Long sectionId, Integer groupId,
                                                    Integer startRoll, Integer endRoll) {
        ExamRoutine routine = examRoutineRepository.findById(examRoutineId)
                .orElseThrow(() -> new RuntimeException("Exam routine not found: " + examRoutineId));

        List<ExamSession> rawSessions = deduplicateBySubject(examSessionRepository
                .findForRoutineAndClassWithGroupFilter(examRoutineId, classId, groupId));
        if (rawSessions.isEmpty()) throw new RuntimeException("No exam sessions found for this routine and class");

        // Curriculum filter: only subjects declared in class_subject_group for
        // this group (or as compulsory, group=NULL) make it through. Stops
        // exam_session rows from leaking subjects into the wrong group's
        // report card (e.g. AGRICULTURE tagged compulsory in the session but
        // declared in csg only for Humanities should not appear on a Science
        // student's card). The filter is conditional on the class actually
        // having a csg curriculum — if csg is empty we leave sessions alone
        // to preserve old behaviour.
        Set<Integer> curriculumSubjectIds = classSubjectGroupRepository
                .findByStudentClassIdAndIsActiveTrue(classId).stream()
                .filter(csg -> csg.getStudentGroup() == null
                        || (groupId != null && csg.getStudentGroup().getId().equals(groupId)))
                .map(csg -> csg.getSubject().getId())
                .collect(Collectors.toSet());
        if (!curriculumSubjectIds.isEmpty()) {
            rawSessions = rawSessions.stream()
                    .filter(s -> curriculumSubjectIds.contains(s.getSubject().getId()))
                    .collect(Collectors.toList());
            if (rawSessions.isEmpty()) {
                throw new RuntimeException("No exam sessions found for this routine and class");
            }
        }

        Class examClass = rawSessions.get(0).getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> defaultFourthSubjectIds = loadFourthSubjectIds(classId, groupId);
        Map<Integer, Integer> mergeGroupMap = loadMergeGroupMap(classId, groupId);
        Map<Integer, Integer> mergeOrderMap = loadMergeOrderMap(classId, groupId);
        Map<Integer, Integer> subjectOrderMap = loadSubjectOrderMap();
        final List<ExamSession> sessions = sortSessionsByMergeOrder(rawSessions, mergeGroupMap, mergeOrderMap, subjectOrderMap);

        Integer routineAcademicYearId = routine.getAcademicYear() != null ? routine.getAcademicYear().getId() : null;
        List<Enrollment> allEnrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, routineAcademicYearId, null, null, null, groupId, null, null);
        SessionDataBundle bundle = loadSessionData(sessions, classId, allEnrollments);

        Map<Long, Integer> overrideMap = loadOverrideMap(allEnrollments);
        Map<Long, Set<Integer>> compulsoryMap = loadCompulsoryMap(allEnrollments);
        Set<Integer> includedFourthSubjectIds = buildIncludedFourthSubjectIds(overrideMap, compulsoryMap);

        // collect unique components ordered by orderIndex
        Map<Integer, ProgressReportData.ComponentInfo> componentMap = new LinkedHashMap<>();
        for (ExamSession s : sessions) {
            for (MarkingStructureComponent msc : bundle.sessionComponentsMap.getOrDefault(s.getId(), Collections.emptyList())) {
                ExamComponent ec = msc.getExamComponent();
                componentMap.computeIfAbsent(ec.getId(), id -> {
                    ProgressReportData.ComponentInfo ci = new ProgressReportData.ComponentInfo();
                    ci.setComponentId(ec.getId());
                    ci.setComponentName(ec.getName());
                    ci.setOrderIndex(ec.getOrderIndex() != null ? ec.getOrderIndex() : 999);
                    return ci;
                });
            }
        }
        List<ProgressReportData.ComponentInfo> components = componentMap.values().stream()
                .sorted(Comparator.comparingInt(ProgressReportData.ComponentInfo::getOrderIndex))
                .collect(Collectors.toList());

        // Ranks are computed after report-building (see below), so we can rank
        // by the same total the student sees on their marksheet: mandatory
        // marks plus 4th-subject marks when the student passed. Failed
        // students are dropped to 0 in the ranking map so they sort last and
        // the passed students get contiguous ranks 1..N_passed.

        // compute highest marks per session across all students
        Map<Integer, BigDecimal> highestBySession = new HashMap<>();
        for (ExamSession s : sessions) {
            if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
            List<MarkingStructureComponent> comps = bundle.sessionComponentsMap.get(s.getId());
            BigDecimal highest = BigDecimal.ZERO;
            for (Enrollment e : allEnrollments) {
                Map<Integer, BigDecimal> compMarks = bundle.markMap
                        .getOrDefault(e.getId(), Collections.emptyMap())
                        .getOrDefault(s.getSubject().getId(), Collections.emptyMap());
                if (!compMarks.isEmpty()) {
                    BigDecimal total = sumComponentMarks(comps, compMarks);
                    if (total.compareTo(highest) > 0) highest = total;
                }
            }
            highestBySession.put(s.getId(), highest);
        }

        // build subject infos
        List<ProgressReportData.SubjectInfo> subjectInfos = new ArrayList<>();
        for (ExamSession s : sessions) {
            if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
            if (defaultFourthSubjectIds.contains(s.getSubject().getId()) && !includedFourthSubjectIds.contains(s.getSubject().getId())) continue;
            MarkingStructure ms = bundle.sessionStructureMap.get(s.getId());
            List<MarkingStructureComponent> comps = bundle.sessionComponentsMap.getOrDefault(s.getId(), Collections.emptyList());

            Map<Integer, Integer> compMaxMarks = new HashMap<>();
            for (MarkingStructureComponent msc : comps) {
                compMaxMarks.put(msc.getExamComponent().getId(), msc.getMaxMarks());
            }

            ProgressReportData.SubjectInfo si = new ProgressReportData.SubjectInfo();
            si.setSubjectId(s.getSubject().getId());
            si.setSubjectName(s.getSubject().getName());
            si.setFourthSubject(defaultFourthSubjectIds.contains(s.getSubject().getId()));
            si.setTotalMarks(ms.getTotalMarks());
            si.setHighestMarks(highestBySession.getOrDefault(s.getId(), BigDecimal.ZERO));
            si.setComponentMaxMarks(compMaxMarks);
            si.setMergeGroupId(mergeGroupMap.get(s.getSubject().getId()));
            subjectInfos.add(si);
        }

        // build student reports for ALL enrollments (needed for ranking);
        // display filter is applied at the end
        List<ProgressReportData.StudentReport> allReports = allEnrollments.stream().map(enrollment -> {
            Set<Integer> fourthSubjectIds = buildStudentFourthSet(enrollment.getId(), overrideMap, compulsoryMap);
            ProgressReportData.StudentReport report = new ProgressReportData.StudentReport();
            report.setEnrollmentId(enrollment.getId());
            report.setStudentSystemId(enrollment.getStudentSystemId());
            report.setClassRoll(enrollment.getClassRoll());

            if (enrollment.getStudent() != null) {
                report.setStudentName(enrollment.getStudent().getNameEnglish());
                report.setFatherName(enrollment.getStudent().getFatherNameEnglish());
                report.setMotherName(enrollment.getStudent().getMotherNameEnglish());
                report.setFatherPhone(enrollment.getStudent().getFatherPhone());
                report.setMotherPhone(enrollment.getStudent().getMotherPhone());
                if (enrollment.getStudent().getImage() != null)
                    report.setImageUrl(enrollment.getStudent().getImage().getImageUrl());
            }
            if (enrollment.getGenderSection() != null) report.setGenderSectionName(enrollment.getGenderSection().getGenderName());
            if (enrollment.getSection() != null) report.setSectionName(enrollment.getSection().getSectionName());
            if (enrollment.getStudentGroup() != null) report.setGroupName(enrollment.getStudentGroup().getGroupName());

            List<ProgressReportData.SubjectResult> subjectResults = new ArrayList<>();
            List<Double> mandatoryGpas = new ArrayList<>();
            Double fourthGpa = null;
            BigDecimal grandTotal = BigDecimal.ZERO;
            BigDecimal fourthTotal = BigDecimal.ZERO;
            boolean overallPassed = true;
            int failedCount = 0;
            Map<Integer, BigDecimal> mgObtained = new HashMap<>();
            Map<Integer, Integer> mgTotalMax = new HashMap<>();
            Map<Integer, Integer> mgPassMarks = new HashMap<>();
            Map<Integer, Boolean> mgAnyAppeared = new HashMap<>();
            Map<Integer, Map<Integer, BigDecimal>> mgCompObtained = new HashMap<>();
            Map<Integer, Map<Integer, Integer>> mgCompPassMarks = new HashMap<>();

            for (ExamSession s : sessions) {
                if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
                if (defaultFourthSubjectIds.contains(s.getSubject().getId()) && !fourthSubjectIds.contains(s.getSubject().getId())) continue;
                if (!sessionAppliesToStudent(s, enrollment)) continue;
                MarkingStructure structure = bundle.sessionStructureMap.get(s.getId());
                List<MarkingStructureComponent> comps = bundle.sessionComponentsMap.get(s.getId());
                boolean isFourth = isChosenFourth(enrollment.getId(), s.getSubject().getId(), overrideMap);
                Integer mergeGroupId = isFourth ? null : mergeGroupMap.get(s.getSubject().getId());

                Map<Integer, BigDecimal> compMarks = bundle.markMap
                        .getOrDefault(enrollment.getId(), Collections.emptyMap())
                        .getOrDefault(s.getSubject().getId(), Collections.emptyMap());
                boolean appeared = !compMarks.isEmpty();
                BigDecimal total = sumComponentMarks(comps, compMarks);

                // The (4th) badge reflects ONLY the student's actual 4th pick
                // (their override subject; falling back to the class default
                // when no override is set). Compulsory-junction subjects are
                // mandatory replacements for THIS student, not 4th picks,
                // so they must not get the badge.
                boolean isStudentActualFourth = isFourth;

                ProgressReportData.SubjectResult sr = new ProgressReportData.SubjectResult();
                sr.setSubjectId(s.getSubject().getId());
                sr.setFourthSubject(isStudentActualFourth);
                sr.setAppeared(appeared);
                sr.setComponentMarks(new HashMap<>(compMarks));
                if (!appeared) {
                    int sid = s.getSubject().getId();
                    if (bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet()).contains(sid))
                        sr.setStatus("EXPELLED");
                    else if (bundle.absentSubjects.getOrDefault(enrollment.getId(), Collections.emptySet()).contains(sid))
                        sr.setStatus("ABSENT");
                }

                if (appeared) {
                    sr.setTotalMarks(total);
                    Grade grade = resolveGradeByPercentage(total, structure.getTotalMarks(), sortedGrades);
                    boolean passed = isSubjectPassed(total, structure.getPassMarks(), grade, comps, compMarks);
                    if (!passed) grade = getFailGrade(sortedGrades);
                    if (grade != null) { sr.setGradeName(grade.getName()); sr.setGpaValue(grade.getGpaValue()); }
                    sr.setPassed(passed);
                    if (mergeGroupId != null) {
                        grandTotal = grandTotal.add(total);
                        mgObtained.merge(mergeGroupId, total, BigDecimal::add);
                        mgTotalMax.merge(mergeGroupId, structure.getTotalMarks(), Integer::sum);
                        if (structure.getPassMarks() != null) mgPassMarks.merge(mergeGroupId, structure.getPassMarks(), Integer::sum);
                        mgAnyAppeared.merge(mergeGroupId, true, Boolean::logicalOr);
                        for (MarkingStructureComponent comp : comps) {
                            if (comp.getPassMarks() != null) {
                                int cid = comp.getExamComponent().getId();
                                BigDecimal cm = compMarks.getOrDefault(cid, BigDecimal.ZERO);
                                mgCompObtained.computeIfAbsent(mergeGroupId, k -> new HashMap<>()).merge(cid, cm, BigDecimal::add);
                                mgCompPassMarks.computeIfAbsent(mergeGroupId, k -> new HashMap<>()).merge(cid, comp.getPassMarks(), Integer::sum);
                            }
                        }
                    } else if (!isFourth) {
                        grandTotal = grandTotal.add(total);
                        if (grade != null) mandatoryGpas.add(grade.getGpaValue());
                        if (!passed) { overallPassed = false; failedCount++; }
                    } else {
                        fourthTotal = fourthTotal.add(total);
                        if (grade != null && s.getSubject().getId().equals(overrideMap.get(enrollment.getId()))) {
                            fourthGpa = grade.getGpaValue();
                        }
                    }
                } else if (mergeGroupId != null) {
                    mgObtained.merge(mergeGroupId, BigDecimal.ZERO, BigDecimal::add);
                    mgTotalMax.merge(mergeGroupId, structure.getTotalMarks(), Integer::sum);
                    if (structure.getPassMarks() != null) mgPassMarks.merge(mergeGroupId, structure.getPassMarks(), Integer::sum);
                    mgAnyAppeared.merge(mergeGroupId, false, Boolean::logicalOr);
                } else if (!isFourth) {
                    overallPassed = false;
                    failedCount++;
                }
                subjectResults.add(sr);
            }

            for (Integer subId : bundle.expelledSubjects.getOrDefault(enrollment.getId(), Collections.emptySet())) {
                Integer gid = mergeGroupMap.get(subId);
                if (gid != null && mgObtained.containsKey(gid)) {
                    mgObtained.remove(gid); mgTotalMax.remove(gid); mgPassMarks.remove(gid);
                    mgAnyAppeared.remove(gid); mgCompObtained.remove(gid); mgCompPassMarks.remove(gid);
                    overallPassed = false;
                    failedCount++;
                }
            }
            int mergedFailed = applyMergeGroupGpas(mgObtained, mgTotalMax, mgPassMarks, mgCompObtained, mgCompPassMarks, mgAnyAppeared, sortedGrades, mandatoryGpas);
            if (mergedFailed > 0) { overallPassed = false; failedCount += mergedFailed; }

            report.setSubjectResults(subjectResults);
            // Passed students get the 4th subject folded into their total —
            // matches the marksheet footer and lines up the rank with what
            // the reader sees on the page.
            report.setTotalMarks(withFourth(grandTotal, fourthTotal, overallPassed));
            report.setPassed(overallPassed);
            report.setFailedSubjectCount(failedCount);

            if (overallPassed && !mandatoryGpas.isEmpty()) {
                double sum = mandatoryGpas.stream().mapToDouble(Double::doubleValue).sum();
                report.setGpaWithout4th(round2(Math.min(topGpa(sortedGrades), sum / mandatoryGpas.size())));
                report.setOverallGpa(round2(computeOverallGpa(mandatoryGpas, fourthGpa, sortedGrades)));
            } else {
                report.setGpaWithout4th(0.0);
                report.setOverallGpa(0.0);
            }
            return report;
        }).collect(Collectors.toList());

        // Rank by the with-4th total; failed students get no position (MeritRanking).
        Map<Long, BigDecimal> totalMarksMap = new HashMap<>();
        Map<Long, Double> gpaMap = new HashMap<>();
        Map<Long, Boolean> passedMap = new HashMap<>();
        for (ProgressReportData.StudentReport r : allReports) {
            totalMarksMap.put(r.getEnrollmentId(), r.getTotalMarks());
            gpaMap.put(r.getEnrollmentId(), r.getOverallGpa());
            passedMap.put(r.getEnrollmentId(), r.isPassed());
        }
        RankMaps rankMaps = computeRankMaps(allEnrollments, totalMarksMap, gpaMap, passedMap, examClass, routineAcademicYearId);
        for (ProgressReportData.StudentReport r : allReports) {
            r.setClassRank(rankMaps.classRankMap.get(r.getEnrollmentId()));
            r.setGenderSectionRank(rankMaps.genderSectionRankMap.get(r.getEnrollmentId()));
            r.setSectionRank(rankMaps.sectionRankMap.get(r.getEnrollmentId()));
            r.setGroupRank(rankMaps.groupRankMap.get(r.getEnrollmentId()));
        }

        // Apply the display filter now that ranks are assigned
        Set<Long> filteredEnrollmentIds = allEnrollments.stream()
                .filter(e -> matchesFilter(e, shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll))
                .map(Enrollment::getId)
                .collect(Collectors.toSet());
        List<ProgressReportData.StudentReport> studentReports = allReports.stream()
                .filter(r -> filteredEnrollmentIds.contains(r.getEnrollmentId()))
                .collect(Collectors.toList());

        studentReports.sort(Comparator.comparingInt(r -> r.getClassRoll() != null ? r.getClassRoll() : Integer.MAX_VALUE));

        ProgressReportData result = new ProgressReportData();
        result.setExamRoutineId(examRoutineId);
        result.setRoutineTitle(routine.getTitle());
        result.setExamTypeName(routine.getExamType().getName());
        result.setClassName(examClass.getName());
        result.setAcademicYearName(routine.getAcademicYear() != null ? routine.getAcademicYear().getYearName() : "");
        result.setUseGpaForResult(Boolean.TRUE.equals(examClass.getUseGpaForResult()));
        result.setComponents(components);
        result.setSubjects(subjectInfos);
        result.setStudents(studentReports);
        return result;
    }

    /**
     * Progress-report partition. Returns the data already split per group so
     * the PDF service can render Science students with Science subjects, then
     * Humanities students with Humanities subjects, etc. — no shared subject
     * list with blanks across groups.
     *
     * - When a groupId is passed, returns a single-element list containing
     *   the result for that group (same as a direct getProgressReportData
     *   call).
     * - When groupId is null, partitions the class by student_group_id and
     *   calls getProgressReportData once per group, plus once for any
     *   no-group bucket. Each ProgressReportData carries the curriculum-
     *   filtered subjects list relevant to its group.
     *
     * Used only by ProgressReportPdfService — other consumers stick with
     * getProgressReportData.
     */
    public List<ProgressReportData> getProgressReportDataPartitioned(
            Integer examRoutineId, Integer classId, Integer shiftId,
            Integer genderSectionId, Long sectionId, Integer groupId,
            Integer startRoll, Integer endRoll) {

        if (groupId != null) {
            return List.of(getProgressReportData(examRoutineId, classId, shiftId,
                    genderSectionId, sectionId, groupId, startRoll, endRoll));
        }

        // Discover the distinct groups present in the class. We need both the
        // group ids AND whether there's a no-group bucket. Order preserved
        // so the PDF renders groups consistently across downloads.
        ExamRoutine routine = examRoutineRepository.findById(examRoutineId)
                .orElseThrow(() -> new RuntimeException("Exam routine not found: " + examRoutineId));
        Integer academicYearId = routine.getAcademicYear() != null ? routine.getAcademicYear().getId() : null;
        List<Enrollment> allEnrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, academicYearId, shiftId, null, null, null, null, null);

        LinkedHashSet<Integer> distinctGroups = new LinkedHashSet<>();
        boolean hasNoGroupBucket = false;
        for (Enrollment e : allEnrollments) {
            if (e.getStudentGroup() != null) distinctGroups.add(e.getStudentGroup().getId());
            else hasNoGroupBucket = true;
        }

        List<ProgressReportData> partitions = new ArrayList<>();
        for (Integer gId : distinctGroups) {
            try {
                partitions.add(getProgressReportData(examRoutineId, classId, shiftId,
                        genderSectionId, sectionId, gId, startRoll, endRoll));
            } catch (RuntimeException ignored) {
                // No sessions for this group — skip rather than fail the
                // whole PDF.
            }
        }
        if (hasNoGroupBucket) {
            try {
                ProgressReportData data = getProgressReportData(examRoutineId, classId, shiftId,
                        genderSectionId, sectionId, null, startRoll, endRoll);
                // When called with groupId=null on the no-group bucket, the
                // method returns all students. We need to narrow the students
                // list to only those without a group assigned.
                List<ProgressReportData.StudentReport> rows = data.getStudents().stream()
                        .filter(r -> r.getGroupName() == null || r.getGroupName().isBlank())
                        .collect(Collectors.toList());
                data.setStudents(rows);
                partitions.add(data);
            } catch (RuntimeException ignored) {}
        }
        return partitions;
    }

    // ─── ANNUAL (GRAND FINAL) PROGRESS REPORT ────────────────────────────────────

    /**
     * Grand Final progress report data, split per group like the per-exam report
     * (each group gets its own subject list). The marks, grades, GPA and
     * positions are the annual result's own, so the card matches Annual Results.
     */
    @Transactional(readOnly = true)
    public List<AnnualProgressReportData> getAnnualProgressReportDataPartitioned(
            Integer academicYearId, Integer classId, Integer shiftId,
            Integer genderSectionId, Long sectionId, Integer groupId,
            Integer startRoll, Integer endRoll) {

        List<AnnualProgressReportData> parts = annualProgressReportPartitions(academicYearId, classId, shiftId,
                genderSectionId, sectionId, groupId, startRoll, endRoll);
        // With a group selected, the usual positions within that group stay (user, 2026-12-22).
        if (groupId == null && !parts.isEmpty() && grandFinalMergesGroups(parts.get(0).getAnnual().getClassName(),
                parts.get(0).getAnnual().getAcademicYearName())) {
            // Every group is needed for the ranking, also when a shift filter leaves one out.
            List<AnnualProgressReportData> all = shiftId == null ? parts
                    : annualProgressReportPartitions(academicYearId, classId, null, null, null, null, null, null);
            AnnualResultResponse annual = parts.get(0).getAnnual();
            rankGrandFinalsAcrossGroups(
                    enrollmentRepository.findAllByClassIdAndFilters(classId, academicYearId, null, null, null, null, null, null),
                    all.stream().map(AnnualProgressReportData::getGrandFinals).toList(),
                    parts.stream().map(AnnualProgressReportData::getGrandFinals).toList(),
                    annual.isUseGpaForResult() && !grandFinalRanksByAverage(annual.getClassName()));
        }
        return parts;
    }

    private List<AnnualProgressReportData> annualProgressReportPartitions(
            Integer academicYearId, Integer classId, Integer shiftId,
            Integer genderSectionId, Long sectionId, Integer groupId,
            Integer startRoll, Integer endRoll) {

        if (groupId != null) {
            return List.of(getAnnualProgressReportData(academicYearId, classId, shiftId,
                    genderSectionId, sectionId, groupId, startRoll, endRoll, false));
        }

        List<Enrollment> classEnrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, academicYearId, shiftId, null, null, null, null, null);
        LinkedHashSet<Integer> distinctGroups = new LinkedHashSet<>();
        boolean hasNoGroupBucket = false;
        for (Enrollment e : classEnrollments) {
            if (e.getStudentGroup() != null) distinctGroups.add(e.getStudentGroup().getId());
            else hasNoGroupBucket = true;
        }

        List<AnnualProgressReportData> partitions = new ArrayList<>();
        for (Integer gId : distinctGroups) {
            try {
                partitions.add(getAnnualProgressReportData(academicYearId, classId, shiftId,
                        genderSectionId, sectionId, gId, startRoll, endRoll, false));
            } catch (RuntimeException ignored) {
                // No exams for this group: skip it rather than fail the whole PDF.
            }
        }
        if (hasNoGroupBucket) {
            try {
                partitions.add(getAnnualProgressReportData(academicYearId, classId, shiftId,
                        genderSectionId, sectionId, null, startRoll, endRoll, true));
            } catch (RuntimeException ignored) {}
        }
        return partitions;
    }

    private AnnualProgressReportData getAnnualProgressReportData(
            Integer academicYearId, Integer classId, Integer shiftId,
            Integer genderSectionId, Long sectionId, Integer groupId,
            Integer startRoll, Integer endRoll, boolean onlyWithoutGroup) {

        AnnualResultResponse annual = getAnnualResult(academicYearId, classId, shiftId,
                genderSectionId, sectionId, groupId, startRoll, endRoll);
        if (onlyWithoutGroup) {
            annual.setStudents(annual.getStudents().stream()
                    .filter(r -> r.getGroupId() == null)
                    .collect(Collectors.toList()));
        }

        // Same sessions and marks the annual result was built from.
        List<ExamSession> sessions = deduplicateByRoutineAndSubject(examSessionRepository
                .findForAnnualByClassWithGroupFilter(academicYearId, classId, groupId));
        List<Enrollment> allEnrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, academicYearId, null, null, null, groupId, null, null);
        AnnualDataBundle bundle = loadAnnualData(sessions, classId, allEnrollments);

        // Components per exam, in component order.
        List<AnnualProgressReportData.RoutineColumn> routineColumns = new ArrayList<>();
        for (AnnualResultResponse.RoutineInfo ri : annual.getRoutines()) {
            Map<Integer, ProgressReportData.ComponentInfo> comps = new HashMap<>();
            for (ExamSession s : sessions) {
                if (!s.getExamRoutine().getId().equals(ri.getRoutineId())) continue;
                for (MarkingStructureComponent msc : bundle.sessionComponentsMap.getOrDefault(s.getId(), Collections.emptyList())) {
                    ExamComponent ec = msc.getExamComponent();
                    comps.computeIfAbsent(ec.getId(), id -> {
                        ProgressReportData.ComponentInfo ci = new ProgressReportData.ComponentInfo();
                        ci.setComponentId(ec.getId());
                        ci.setComponentName(ec.getName());
                        ci.setOrderIndex(ec.getOrderIndex() != null ? ec.getOrderIndex() : 999);
                        return ci;
                    });
                }
            }
            AnnualProgressReportData.RoutineColumn col = new AnnualProgressReportData.RoutineColumn();
            col.setRoutineId(ri.getRoutineId());
            col.setTitle(ri.getRoutineTitle());
            col.setComponents(comps.values().stream()
                    .sorted(Comparator.comparingInt(ProgressReportData.ComponentInfo::getOrderIndex))
                    .collect(Collectors.toList()));
            routineColumns.add(col);
        }

        // Highest annual total per subject (every exam added) among those who sat it.
        Map<Integer, BigDecimal> highest = new HashMap<>();
        for (Map.Entry<Integer, List<ExamSession>> entry : bundle.sessionsBySubject.entrySet()) {
            BigDecimal best = BigDecimal.ZERO;
            for (Enrollment e : allEnrollments) {
                Map<String, Map<Integer, BigDecimal>> marks = bundle.markMap.getOrDefault(e.getId(), Collections.emptyMap());
                BigDecimal total = BigDecimal.ZERO;
                boolean any = false;
                for (ExamSession s : entry.getValue()) {
                    if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
                    Map<Integer, BigDecimal> cm = marks.get(s.getExamRoutine().getId() + "_" + entry.getKey());
                    if (cm == null || cm.isEmpty()) continue;
                    any = true;
                    total = total.add(sumComponentMarks(bundle.sessionComponentsMap.getOrDefault(s.getId(), Collections.emptyList()), cm));
                }
                if (any && total.compareTo(best) > 0) best = total;
            }
            highest.put(entry.getKey(), best);
        }

        // Student details and the (4th) badge: only the student's own 4th pick.
        Set<Integer> defaultFourth = loadFourthSubjectIds(classId, groupId);
        Map<Long, Integer> overrideMap = loadOverrideMap(allEnrollments);
        Map<Long, AnnualProgressReportData.StudentDetails> details = new HashMap<>();
        for (Enrollment e : allEnrollments) {
            AnnualProgressReportData.StudentDetails d = new AnnualProgressReportData.StudentDetails();
            if (e.getStudent() != null) {
                d.setFatherPhone(e.getStudent().getFatherPhone());
                d.setMotherPhone(e.getStudent().getMotherPhone());
                if (e.getStudent().getImage() != null) d.setImageUrl(e.getStudent().getImage().getImageUrl());
            }
            Integer override = overrideMap.get(e.getId());
            d.setFourthBadgeSubjectIds(override != null ? Set.of(override) : defaultFourth);
            details.put(e.getId(), d);
        }

        // Each exam's own result for the summary table: the per-exam progress report's numbers.
        // Loaded for the whole group (not the filtered students) because the Grand Final positions
        // rank everyone. An exam counts for a student if they sat at least one paper in it or were marked
        // ABSENT / EXPELLED in it (user, 2026-12-13: a student absent from the whole annual exam failed it, so the
        // Grand Final fails too and the average takes that exam as 0). Exams with nothing entered for the student
        // (not held yet, or admitted later) still don't count.
        Map<Integer, Map<Long, ProgressReportData.StudentReport>> examSummaries = new LinkedHashMap<>();
        Map<Long, List<ProgressReportData.StudentReport>> satExams = new HashMap<>();
        for (AnnualResultResponse.RoutineInfo ri : annual.getRoutines()) {
            try {
                ProgressReportData pr = getProgressReportData(ri.getRoutineId(), classId, null,
                        null, null, groupId, null, null);
                Map<Long, ProgressReportData.StudentReport> byStudent = new HashMap<>();
                for (ProgressReportData.StudentReport sr : pr.getStudents()) {
                    if (countsForGrandFinal(sr)) satExams.computeIfAbsent(sr.getEnrollmentId(), k -> new ArrayList<>()).add(sr);
                    sr.setSubjectResults(null);
                    byStudent.put(sr.getEnrollmentId(), sr);
                }
                examSummaries.put(ri.getRoutineId(), byStudent);
            } catch (RuntimeException ignored) {
                // No papers for this group in that exam: its row prints dashes.
            }
        }

        AnnualProgressReportData data = new AnnualProgressReportData();
        data.setAnnual(annual);
        data.setRoutines(routineColumns);
        data.setExamSummaries(examSummaries);
        data.setGrandFinals(buildGrandFinals(allEnrollments, satExams,
                annual.isUseGpaForResult() && !grandFinalRanksByAverage(annual.getClassName()),
                enrollmentRepository.countGenderSectionsInClass(classId, academicYearId) > 1));
        data.setMergeGroups(loadMergeGroupMap(classId, groupId));
        data.setHighestMarks(highest);
        data.setComponentMarks(bundle.markMap);
        data.setDetails(details);
        return data;
    }

    /**
     * Classes whose Grand Final positions rank on the average marks first, GPA only as the tie-break (user,
     * 2026-12-20, LRDM, temporary "until further notice"). Pass/fail is unchanged: a failed student still gets no
     * position. Every other class keeps GPA first. Hifzul Quran and Najira added 2026-12-26 (user). Matched on the
     * class name (LRDM: ids 2, 3, 4, 5, 58, 37, 55, 56).
     */
    static final Set<String> GRAND_FINAL_AVERAGE_RANK_CLASSES = Set.of(
            "PLAY", "G. NURSERY", "IBTEDAIE ONE", "IBTEDAIE TWO", "IBTEDAIE THREE", "IBTEDAIE FOUR",
            "HIFZUL QURAN", "NAJIRA");

    static boolean grandFinalRanksByAverage(String className) {
        return className != null
                && GRAND_FINAL_AVERAGE_RANK_CLASSES.contains(className.trim().replaceAll("\\s+", " ").toUpperCase());
    }

    /**
     * Grand Finals ranked with the groups merged and by section only (user, 2026-12-22, LRDM): Dakhil Nine, academic
     * year 2026 only, when no group is selected. The class position is ranked within the section too, so it equals the
     * section position. With a group selected, and on the transcript's exam rows, positions stay within the group.
     */
    static boolean grandFinalMergesGroups(String className, String academicYearName) {
        return className != null && academicYearName != null
                && "DAKHIL NINE".equals(className.trim().replaceAll("\\s+", " ").toUpperCase())
                && "2026".equals(academicYearName.trim());
    }

    /**
     * Replaces the positions in {@code targets} with section positions ranked over all groups (gender section when a
     * student has no section); the class position is the same number. {@code all} holds the Grand Finals of every group; a part for
     * students without a group comes last and may repeat the others, so the first one found counts.
     */
    static void rankGrandFinalsAcrossGroups(List<Enrollment> enrollments,
                                            List<Map<Long, AnnualProgressReportData.GrandFinal>> all,
                                            List<Map<Long, AnnualProgressReportData.GrandFinal>> targets, boolean gpaFirst) {
        Map<Long, AnnualProgressReportData.GrandFinal> byStudent = new HashMap<>();
        all.forEach(part -> part.forEach(byStudent::putIfAbsent));
        List<MeritRanking.Candidate> candidates = new ArrayList<>();
        for (Enrollment e : enrollments) {
            AnnualProgressReportData.GrandFinal gf = byStudent.get(e.getId());
            if (gf == null) continue;
            candidates.add(new MeritRanking.Candidate(e.getId(), null,
                    e.getGenderSection() != null ? e.getGenderSection().getId() : null,
                    e.getSection() != null ? e.getSection().getId() : null,
                    e.getClassRoll(), gf.getGpa(), gf.getTotalMarks(), gf.isPassed()));
        }
        Map<Long, MeritRanking.Positions> positions = MeritRanking.rank(candidates, gpaFirst, null);
        targets.forEach(part -> part.forEach((id, gf) -> {
            MeritRanking.Positions p = positions.getOrDefault(id, MeritRanking.Positions.NONE);
            gf.setClassRank(p.sectionPosition());
            gf.setGenderSectionRank(p.shiftPosition());
            gf.setSectionRank(p.sectionPosition());
        }));
    }

    /**
     * An exam counts toward a student's Grand Final when its own result says Failed (user, 2026-12-15: the transcript's
     * exam row shows Failed, so the Grand Final must fail too, even with nothing entered), or once any paper of it has
     * a mark or an ABSENT / EXPELLED entry.
     */
    static boolean countsForGrandFinal(ProgressReportData.StudentReport sr) {
        if (!sr.isPassed()) return true;
        return sr.getSubjectResults() != null
                && sr.getSubjectResults().stream().anyMatch(x -> x.isAppeared() || x.getStatus() != null);
    }

    /**
     * Grand Final rows (see {@link AnnualProgressReportData.GrandFinal}): each student's counted exams averaged,
     * then ranked on those averages with the usual MeritRanking.
     */
    static Map<Long, AnnualProgressReportData.GrandFinal> buildGrandFinals(
            List<Enrollment> enrollments, Map<Long, List<ProgressReportData.StudentReport>> satExams,
            boolean gpaFirst, boolean severalShifts) {
        Map<Long, AnnualProgressReportData.GrandFinal> out = new HashMap<>();
        List<MeritRanking.Candidate> candidates = new ArrayList<>();
        for (Enrollment e : enrollments) {
            List<ProgressReportData.StudentReport> exams = satExams.getOrDefault(e.getId(), Collections.emptyList());
            if (exams.isEmpty()) continue;
            int n = exams.size();
            boolean passed = exams.stream().allMatch(ProgressReportData.StudentReport::isPassed);
            BigDecimal total = exams.stream()
                    .map(r -> r.getTotalMarks() != null ? r.getTotalMarks() : BigDecimal.ZERO)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);

            AnnualProgressReportData.GrandFinal gf = new AnnualProgressReportData.GrandFinal();
            gf.setExamsCounted(n);
            gf.setTotalMarks(total);
            gf.setPassed(passed);
            gf.setGpa(passed ? Math.round(exams.stream()
                    .mapToDouble(r -> r.getOverallGpa() != null ? r.getOverallGpa() : 0.0).average().orElse(0) * 100.0) / 100.0 : 0.0);
            gf.setGpaWithout4th(passed ? Math.round(exams.stream()
                    .mapToDouble(r -> r.getGpaWithout4th() != null ? r.getGpaWithout4th() : 0.0).average().orElse(0) * 100.0) / 100.0 : 0.0);
            gf.setFailedSubjectCount(exams.stream().mapToInt(ProgressReportData.StudentReport::getFailedSubjectCount).sum());
            out.put(e.getId(), gf);

            candidates.add(new MeritRanking.Candidate(e.getId(),
                    e.getStudentGroup() != null ? e.getStudentGroup().getId() : null,
                    e.getGenderSection() != null ? e.getGenderSection().getId() : null,
                    e.getSection() != null ? e.getSection().getId() : null,
                    e.getClassRoll(), gf.getGpa(), total, passed));
        }
        MeritRanking.rank(candidates, gpaFirst, severalShifts).forEach((id, p) -> {
            AnnualProgressReportData.GrandFinal gf = out.get(id);
            gf.setClassRank(p.classPosition());
            gf.setGenderSectionRank(p.shiftPosition());
            gf.setSectionRank(p.sectionPosition());
        });
        return out;
    }

    // ─── STATS – ROUTINE ─────────────────────────────────────────────────────────

    public RoutineStatsResponse getRoutineStats(Integer examRoutineId, Integer classId, Integer shiftId, Integer genderSectionId, Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        ExamRoutine routine = examRoutineRepository.findById(examRoutineId)
                .orElseThrow(() -> new RuntimeException("Exam routine not found: " + examRoutineId));

        List<ExamSession> sessions = deduplicateBySubject(examSessionRepository
                .findForRoutineAndClassWithGroupFilter(examRoutineId, classId, groupId));
        if (sessions.isEmpty()) throw new RuntimeException("No sessions found");

        Class examClass = sessions.get(0).getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> fourthSubjectIds = loadFourthSubjectIds(classId, groupId);

        Integer routineAcademicYearId = routine.getAcademicYear() != null ? routine.getAcademicYear().getId() : null;
        List<Enrollment> enrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, routineAcademicYearId, shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll);
        SessionDataBundle bundle = loadSessionData(sessions, classId, enrollments);

        List<RoutineStatsResponse.SubjectStats> subjectStatsList = new ArrayList<>();
        for (ExamSession s : sessions) {
            if (!bundle.sessionStructureMap.containsKey(s.getId())) continue;
            MarkingStructure structure = bundle.sessionStructureMap.get(s.getId());
            List<MarkingStructureComponent> components = bundle.sessionComponentsMap.get(s.getId());
            StatsAggregator agg = new StatsAggregator();

            for (Enrollment enrollment : enrollments) {
                Map<Integer, BigDecimal> compMarks = bundle.markMap
                        .getOrDefault(enrollment.getId(), Collections.emptyMap())
                        .getOrDefault(s.getSubject().getId(), Collections.emptyMap());
                if (compMarks.isEmpty()) continue;
                BigDecimal total = sumComponentMarks(components, compMarks);
                Grade grade = resolveGradeByPercentage(total, structure.getTotalMarks(), sortedGrades);
                agg.add(total.doubleValue(), grade != null ? grade.getName() : "F",
                        isSubjectPassed(total, structure.getPassMarks(), grade));
            }

            RoutineStatsResponse.SubjectStats stats = new RoutineStatsResponse.SubjectStats();
            stats.setSubjectId(s.getSubject().getId());
            stats.setSubjectName(s.getSubject().getName());
            stats.setFourthSubject(fourthSubjectIds.contains(s.getSubject().getId()));
            stats.setAppeared(agg.appeared);
            stats.setPassed(agg.passed);
            stats.setFailed(agg.failed);
            stats.setAverageMarks(agg.average());
            stats.setHighestMarks(agg.highest());
            stats.setLowestMarks(agg.lowest());
            stats.setGradeDistribution(agg.gradeDistribution);
            subjectStatsList.add(stats);
        }

        RoutineStatsResponse response = new RoutineStatsResponse();
        response.setExamRoutineId(examRoutineId);
        response.setRoutineTitle(routine.getTitle());
        response.setExamTypeName(routine.getExamType().getName());
        response.setClassName(examClass.getName());
        response.setTotalEnrolled(enrollments.size());
        response.setSubjectStats(subjectStatsList);
        return response;
    }

    // ─── STATS – ANNUAL ──────────────────────────────────────────────────────────

    public AnnualStatsResponse getAnnualStats(Integer academicYearId, Integer classId, Integer shiftId, Integer genderSectionId, Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        AcademicYear year = academicYearRepository.findById(academicYearId)
                .orElseThrow(() -> new RuntimeException("Academic year not found: " + academicYearId));

        List<ExamSession> sessions = deduplicateByRoutineAndSubject(examSessionRepository
                .findForAnnualByClassWithGroupFilter(academicYearId, classId, groupId));
        if (sessions.isEmpty()) throw new RuntimeException("No sessions found for this academic year");

        Class examClass = sessions.get(0).getExamClass();
        List<Grade> sortedGrades = loadSortedGrades(examClass);
        Set<Integer> fourthSubjectIds = loadFourthSubjectIds(classId, groupId);

        List<Enrollment> enrollments = enrollmentRepository
                .findAllByClassIdAndFilters(classId, academicYearId, shiftId, genderSectionId, sectionId, groupId, startRoll, endRoll);
        AnnualDataBundle bundle = loadAnnualData(sessions, classId, enrollments);
        List<Integer> orderedSubjectIds = bundle.sessionsBySubject.keySet().stream().sorted().collect(Collectors.toList());

        Map<Integer, String> subjectNameMap = sessions.stream()
                .collect(Collectors.toMap(s -> s.getSubject().getId(), s -> s.getSubject().getName(), (a, b) -> a));

        List<AnnualStatsResponse.SubjectStats> subjectStatsList = new ArrayList<>();
        for (Integer subjectId : orderedSubjectIds) {
            List<ExamSession> subjectSessions = bundle.sessionsBySubject.get(subjectId).stream()
                    .filter(s -> bundle.sessionStructureMap.containsKey(s.getId()))
                    .collect(Collectors.toList());
            if (subjectSessions.isEmpty()) continue;

            MarkingStructure refStructure = bundle.sessionStructureMap.get(subjectSessions.get(0).getId());
            StatsAggregator agg = new StatsAggregator();

            for (Enrollment enrollment : enrollments) {
                AnnualSubjectData asd = computeAnnualSubjectData(subjectId, bundle, enrollment.getId(), sortedGrades);
                if (asd == null || !asd.appeared || asd.totalMax == 0) continue;
                agg.add(asd.scaled.doubleValue(), asd.grade != null ? asd.grade.getName() : "F", asd.passed);
            }

            AnnualStatsResponse.SubjectStats stats = new AnnualStatsResponse.SubjectStats();
            stats.setSubjectId(subjectId);
            stats.setSubjectName(subjectNameMap.getOrDefault(subjectId, ""));
            stats.setFourthSubject(fourthSubjectIds.contains(subjectId));
            stats.setAppeared(agg.appeared);
            stats.setPassed(agg.passed);
            stats.setFailed(agg.failed);
            stats.setAverageMarks(agg.average());
            stats.setHighestMarks(agg.highest());
            stats.setLowestMarks(agg.lowest());
            stats.setGradeDistribution(agg.gradeDistribution);
            subjectStatsList.add(stats);
        }

        AnnualStatsResponse response = new AnnualStatsResponse();
        response.setAcademicYearId(academicYearId);
        response.setAcademicYearName(year.getYearName());
        response.setClassName(examClass.getName());
        response.setTotalEnrolled(enrollments.size());
        response.setSubjectStats(subjectStatsList);
        return response;
    }

    // ─── SESSION DEDUPLICATION ───────────────────────────────────────────────────

    private List<ExamSession> deduplicateBySubject(List<ExamSession> sessions) {
        Map<Integer, ExamSession> seen = new LinkedHashMap<>();
        for (ExamSession s : sessions) {
            seen.putIfAbsent(s.getSubject().getId(), s);
        }
        return new ArrayList<>(seen.values());
    }

    private List<ExamSession> deduplicateByRoutineAndSubject(List<ExamSession> sessions) {
        Map<String, ExamSession> seen = new LinkedHashMap<>();
        for (ExamSession s : sessions) {
            seen.putIfAbsent(s.getExamRoutine().getId() + "_" + s.getSubject().getId(), s);
        }
        return new ArrayList<>(seen.values());
    }

    // ─── PRIVATE HELPERS ─────────────────────────────────────────────────────────

    // Grade policy ranges are 0-100 percentages, so raw marks must be scaled first.
    private Grade resolveGradeByPercentage(BigDecimal obtained, int totalMax, List<Grade> sortedGradesDesc) {
        if (totalMax <= 0) return resolveGrade(0, sortedGradesDesc);
        double pct = obtained.multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(totalMax), 4, RoundingMode.HALF_UP)
                .doubleValue();
        return resolveGrade(pct, sortedGradesDesc);
    }

    private Grade resolveGrade(double marks, List<Grade> sortedGradesDesc) {
        if (sortedGradesDesc.isEmpty()) return null;
        return sortedGradesDesc.stream()
                .filter(g -> marks >= g.getMinMark())
                .findFirst()
                .orElse(sortedGradesDesc.get(sortedGradesDesc.size() - 1));
    }

    private double computeOverallGpa(List<Double> mandatoryGpas, Double fourthSubjectGpa, List<Grade> sortedGrades) {
        double sum = mandatoryGpas.stream().mapToDouble(Double::doubleValue).sum();
        double bonus = fourthSubjectBonus(fourthSubjectGpa);
        // The 4th-subject bonus can push the average past the top grade; cap it at the class policy's top grade value.
        return Math.min(topGpa(sortedGrades), (sum + bonus) / mandatoryGpas.size());
    }

    /** The highest grade value in the class's grading policy (5.0 when the class has none, as before). */
    private double topGpa(List<Grade> sortedGrades) {
        return sortedGrades.stream().map(Grade::getGpaValue).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).max().orElse(5.0);
    }

    private double fourthSubjectBonus(Double gpaValue) {
        if (gpaValue == null) return 0.0;
        if (gpaValue >= 5.0) return 3.0;
        if (gpaValue >= 4.0) return 2.0;
        if (gpaValue >= 3.5) return 1.0;
        return 0.0;
    }

    private boolean isSubjectPassed(BigDecimal total, Integer passMarks, Grade grade) {
        if (passMarks != null) return total.compareTo(BigDecimal.valueOf(passMarks)) >= 0;
        return grade != null && grade.getGpaValue() > 0.0;
    }

    private boolean anyComponentFailed(List<MarkingStructureComponent> components, Map<Integer, BigDecimal> compMarks) {
        return components.stream()
                .filter(c -> c.getPassMarks() != null)
                .anyMatch(c -> compMarks.getOrDefault(c.getExamComponent().getId(), BigDecimal.ZERO)
                        .compareTo(BigDecimal.valueOf(c.getPassMarks())) < 0);
    }

    private Grade getFailGrade(List<Grade> sortedGrades) {
        return sortedGrades.isEmpty() ? null : sortedGrades.get(sortedGrades.size() - 1);
    }

    private boolean isSubjectPassed(BigDecimal total, Integer passMarks, Grade grade,
                                    List<MarkingStructureComponent> components, Map<Integer, BigDecimal> compMarks) {
        if (anyComponentFailed(components, compMarks)) return false;
        if (passMarks != null) return total.compareTo(BigDecimal.valueOf(passMarks)) >= 0;
        return grade != null && grade.getGpaValue() > 0.0;
    }

    private List<Grade> loadSortedGrades(Class examClass) {
        if (examClass.getGradingPolicy() == null) return Collections.emptyList();
        List<Grade> grades = gradeRepository.findByGradingPolicyId(examClass.getGradingPolicy().getId());
        grades.sort(Comparator.comparingDouble(Grade::getMinMark).reversed());
        return grades;
    }

    // Batch-load override map for a list of enrollments: enrollmentId -> overridden subjectId (GPA bonus subject)
    private Map<Long, Integer> loadOverrideMap(List<Enrollment> enrollments) {
        List<Long> ids = enrollments.stream().map(Enrollment::getId).collect(Collectors.toList());
        Map<Long, Integer> map = new HashMap<>();
        for (StudentFourthSubjectOverride o : studentFourthSubjectOverrideRepository.findByEnrollmentIdIn(ids)) {
            if (o.getSubject() != null) {
                map.put(o.getEnrollmentId(), o.getSubject().getId());
            }
        }
        return map;
    }

    private Map<Long, Set<Integer>> loadCompulsoryMap(List<Enrollment> enrollments) {
        List<Long> enrollmentIds = enrollments.stream().map(Enrollment::getId).collect(Collectors.toList());
        List<StudentFourthSubjectOverride> overrides = studentFourthSubjectOverrideRepository.findByEnrollmentIdIn(enrollmentIds);
        Map<Long, Set<Integer>> map = new HashMap<>();
        for (StudentFourthSubjectOverride o : overrides) {
            if (o.getCompulsorySubjects() != null && !o.getCompulsorySubjects().isEmpty()) {
                map.put(o.getEnrollmentId(), o.getCompulsorySubjects().stream()
                        .map(s -> s.getId())
                        .collect(Collectors.toSet()));
            }
        }
        return map;
    }

    private Set<Integer> buildStudentFourthSet(Long enrollmentId,
                                                Map<Long, Integer> overrideMap,
                                                Map<Long, Set<Integer>> compulsoryMap) {
        Set<Integer> result = new HashSet<>();
        Integer override = overrideMap.get(enrollmentId);
        if (override != null) result.add(override);
        Set<Integer> compulsory = compulsoryMap.get(enrollmentId);
        if (compulsory != null) result.addAll(compulsory);
        return result;
    }

    /**
     * The student's 4th subject is only the one picked on their override. The other pool subjects ticked there
     * ("compulsory") are compulsory for that student: counted in the GPA, and failing them fails the result.
     * (Before 2026-11-10 they were treated as 4th subjects too, so a student could show two.)
     */
    private static boolean isChosenFourth(Long enrollmentId, Integer subjectId, Map<Long, Integer> overrideMap) {
        return subjectId != null && subjectId.equals(overrideMap.get(enrollmentId));
    }

    private Set<Integer> buildIncludedFourthSubjectIds(Map<Long, Integer> overrideMap,
                                                        Map<Long, Set<Integer>> compulsoryMap) {
        Set<Integer> result = new HashSet<>(overrideMap.values());
        for (Set<Integer> s : compulsoryMap.values()) result.addAll(s);
        return result;
    }

    private Set<Integer> loadFourthSubjectIds(Integer classId, Integer groupId) {
        return classSubjectGroupRepository.findByStudentClassIdAndIsActiveTrue(classId).stream()
                .filter(g -> Boolean.TRUE.equals(g.getIsFourthSubject()))
                .map(g -> g.getSubject().getId())
                .collect(Collectors.toSet());
    }

    private Map<Integer, Integer> loadMergeGroupMap(Integer classId, Integer groupId) {
        // Fetch every class CSG and filter in Java to match the curriculum
        // filter at line 1303. The old JPQL query (findSubjectsForStudent)
        // could silently drop null-group CSGs when a specific groupId was
        // passed, which meant merges saved on compulsory subjects (group=null)
        // vanished on per-group progress reports (DAKHIL NINE/TEN) even though
        // they showed up correctly on the Merge Subjects page.
        return classSubjectGroupRepository.findByStudentClassIdAndIsActiveTrue(classId).stream()
                .filter(g -> g.getStudentGroup() == null
                        || (groupId != null && g.getStudentGroup().getId().equals(groupId)))
                .filter(g -> g.getMergeGroupId() != null)
                .collect(Collectors.toMap(
                        g -> g.getSubject().getId(),
                        ClassSubjectGroup::getMergeGroupId,
                        (a, b) -> a));
    }

    private Map<Integer, Integer> loadMergeOrderMap(Integer classId, Integer groupId) {
        return classSubjectGroupRepository.findByStudentClassIdAndIsActiveTrue(classId).stream()
                .filter(g -> g.getStudentGroup() == null
                        || (groupId != null && g.getStudentGroup().getId().equals(groupId)))
                .collect(Collectors.toMap(
                        g -> g.getSubject().getId(),
                        g -> g.getMergeOrderIndex() != null ? g.getMergeOrderIndex() : 0,
                        (a, b) -> a));
    }

    // Global subject order — Subject.orderIndex is a canonical, class-agnostic
    // display order set by admins (Bangla → English → Math → Science → …).
    // Falls back to 0 for subjects whose orderIndex hasn't been set yet.
    private Map<Integer, Integer> loadSubjectOrderMap() {
        return subjectRepository.findAll().stream()
                .collect(Collectors.toMap(
                        Subject::getId,
                        s -> s.getOrderIndex() != null ? s.getOrderIndex() : 0,
                        (a, b) -> a));
    }

    private List<ExamSession> sortSessionsByMergeOrder(List<ExamSession> sessions,
                                                        Map<Integer, Integer> mergeGroupMap,
                                                        Map<Integer, Integer> mergeOrderMap,
                                                        Map<Integer, Integer> subjectOrderMap) {
        Map<Integer, Integer> originalIdx = new HashMap<>();
        Map<Integer, Integer> mgMinOrder = new HashMap<>();
        for (int i = 0; i < sessions.size(); i++) {
            ExamSession s = sessions.get(i);
            int sid = s.getSubject().getId();
            originalIdx.put(s.getId(), i);
            Integer mgId = mergeGroupMap.get(sid);
            int so = subjectOrderMap.getOrDefault(sid, 0);
            if (mgId != null) mgMinOrder.merge(mgId, so, Math::min);
        }
        List<ExamSession> sorted = new ArrayList<>(sessions);
        // Primary key: subject orderIndex (min across merge group members).
        // Secondary key: mergeOrderIndex within a group; original position for
        // non-merged subjects that share the same orderIndex.
        sorted.sort(Comparator.<ExamSession>comparingInt(s -> {
            int sid = s.getSubject().getId();
            Integer mgId = mergeGroupMap.get(sid);
            if (mgId != null) return mgMinOrder.getOrDefault(mgId, 0);
            return subjectOrderMap.getOrDefault(sid, 0);
        }).thenComparingInt(s -> {
            int sid = s.getSubject().getId();
            Integer mgId = mergeGroupMap.get(sid);
            if (mgId != null) return mergeOrderMap.getOrDefault(sid, 0);
            return originalIdx.getOrDefault(s.getId(), 0);
        }));
        return sorted;
    }

    private List<Integer> sortSubjectIdsByMergeOrder(List<Integer> subjectIds,
                                                      Map<Integer, Integer> mergeGroupMap,
                                                      Map<Integer, Integer> mergeOrderMap,
                                                      Map<Integer, Integer> subjectOrderMap) {
        Map<Integer, Integer> originalIdx = new HashMap<>();
        Map<Integer, Integer> mgMinOrder = new HashMap<>();
        for (int i = 0; i < subjectIds.size(); i++) {
            Integer sid = subjectIds.get(i);
            originalIdx.put(sid, i);
            Integer mgId = mergeGroupMap.get(sid);
            int so = subjectOrderMap.getOrDefault(sid, 0);
            if (mgId != null) mgMinOrder.merge(mgId, so, Math::min);
        }
        List<Integer> sorted = new ArrayList<>(subjectIds);
        sorted.sort(Comparator.<Integer>comparingInt(sid -> {
            Integer mgId = mergeGroupMap.get(sid);
            if (mgId != null) return mgMinOrder.getOrDefault(mgId, 0);
            return subjectOrderMap.getOrDefault(sid, 0);
        }).thenComparingInt(sid -> {
            Integer mgId = mergeGroupMap.get(sid);
            if (mgId != null) return mergeOrderMap.getOrDefault(sid, 0);
            return originalIdx.getOrDefault(sid, 0);
        }));
        return sorted;
    }

    // Returns combined pass/fail per merge group ID, using the same accumulated maps.
    private Map<Integer, Boolean> buildMergePassMap(
            Map<Integer, BigDecimal> mgObtained,
            Map<Integer, Integer> mgTotalMax,
            Map<Integer, Integer> mgPassMarks,
            Map<Integer, Map<Integer, BigDecimal>> mgCompObtained,
            Map<Integer, Map<Integer, Integer>> mgCompPassMarks,
            Map<Integer, Boolean> mgAnyAppeared,
            List<Grade> sortedGrades) {
        Map<Integer, Boolean> result = new HashMap<>();
        for (Integer gid : mgObtained.keySet()) {
            if (!mgAnyAppeared.getOrDefault(gid, false)) { result.put(gid, false); continue; }
            Map<Integer, Integer> compPass = mgCompPassMarks.getOrDefault(gid, Collections.emptyMap());
            Map<Integer, BigDecimal> compObt = mgCompObtained.getOrDefault(gid, Collections.emptyMap());
            boolean anyCompFail = compPass.entrySet().stream()
                    .anyMatch(e -> compObt.getOrDefault(e.getKey(), BigDecimal.ZERO)
                            .compareTo(BigDecimal.valueOf(e.getValue())) < 0);
            if (anyCompFail) { result.put(gid, false); continue; }
            BigDecimal combined = mgObtained.get(gid);
            int combinedMax = mgTotalMax.getOrDefault(gid, 0);
            if (combinedMax == 0) continue;
            Integer combinedPass = mgPassMarks.isEmpty() ? null : mgPassMarks.get(gid);
            Grade grade = resolveGradeByPercentage(combined, combinedMax, sortedGrades);
            result.put(gid, isSubjectPassed(combined, combinedPass, grade));
        }
        return result;
    }

    // Processes accumulated merge group marks and appends merged GPAs to mandatoryGpas.
    // Returns the number of failed (or not-appeared) merge groups.
    private int applyMergeGroupGpas(
            Map<Integer, BigDecimal> mgObtained,
            Map<Integer, Integer> mgTotalMax,
            Map<Integer, Integer> mgPassMarks,
            Map<Integer, Map<Integer, BigDecimal>> mgCompObtained,
            Map<Integer, Map<Integer, Integer>> mgCompPassMarks,
            Map<Integer, Boolean> mgAnyAppeared,
            List<Grade> sortedGrades,
            List<Double> mandatoryGpas) {
        return applyMergeGroupGpas(mgObtained, mgTotalMax, mgPassMarks, mgCompObtained, mgCompPassMarks, mgAnyAppeared, sortedGrades, mandatoryGpas, null);
    }

    // Same, and also records each merge group's combined grade (the fail grade when the pair failed) in gradesOut.
    private int applyMergeGroupGpas(
            Map<Integer, BigDecimal> mgObtained,
            Map<Integer, Integer> mgTotalMax,
            Map<Integer, Integer> mgPassMarks,
            Map<Integer, Map<Integer, BigDecimal>> mgCompObtained,
            Map<Integer, Map<Integer, Integer>> mgCompPassMarks,
            Map<Integer, Boolean> mgAnyAppeared,
            List<Grade> sortedGrades,
            List<Double> mandatoryGpas,
            Map<Integer, Grade> gradesOut) {
        int failed = 0;
        for (Integer gid : mgObtained.keySet()) {
            if (!mgAnyAppeared.getOrDefault(gid, false)) { failed++; continue; }
            Map<Integer, Integer> compPass = mgCompPassMarks.getOrDefault(gid, Collections.emptyMap());
            Map<Integer, BigDecimal> compObt = mgCompObtained.getOrDefault(gid, Collections.emptyMap());
            boolean anyCompFail = compPass.entrySet().stream()
                    .anyMatch(e -> compObt.getOrDefault(e.getKey(), BigDecimal.ZERO)
                            .compareTo(BigDecimal.valueOf(e.getValue())) < 0);
            if (anyCompFail) {
                failed++;
                if (gradesOut != null) putIfNotNull(gradesOut, gid, getFailGrade(sortedGrades));
                continue;
            }
            BigDecimal combined = mgObtained.get(gid);
            int combinedMax = mgTotalMax.getOrDefault(gid, 0);
            if (combinedMax == 0) continue;
            Integer combinedPass = mgPassMarks.isEmpty() ? null : mgPassMarks.get(gid);
            Grade grade = resolveGradeByPercentage(combined, combinedMax, sortedGrades);
            if (grade != null) mandatoryGpas.add(grade.getGpaValue());
            boolean passed = isSubjectPassed(combined, combinedPass, grade);
            if (!passed) failed++;
            if (gradesOut != null) putIfNotNull(gradesOut, gid, passed ? grade : getFailGrade(sortedGrades));
        }
        return failed;
    }

    private static void putIfNotNull(Map<Integer, Grade> map, Integer key, Grade grade) {
        if (grade != null) map.put(key, grade);
    }

    /** A parent subject's papers take their components from its sub-subjects (see {@link SubSubjects}). */
    private void useSubSubjectComponents(List<ExamSession> sessions, Map<Integer, MarkingStructure> structures,
                                         Map<Integer, List<MarkingStructureComponent>> components, Map<Integer, Integer> parentOf) {
        if (parentOf.isEmpty()) return;
        Map<Integer, List<Integer>> childrenOf = SubSubjects.childrenOf(parentOf);
        for (ExamSession s : sessions) {
            List<Integer> childIds = childrenOf.get(s.getSubject().getId());
            MarkingStructure structure = structures.get(s.getId());
            if (childIds == null || structure == null) continue;
            Integer groupId = s.getGroup() != null ? s.getGroup().getId() : null;
            components.put(s.getId(), subSubjects.componentsFor(structure,
                    components.getOrDefault(s.getId(), Collections.emptyList()), childIds, groupId));
        }
    }

    /** One subject's marks in a routine; a parent's are its own where entered, else its sub-subjects' added up. */
    private List<StudentMark> loadSubjectMarks(List<Long> enrollmentIds, Integer routineId, Integer subjectId,
                                               List<Integer> childIds, Map<Integer, Integer> parentOf) {
        if (childIds.isEmpty())
            return studentMarkRepository.findAllByEnrollmentIdInAndRoutineIdAndSubjectId(enrollmentIds, routineId, subjectId);
        List<StudentMark> raw = new ArrayList<>(
                studentMarkRepository.findAllByEnrollmentIdInAndRoutineIdAndSubjectId(enrollmentIds, routineId, subjectId));
        for (Integer childId : childIds)
            raw.addAll(studentMarkRepository.findAllByEnrollmentIdInAndRoutineIdAndSubjectId(enrollmentIds, routineId, childId));
        return SubSubjects.rollUp(raw, parentOf);
    }

    private MarkingStructure resolveMarkingStructure(Integer examTypeId, Integer classId, Integer subjectId, Integer groupId) {
        List<MarkingStructure> structures = groupId != null
                ? markingStructureRepository.findAllByGroupIdAndFilters(examTypeId, classId, subjectId, groupId)
                : markingStructureRepository.findAllByFiltersAndDeletedAtIsNull(examTypeId, classId, subjectId);
        if (structures.isEmpty() && groupId != null) {
            structures = markingStructureRepository.findClassWideAndDeletedAtIsNull(examTypeId, classId, subjectId);
        }
        if (structures.isEmpty()) throw new RuntimeException(
                "No marking structure found for examType=" + examTypeId + " class=" + classId + " subject=" + subjectId);
        return structures.get(0);
    }

    private BigDecimal sumComponentMarks(List<MarkingStructureComponent> components, Map<Integer, BigDecimal> compMarks) {
        return components.stream()
                .filter(c -> compMarks.containsKey(c.getExamComponent().getId()))
                .map(c -> {
                    BigDecimal val = compMarks.get(c.getExamComponent().getId());
                    return val != null ? val : BigDecimal.ZERO;
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * A result's total: a passed student's 4th subject marks count (user decision 2026-09-30, as the progress
     * report always did); a failed student's total is the compulsory subjects only. Every total that is shown
     * or ranked goes through here (annual totals add the 4th subject's marks and maximum the same way).
     */
    private static BigDecimal withFourth(BigDecimal total, BigDecimal fourth, boolean passed) {
        return passed ? total.add(fourth) : total;
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    // ─── RANK & MERIT HELPERS ────────────────────────────────────────────────────

    private static class RankMaps {
        Map<Long, Integer> classRankMap = new HashMap<>();
        Map<Long, Integer> genderSectionRankMap = new HashMap<>();
        Map<Long, Integer> sectionRankMap = new HashMap<>();
        Map<Long, Integer> groupRankMap = new HashMap<>();
    }

    /**
     * Class, shift and section positions for a class's students (MeritRanking: passed students only, within the
     * group, GPA or total first by the class's setting). groupRankMap is the same as classRankMap, since the
     * class position is already within the group. A position that doesn't apply is simply absent (null).
     */
    private RankMaps computeRankMaps(List<Enrollment> allEnrollments, Map<Long, BigDecimal> totalMarksMap, Map<Long, Double> gpaMap,
                                     Map<Long, Boolean> passedMap, Class examClass, Integer academicYearId) {
        List<MeritRanking.Candidate> candidates = allEnrollments.stream().map(e -> new MeritRanking.Candidate(
                e.getId(),
                e.getStudentGroup() != null ? e.getStudentGroup().getId() : null,
                e.getGenderSection() != null ? e.getGenderSection().getId() : null,
                e.getSection() != null ? e.getSection().getId() : null,
                e.getClassRoll(), gpaMap.get(e.getId()), totalMarksMap.get(e.getId()),
                Boolean.TRUE.equals(passedMap.get(e.getId())))).toList();
        // Counted over the whole class, since the students here may be one group only.
        boolean severalShifts = enrollmentRepository.countGenderSectionsInClass(examClass.getId(), academicYearId) > 1;
        Map<Long, MeritRanking.Positions> positions = MeritRanking.rank(candidates, Boolean.TRUE.equals(examClass.getUseGpaForResult()), severalShifts);

        RankMaps rm = new RankMaps();
        positions.forEach((id, p) -> {
            if (p.classPosition() != null) { rm.classRankMap.put(id, p.classPosition()); rm.groupRankMap.put(id, p.classPosition()); }
            if (p.shiftPosition() != null) rm.genderSectionRankMap.put(id, p.shiftPosition());
            if (p.sectionPosition() != null) rm.sectionRankMap.put(id, p.sectionPosition());
        });
        return rm;
    }

    private boolean matchesFilter(Enrollment e, Integer shiftId, Integer genderSectionId, Long sectionId, Integer groupId, Integer startRoll, Integer endRoll) {
        if (shiftId != null && (e.getShift() == null || !e.getShift().getId().equals(shiftId))) return false;
        if (genderSectionId != null && (e.getGenderSection() == null || !e.getGenderSection().getId().equals(genderSectionId))) return false;
        if (sectionId != null && (e.getSection() == null || !e.getSection().getId().equals(sectionId))) return false;
        if (groupId != null && (e.getStudentGroup() == null || !e.getStudentGroup().getId().equals(groupId))) return false;
        if (startRoll != null && (e.getClassRoll() == null || e.getClassRoll() < startRoll)) return false;
        if (endRoll != null && (e.getClassRoll() == null || e.getClassRoll() > endRoll)) return false;
        return true;
    }

    /**
     * True if a session applies to the given student.
     *   - Compulsory session (session.group_id == null)  → applies to everyone.
     *   - Group-tagged session (session.group_id == G)   → applies only to
     *     students in group G.
     *
     * Used to suppress false "did not appear" failures when the API is called
     * without a group filter. Without this check, sessions from every group
     * are loaded into the list and the per-student loop marks a Science
     * student as failed for a Humanities subject they were never expected
     * to sit for — which drags their overall GPA to 0 and the grade to F.
     */
    private boolean sessionAppliesToStudent(ExamSession s, Enrollment enrollment) {
        Integer sessionGroupId = s.getGroup() != null ? s.getGroup().getId() : null;
        if (sessionGroupId == null) return true;
        Integer studentGroupId = enrollment.getStudentGroup() != null ? enrollment.getStudentGroup().getId() : null;
        return sessionGroupId.equals(studentGroupId);
    }

    /**
     * Subject-level counterpart for the annual / overview / stats loops that
     * iterate subjectIds rather than sessions. True if at least one session
     * for the subject applies to the student. False when every session for
     * the subject is tagged for a different group — i.e. the subject isn't
     * part of this student's curriculum.
     */
    private boolean subjectAppliesToStudent(Integer subjectId,
                                              Map<Integer, List<ExamSession>> sessionsBySubject,
                                              Enrollment enrollment) {
        List<ExamSession> sessions = sessionsBySubject.get(subjectId);
        if (sessions == null || sessions.isEmpty()) return true;
        for (ExamSession s : sessions) {
            if (sessionAppliesToStudent(s, enrollment)) return true;
        }
        return false;
    }

    // ─── DATA BUNDLE HELPERS ─────────────────────────────────────────────────────

    private static class SessionDataBundle {
        List<Enrollment> enrollments;
        Map<Integer, MarkingStructure> sessionStructureMap = new HashMap<>();
        Map<Integer, List<MarkingStructureComponent>> sessionComponentsMap = new HashMap<>();
        // enrollmentId -> subjectId -> componentId -> marks
        Map<Long, Map<Integer, Map<Integer, BigDecimal>>> markMap = new HashMap<>();
        // enrollmentId -> subjectIds where status is EXPELLED
        Map<Long, Set<Integer>> expelledSubjects = new HashMap<>();
        // enrollmentId -> subjectIds where status is ABSENT
        Map<Long, Set<Integer>> absentSubjects = new HashMap<>();
    }

    private SessionDataBundle loadSessionData(List<ExamSession> sessions, Integer classId, List<Enrollment> enrollments) {
        SessionDataBundle bundle = new SessionDataBundle();
        bundle.enrollments = enrollments;

        for (ExamSession s : sessions) {
            Integer examTypeId = s.getExamRoutine().getExamType().getId();
            Integer resolvedGroupId = s.getGroup() != null ? s.getGroup().getId() : null;
            try {
                MarkingStructure structure = resolveMarkingStructure(examTypeId, classId, s.getSubject().getId(), resolvedGroupId);
                bundle.sessionStructureMap.put(s.getId(), structure);
            } catch (RuntimeException ignored) {}
        }

        if (!bundle.sessionStructureMap.isEmpty()) {
            List<MarkingStructure> structures = new ArrayList<>(bundle.sessionStructureMap.values());
            List<MarkingStructureComponent> allComponents = markingStructureComponentRepository
                    .findAllByMarkingStructureInAndDeletedAtIsNull(structures);
            Map<Integer, List<MarkingStructureComponent>> byStructureId = allComponents.stream()
                    .collect(Collectors.groupingBy(c -> c.getMarkingStructure().getId()));
            bundle.sessionStructureMap.forEach((sessionId, structure) ->
                    bundle.sessionComponentsMap.put(sessionId, byStructureId.getOrDefault(structure.getId(), Collections.emptyList())));
        }
        Map<Integer, Integer> parentOf = subSubjects.parentOf(classId);
        useSubSubjectComponents(sessions, bundle.sessionStructureMap, bundle.sessionComponentsMap, parentOf);

        if (!enrollments.isEmpty() && !sessions.isEmpty()) {
            List<Long> enrollmentIds = enrollments.stream().map(Enrollment::getId).collect(Collectors.toList());
            Integer routineId = sessions.get(0).getExamRoutine().getId();
            List<StudentMark> allMarks = SubSubjects.rollUp(studentMarkRepository
                    .findAllByEnrollmentIdsAndRoutineId(enrollmentIds, routineId), parentOf);
            for (StudentMark m : allMarks) {
                if ("EXPELLED".equals(m.getStatus()))
                    bundle.expelledSubjects.computeIfAbsent(m.getEnrollmentId(), k -> new HashSet<>()).add(m.getSubjectId());
                else if ("ABSENT".equals(m.getStatus()))
                    bundle.absentSubjects.computeIfAbsent(m.getEnrollmentId(), k -> new HashSet<>()).add(m.getSubjectId());
                if ("ABSENT".equals(m.getStatus()) || "EXPELLED".equals(m.getStatus())) continue;
                bundle.markMap.computeIfAbsent(m.getEnrollmentId(), k -> new HashMap<>())
                        .computeIfAbsent(m.getSubjectId(), k -> new HashMap<>())
                        .put(m.getExamComponent().getId(), m.getMarksObtained());
            }
        }
        return bundle;
    }

    private static class AnnualDataBundle {
        Map<Integer, List<ExamSession>> sessionsBySubject;
        Map<Integer, MarkingStructure> sessionStructureMap = new HashMap<>();
        Map<Integer, List<MarkingStructureComponent>> sessionComponentsMap = new HashMap<>();
        // enrollmentId -> "routineId_subjectId" -> componentId -> marks
        Map<Long, Map<String, Map<Integer, BigDecimal>>> markMap = new HashMap<>();
        // enrollmentId -> subjectIds where status is EXPELLED in any routine
        Map<Long, Set<Integer>> expelledSubjects = new HashMap<>();
        // enrollmentId -> "routineId_subjectId" -> "ABSENT"/"EXPELLED"
        Map<Long, Map<String, String>> routineSubjectStatuses = new HashMap<>();
    }

    private AnnualDataBundle loadAnnualData(List<ExamSession> sessions, Integer classId, List<Enrollment> enrollments) {
        AnnualDataBundle bundle = new AnnualDataBundle();
        bundle.sessionsBySubject = sessions.stream()
                .collect(Collectors.groupingBy(s -> s.getSubject().getId()));

        for (ExamSession s : sessions) {
            Integer examTypeId = s.getExamRoutine().getExamType().getId();
            Integer resolvedGroupId = s.getGroup() != null ? s.getGroup().getId() : null;
            try {
                bundle.sessionStructureMap.put(s.getId(),
                        resolveMarkingStructure(examTypeId, classId, s.getSubject().getId(), resolvedGroupId));
            } catch (RuntimeException ignored) {}
        }

        if (!bundle.sessionStructureMap.isEmpty()) {
            List<MarkingStructure> structures = new ArrayList<>(bundle.sessionStructureMap.values());
            List<MarkingStructureComponent> allComponents = markingStructureComponentRepository
                    .findAllByMarkingStructureInAndDeletedAtIsNull(structures);
            Map<Integer, List<MarkingStructureComponent>> byStructureId = allComponents.stream()
                    .collect(Collectors.groupingBy(c -> c.getMarkingStructure().getId()));
            bundle.sessionStructureMap.forEach((sessionId, structure) ->
                    bundle.sessionComponentsMap.put(sessionId, byStructureId.getOrDefault(structure.getId(), Collections.emptyList())));
        }
        Map<Integer, Integer> parentOf = subSubjects.parentOf(classId);
        useSubSubjectComponents(sessions, bundle.sessionStructureMap, bundle.sessionComponentsMap, parentOf);

        if (!enrollments.isEmpty() && !sessions.isEmpty()) {
            List<Long> enrollmentIds = enrollments.stream().map(Enrollment::getId).collect(Collectors.toList());
            List<Integer> routineIds = sessions.stream()
                    .map(s -> s.getExamRoutine().getId())
                    .distinct()
                    .collect(Collectors.toList());
            List<StudentMark> allMarks = SubSubjects.rollUp(studentMarkRepository
                    .findAllByEnrollmentIdsAndRoutineIds(enrollmentIds, routineIds), parentOf);
            for (StudentMark m : allMarks) {
                if ("EXPELLED".equals(m.getStatus()))
                    bundle.expelledSubjects.computeIfAbsent(m.getEnrollmentId(), k -> new HashSet<>()).add(m.getSubjectId());
                if ("EXPELLED".equals(m.getStatus()) || "ABSENT".equals(m.getStatus()))
                    bundle.routineSubjectStatuses.computeIfAbsent(m.getEnrollmentId(), k -> new HashMap<>())
                            .putIfAbsent(m.getRoutineId() + "_" + m.getSubjectId(), m.getStatus());
                if ("ABSENT".equals(m.getStatus()) || "EXPELLED".equals(m.getStatus())) continue;
                String key = m.getRoutineId() + "_" + m.getSubjectId();
                bundle.markMap.computeIfAbsent(m.getEnrollmentId(), k -> new HashMap<>())
                        .computeIfAbsent(key, k -> new HashMap<>())
                        .put(m.getExamComponent().getId(), m.getMarksObtained());
            }
        }
        return bundle;
    }

    private static class AnnualSubjectData {
        boolean appeared;
        BigDecimal totalObtained;
        int totalMax;
        BigDecimal scaled;
        Grade grade;
        boolean passed;
        List<RoutineBreakdownData> routineBreakdowns = new ArrayList<>();

        static class RoutineBreakdownData {
            Integer routineId;
            BigDecimal marksObtained;
            int maxMarks;
            Grade grade;
            boolean passed;
            boolean appeared;
            String status; // null = present, "ABSENT", "EXPELLED"
        }
    }

    private AnnualSubjectData computeAnnualSubjectData(Integer subjectId, AnnualDataBundle bundle, Long enrollmentId, List<Grade> sortedGrades) {
        List<ExamSession> subjectSessions = bundle.sessionsBySubject.getOrDefault(subjectId, Collections.emptyList())
                .stream().filter(s -> bundle.sessionStructureMap.containsKey(s.getId())).collect(Collectors.toList());
        if (subjectSessions.isEmpty()) return null;

        boolean appeared = false;
        BigDecimal totalObtained = BigDecimal.ZERO;
        int totalMax = 0;
        boolean anyRoutineFailed = false;
        List<AnnualSubjectData.RoutineBreakdownData> routineBreakdowns = new ArrayList<>();

        for (ExamSession s : subjectSessions) {
            MarkingStructure structure = bundle.sessionStructureMap.get(s.getId());
            List<MarkingStructureComponent> components = bundle.sessionComponentsMap.getOrDefault(s.getId(), Collections.emptyList());
            String markKey = s.getExamRoutine().getId() + "_" + s.getSubject().getId();
            Map<Integer, BigDecimal> compMarks = bundle.markMap
                    .getOrDefault(enrollmentId, Collections.emptyMap())
                    .getOrDefault(markKey, Collections.emptyMap());

            boolean routineAppeared = !compMarks.isEmpty();
            BigDecimal routineObtained = sumComponentMarks(components, compMarks);
            int routineMax = structure.getTotalMarks();

            if (routineAppeared) appeared = true;
            totalObtained = totalObtained.add(routineObtained);
            totalMax += routineMax;

            AnnualSubjectData.RoutineBreakdownData rbd = new AnnualSubjectData.RoutineBreakdownData();
            rbd.routineId = s.getExamRoutine().getId();
            rbd.marksObtained = routineObtained;
            rbd.maxMarks = routineMax;
            rbd.appeared = routineAppeared;
            if (!routineAppeared)
                rbd.status = bundle.routineSubjectStatuses
                        .getOrDefault(enrollmentId, Collections.emptyMap()).get(markKey);

            if (routineAppeared && routineMax > 0) {
                BigDecimal routineScaled = routineObtained.multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(routineMax), 2, RoundingMode.HALF_UP);
                rbd.grade = resolveGrade(routineScaled.doubleValue(), sortedGrades);
                rbd.passed = isSubjectPassed(routineScaled, structure.getPassMarks(), rbd.grade, components, compMarks);
                if (!rbd.passed) rbd.grade = getFailGrade(sortedGrades);
                if (!rbd.passed) anyRoutineFailed = true;
            }
            routineBreakdowns.add(rbd);
        }

        AnnualSubjectData asd = new AnnualSubjectData();
        asd.appeared = appeared;
        asd.totalObtained = totalObtained;
        asd.totalMax = totalMax;
        asd.routineBreakdowns = routineBreakdowns;

        if (appeared && totalMax > 0) {
            asd.scaled = totalObtained.multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(totalMax), 2, RoundingMode.HALF_UP);
            asd.grade = resolveGrade(asd.scaled.doubleValue(), sortedGrades);
            MarkingStructure refStructure = bundle.sessionStructureMap.get(subjectSessions.get(0).getId());
            boolean aggregatePassed = !anyRoutineFailed && isSubjectPassed(asd.scaled, refStructure.getPassMarks(), asd.grade);
            asd.passed = aggregatePassed;
            if (!asd.passed) asd.grade = getFailGrade(sortedGrades);
        }
        return asd;
    }

    // ─── STATS AGGREGATOR ────────────────────────────────────────────────────────

    private static class StatsAggregator {
        int appeared = 0, passed = 0, failed = 0;
        double sum = 0;
        double highest = Double.MIN_VALUE;
        double lowest = Double.MAX_VALUE;
        Map<String, Integer> gradeDistribution = new LinkedHashMap<>();

        void add(double marks, String gradeName, boolean subjectPassed) {
            appeared++;
            sum += marks;
            if (marks > highest) highest = marks;
            if (marks < lowest) lowest = marks;
            gradeDistribution.merge(gradeName, 1, Integer::sum);
            if (subjectPassed) passed++;
            else failed++;
        }

        Double average() { return appeared > 0 ? Math.round(sum / appeared * 100.0) / 100.0 : null; }
        Double highest() { return appeared > 0 ? Math.round(highest * 100.0) / 100.0 : null; }
        Double lowest()  { return appeared > 0 ? Math.round(lowest  * 100.0) / 100.0 : null; }
    }
}
