package com.example.academic_service.service;

import com.example.academic_service.dto.TransferRequestDto;
import com.example.academic_service.entity.AcademicYear;
import com.example.academic_service.entity.Class;
import com.example.academic_service.entity.Enrollment;
import com.example.academic_service.entity.GenderSection;
import com.example.academic_service.entity.Student;
import com.example.academic_service.repository.*;
import com.example.academic_service.service.impl.EnrollmentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** POST /enrollments/transfer: new enrollments always; the old one is archived only for a move within the same year. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EnrollmentTransferTest {

    @Mock EnrollmentRepository enrollmentRepository;
    @Mock AcademicYearRepository academicYearRepository;
    @Mock ClassRepository classRepository;
    @Mock GenderSectionRepository genderSectionRepository;
    @Mock StudentRepository studentRepository;
    @InjectMocks EnrollmentServiceImpl service;

    private final AcademicYear y2026 = year(1, "2026");
    private final AcademicYear y2027 = year(2, "2027");
    private final Enrollment old = enrollment(10L, y2026);

    private static AcademicYear year(int id, String name) {
        AcademicYear y = new AcademicYear();
        y.setId(id);
        y.setYearName(name);
        return y;
    }

    private static Enrollment enrollment(Long id, AcademicYear year) {
        Enrollment e = new Enrollment();
        e.setId(id);
        e.setStudentSystemId("S1");
        e.setAcademicYear(year);
        e.setClassRoll(7);
        e.setIsActive(true);
        return e;
    }

    @BeforeEach
    void setUp() {
        when(academicYearRepository.findById(1)).thenReturn(Optional.of(y2026));
        when(academicYearRepository.findById(2)).thenReturn(Optional.of(y2027));
        when(classRepository.findById(3)).thenReturn(Optional.of(new Class()));
        when(genderSectionRepository.findById(1)).thenReturn(Optional.of(new GenderSection()));
        when(studentRepository.findByStudentSystemId("S1")).thenReturn(Optional.of(new Student()));
        when(enrollmentRepository.findById(10L)).thenReturn(Optional.of(old));
        when(enrollmentRepository.findByStudentSystemIdAndIsActive("S1", true)).thenReturn(List.of(old));
        when(enrollmentRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static TransferRequestDto to(Integer yearId) {
        TransferRequestDto r = new TransferRequestDto();
        r.setEnrollmentIds(List.of(10L));
        r.setToAcademicYearId(yearId);
        r.setToClassId(3);
        r.setToGenderSectionId(1);
        return r;
    }

    @Test
    void anotherYearKeepsTheOldEnrollmentActive() {
        service.transferEnrollments(to(2));
        ArgumentCaptor<Enrollment> saved = ArgumentCaptor.forClass(Enrollment.class);
        verify(enrollmentRepository, times(1)).save(saved.capture());
        assertNotSame(old, saved.getValue());
        assertSame(y2027, saved.getValue().getAcademicYear());
        assertEquals(7, saved.getValue().getClassRoll());
        assertTrue(saved.getValue().getIsActive());
        assertTrue(old.getIsActive());
        assertSame(y2026, old.getAcademicYear());
    }

    @Test
    void sameYearIsAMoveAndArchivesTheOldEnrollment() {
        service.transferEnrollments(to(1));
        assertFalse(old.getIsActive());
        verify(enrollmentRepository, times(2)).save(any());
    }

    @Test
    void aStudentAlreadyInTheDestinationYearIsRefusedAndNothingIsSaved() {
        when(enrollmentRepository.findByStudentSystemIdAndIsActive("S1", true)).thenReturn(List.of(old, enrollment(11L, y2027)));
        String message = assertThrows(RuntimeException.class, () -> service.transferEnrollments(to(2))).getMessage();
        assertTrue(message.contains("2027") && message.contains("S1"), message);
        verify(enrollmentRepository, never()).save(any());
    }

    @Test
    void theYearIsRequired() {
        assertThrows(RuntimeException.class, () -> service.transferEnrollments(to(null)));
        verify(enrollmentRepository, never()).save(any());
    }
}
