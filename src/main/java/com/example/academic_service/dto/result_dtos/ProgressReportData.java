package com.example.academic_service.dto.result_dtos;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Getter
@Setter
public class ProgressReportData {

    private Integer examRoutineId;
    private String routineTitle;
    private String examTypeName;
    private String className;
    private String academicYearName;
    private boolean useGpaForResult;

    private List<ComponentInfo> components;
    private List<SubjectInfo> subjects;
    private List<StudentReport> students;

    /** The routine's working days and each student's present days, for the PDF only (user, 2026-11-02). */
    @JsonIgnore
    private Integer workingDays;
    @JsonIgnore
    private Map<Long, Integer> presentDays;

    @Getter
    @Setter
    public static class ComponentInfo {
        private Integer componentId;
        private String componentName;
        private Integer orderIndex;
    }

    @Getter
    @Setter
    public static class SubjectInfo {
        private Integer subjectId;
        private String subjectName;
        private boolean fourthSubject;
        private Integer totalMarks;
        private BigDecimal highestMarks;
        private Map<Integer, Integer> componentMaxMarks; // componentId -> maxMarks
        private Integer mergeGroupId;
    }

    @Getter
    @Setter
    public static class StudentReport {
        private Long enrollmentId;
        private String studentSystemId;
        private String studentName;
        private String fatherName;
        private String motherName;
        private String fatherPhone;
        private String motherPhone;
        private Integer classRoll;
        private String genderSectionName;
        private String sectionName;
        private String groupName;
        private String imageUrl;
        private List<SubjectResult> subjectResults;
        private BigDecimal totalMarks;
        private Double overallGpa;
        private Double gpaWithout4th;
        private boolean passed;
        private int failedSubjectCount;
        private Integer classRank;
        private Integer genderSectionRank;
        private Integer sectionRank;
        private Integer groupRank;
        /**
         * No marks in any paper of this exam: "EXPELLED" if a paper is marked expelled, else "ABSENT" (no marks or
         * marked absent); null when the student has marks. The transcript's exam row prints it.
         */
        private String wholeExamStatus;
    }

    @Getter
    @Setter
    public static class SubjectResult {
        private Integer subjectId;
        private Map<Integer, BigDecimal> componentMarks; // componentId -> marks obtained
        private BigDecimal totalMarks;
        private String gradeName;
        private Double gpaValue;
        private boolean passed;
        private boolean appeared;
        private String status; // null = present, "ABSENT", "EXPELLED"
        private boolean fourthSubject;
    }
}
