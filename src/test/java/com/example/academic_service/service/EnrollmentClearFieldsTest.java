package com.example.academic_service.service;

import com.example.academic_service.dto.EnrollmentWithStudentRequestDto;
import com.example.academic_service.entity.*;
import com.example.academic_service.repository.EnrollmentRepository;
import com.example.academic_service.repository.SectionRepository;
import com.example.academic_service.service.impl.EnrollmentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** PUT /enrollments/{id}: a field that isn't sent stays; one named in clearFields is emptied. */
@ExtendWith(MockitoExtension.class)
class EnrollmentClearFieldsTest {

    @Mock EnrollmentRepository enrollmentRepository;
    @Mock SectionRepository sectionRepository;
    @Mock StudentService studentService;
    @InjectMocks EnrollmentServiceImpl service;

    private final Enrollment enrollment = new Enrollment();

    @BeforeEach
    void setUp() {
        enrollment.setId(1L);
        enrollment.setStudentSystemId("S1");
        enrollment.setSection(new Section());
        enrollment.setStudentGroup(new StudentGroup());
        enrollment.setClassRoll(20);
        when(enrollmentRepository.findById(1L)).thenReturn(Optional.of(enrollment));
        when(enrollmentRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(studentService.updateStudentBySystemId(any(), any())).thenReturn(new Student());
    }

    @Test
    void fieldsNotSentAreKept() {
        service.updateEnrollment(1L, new EnrollmentWithStudentRequestDto());
        assertNotNull(enrollment.getSection());
        assertNotNull(enrollment.getStudentGroup());
        assertEquals(20, enrollment.getClassRoll());
    }

    @Test
    void onlyTheNamedFieldIsCleared() {
        EnrollmentWithStudentRequestDto request = new EnrollmentWithStudentRequestDto();
        request.setClearFields(List.of("sectionId"));
        service.updateEnrollment(1L, request);
        assertNull(enrollment.getSection());
        assertNotNull(enrollment.getStudentGroup());
        assertEquals(20, enrollment.getClassRoll());
    }

    @Test
    void groupAndRollCanBeCleared() {
        EnrollmentWithStudentRequestDto request = new EnrollmentWithStudentRequestDto();
        request.setClearFields(List.of("studentGroupId", "classRoll"));
        service.updateEnrollment(1L, request);
        assertNotNull(enrollment.getSection());
        assertNull(enrollment.getStudentGroup());
        assertNull(enrollment.getClassRoll());
    }

    @Test
    void aNewValueWinsOverClearing() {
        Section other = new Section();
        when(sectionRepository.findById(5L)).thenReturn(Optional.of(other));
        EnrollmentWithStudentRequestDto request = new EnrollmentWithStudentRequestDto();
        request.setSectionId(5L);
        request.setClearFields(List.of("sectionId"));
        service.updateEnrollment(1L, request);
        assertSame(other, enrollment.getSection());
    }
}
