package com.example.academic_service.repository;

import com.example.academic_service.entity.Invoice;
import com.example.academic_service.entity.InvoiceStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    long countByEnrollmentId(Long enrollmentId);


    Optional<Invoice> findByInvoiceNumber(String invoiceNumber);

    /** Unpaid monthly fees past their due date that don't carry a late fee yet. */
    @Query("""
        SELECT i.id FROM Invoice i
        WHERE i.lateFeeAmount IS NULL
          AND i.lateFeeUnit IS NULL
          AND i.dueDate < :today
          AND i.paidAmount < i.totalAmount
          AND i.status IN (com.example.academic_service.entity.InvoiceStatus.PENDING,
                           com.example.academic_service.entity.InvoiceStatus.PARTIAL,
                           com.example.academic_service.entity.InvoiceStatus.OVERDUE)
    """)
    List<Long> findLateFeeCandidates(@Param("today") LocalDate today);

    Optional<Invoice> findByEnrollmentIdAndBillingPeriod(Long enrollmentId, LocalDate billingPeriod);

    List<Invoice> findByEnrollmentIdAndBillingPeriodIn(Long enrollmentId, List<LocalDate> periods);

    /**
     * Used by invoice generation to skip enrollments that already have an ACTIVE
     * invoice for the given period. Cancelled invoices are intentionally NOT counted,
     * so regenerating after cancellation works.
     */
    @Query("""
        SELECT i.enrollmentId FROM Invoice i
        WHERE i.billingPeriod = :period
          AND i.billingType = com.example.academic_service.entity.FeeBillingType.MONTHLY
          AND i.enrollmentId IN :enrollmentIds
          AND i.status <> com.example.academic_service.entity.InvoiceStatus.CANCELLED
    """)
    List<Long> findEnrollmentsAlreadyInvoiced(
            @Param("period") LocalDate period,
            @Param("enrollmentIds") List<Long> enrollmentIds);

    /**
     * Invoice search with student-level filters resolved through an enrollment
     * subquery (Invoice carries enrollmentId only, no FK relationship to
     * Enrollment, so we filter the enrollmentId set directly).
     *
     * All filter parameters are nullable — pass null to skip a filter.
     * studentSearch matches case-insensitively against student_system_id OR
     * the student's English name.
     */
    @Query("""
        SELECT i FROM Invoice i
        WHERE (:enrollmentId IS NULL OR i.enrollmentId = :enrollmentId)
          AND (:period IS NULL OR i.billingPeriod = :period)
          AND (:status IS NULL OR i.status = :status)
          AND (:invoiceNumber IS NULL
               OR LOWER(i.invoiceNumber) LIKE LOWER(CONCAT('%', :invoiceNumber, '%')))
          AND (
               (:classId IS NULL AND :academicYearId IS NULL
                AND :shiftId IS NULL AND :genderSectionId IS NULL
                AND :studentSearch IS NULL)
            OR i.enrollmentId IN (
                  SELECT e.id FROM Enrollment e
                  WHERE (:classId IS NULL OR e.studentClass.id = :classId)
                    AND (:academicYearId IS NULL OR e.academicYear.id = :academicYearId)
                    AND (:shiftId IS NULL OR e.shift.id = :shiftId)
                    AND (:genderSectionId IS NULL OR e.genderSection.id = :genderSectionId)
                    AND (
                          :studentSearch IS NULL
                       OR LOWER(e.studentSystemId) LIKE LOWER(CONCAT('%', :studentSearch, '%'))
                       OR (e.student IS NOT NULL AND LOWER(e.student.nameEnglish) LIKE LOWER(CONCAT('%', :studentSearch, '%')))
                       OR (e.student IS NOT NULL AND LOWER(e.student.nameBangla)  LIKE LOWER(CONCAT('%', :studentSearch, '%')))
                       )
              )
          )
        ORDER BY i.billingPeriod DESC, i.id DESC
    """)
    Page<Invoice> search(
            @Param("enrollmentId") Long enrollmentId,
            @Param("period") LocalDate period,
            @Param("status") InvoiceStatus status,
            @Param("classId") Integer classId,
            @Param("academicYearId") Integer academicYearId,
            @Param("shiftId") Integer shiftId,
            @Param("genderSectionId") Integer genderSectionId,
            @Param("studentSearch") String studentSearch,
            @Param("invoiceNumber") String invoiceNumber,
            Pageable pageable);

    @Query("""
        SELECT i.invoiceNumber FROM Invoice i
        WHERE i.invoiceNumber LIKE CONCAT(:prefix, '%')
        ORDER BY i.id DESC
    """)
    List<String> findRecentNumbersByPrefix(@Param("prefix") String prefix, Pageable pageable);

    /**
     * Fee Collection: students (enrollments) with something still to pay, a page at a time.
     * Same student filters as search(); oldest enrollment first.
     */
    @Query(value = """
        SELECT i.enrollmentId FROM Invoice i
        WHERE i.status IN (com.example.academic_service.entity.InvoiceStatus.PENDING,
                           com.example.academic_service.entity.InvoiceStatus.PARTIAL,
                           com.example.academic_service.entity.InvoiceStatus.OVERDUE)
          AND i.paidAmount < i.totalAmount
          AND (
               (:classId IS NULL AND :academicYearId IS NULL
                AND :shiftId IS NULL AND :genderSectionId IS NULL
                AND :studentSearch IS NULL)
            OR i.enrollmentId IN (
                  SELECT e.id FROM Enrollment e
                  WHERE (:classId IS NULL OR e.studentClass.id = :classId)
                    AND (:academicYearId IS NULL OR e.academicYear.id = :academicYearId)
                    AND (:shiftId IS NULL OR e.shift.id = :shiftId)
                    AND (:genderSectionId IS NULL OR e.genderSection.id = :genderSectionId)
                    AND (
                          :studentSearch IS NULL
                       OR LOWER(e.studentSystemId) LIKE LOWER(CONCAT('%', :studentSearch, '%'))
                       OR (e.student IS NOT NULL AND LOWER(e.student.nameEnglish) LIKE LOWER(CONCAT('%', :studentSearch, '%')))
                       OR (e.student IS NOT NULL AND LOWER(e.student.nameBangla)  LIKE LOWER(CONCAT('%', :studentSearch, '%')))
                       )
              )
          )
        GROUP BY i.enrollmentId
        ORDER BY i.enrollmentId
    """, countQuery = """
        SELECT COUNT(DISTINCT i.enrollmentId) FROM Invoice i
        WHERE i.status IN (com.example.academic_service.entity.InvoiceStatus.PENDING,
                           com.example.academic_service.entity.InvoiceStatus.PARTIAL,
                           com.example.academic_service.entity.InvoiceStatus.OVERDUE)
          AND i.paidAmount < i.totalAmount
          AND (
               (:classId IS NULL AND :academicYearId IS NULL
                AND :shiftId IS NULL AND :genderSectionId IS NULL
                AND :studentSearch IS NULL)
            OR i.enrollmentId IN (
                  SELECT e.id FROM Enrollment e
                  WHERE (:classId IS NULL OR e.studentClass.id = :classId)
                    AND (:academicYearId IS NULL OR e.academicYear.id = :academicYearId)
                    AND (:shiftId IS NULL OR e.shift.id = :shiftId)
                    AND (:genderSectionId IS NULL OR e.genderSection.id = :genderSectionId)
                    AND (
                          :studentSearch IS NULL
                       OR LOWER(e.studentSystemId) LIKE LOWER(CONCAT('%', :studentSearch, '%'))
                       OR (e.student IS NOT NULL AND LOWER(e.student.nameEnglish) LIKE LOWER(CONCAT('%', :studentSearch, '%')))
                       OR (e.student IS NOT NULL AND LOWER(e.student.nameBangla)  LIKE LOWER(CONCAT('%', :studentSearch, '%')))
                       )
              )
          )
    """)
    Page<Long> findEnrollmentsWithDues(
            @Param("classId") Integer classId,
            @Param("academicYearId") Integer academicYearId,
            @Param("shiftId") Integer shiftId,
            @Param("genderSectionId") Integer genderSectionId,
            @Param("studentSearch") String studentSearch,
            Pageable pageable);

    List<Invoice> findByEnrollmentIdInAndStatusIn(java.util.Collection<Long> enrollmentIds,
                                                  java.util.Collection<com.example.academic_service.entity.InvoiceStatus> statuses);

    // ── Fee packages (2026-11-23) ─────────────────────────────────────────

    /** Package slips past their due date, not fully paid, with a late fee rule. */
    @Query("""
        SELECT i.id FROM Invoice i
        WHERE i.lateFeeRate IS NOT NULL
          AND i.lateFeeUnit IN ('DAY', 'MONTH')
          AND i.dueDate < :today
          AND i.paidAmount < i.totalAmount
          AND i.status IN (com.example.academic_service.entity.InvoiceStatus.PENDING,
                           com.example.academic_service.entity.InvoiceStatus.PARTIAL,
                           com.example.academic_service.entity.InvoiceStatus.OVERDUE)
    """)
    List<Long> findPackageLateFeeCandidates(@Param("today") LocalDate today);

    /** Enrollments that already have a (not cancelled) slip of this type for this academic year. */
    @Query("""
        SELECT i.enrollmentId FROM Invoice i
        WHERE i.billingType = :type
          AND i.academicYearId = :academicYearId
          AND i.enrollmentId IN :enrollmentIds
          AND i.status <> com.example.academic_service.entity.InvoiceStatus.CANCELLED
    """)
    List<Long> findEnrollmentsBilledForYear(@Param("type") com.example.academic_service.entity.FeeBillingType type,
                                            @Param("academicYearId") Integer academicYearId,
                                            @Param("enrollmentIds") List<Long> enrollmentIds);

    /** Enrollments that already have a (not cancelled) exam fee slip for this routine. */
    @Query("""
        SELECT i.enrollmentId FROM Invoice i
        WHERE i.billingType = com.example.academic_service.entity.FeeBillingType.EXAM
          AND i.examRoutineId = :routineId
          AND i.enrollmentId IN :enrollmentIds
          AND i.status <> com.example.academic_service.entity.InvoiceStatus.CANCELLED
    """)
    List<Long> findEnrollmentsBilledForExam(@Param("routineId") Integer routineId,
                                            @Param("enrollmentIds") List<Long> enrollmentIds);

    /** Students (not enrollments: a one-time fee is charged once ever) already billed this one-time package. */
    @Query("""
        SELECT DISTINCT e.student.id FROM Invoice i, Enrollment e
        WHERE e.id = i.enrollmentId
          AND i.billingType = com.example.academic_service.entity.FeeBillingType.ONE_TIME
          AND i.packageId = :packageId
          AND i.status <> com.example.academic_service.entity.InvoiceStatus.CANCELLED
    """)
    List<Long> findStudentsBilledOneTime(@Param("packageId") Long packageId);

    /** Student ids with an exam fee for this routine still unpaid — their admit card is held back. */
    @Query("""
        SELECT DISTINCT e.studentSystemId FROM Invoice i, Enrollment e
        WHERE e.id = i.enrollmentId
          AND i.billingType = com.example.academic_service.entity.FeeBillingType.EXAM
          AND i.examRoutineId = :routineId
          AND i.paidAmount < i.totalAmount
          AND i.status IN (com.example.academic_service.entity.InvoiceStatus.PENDING,
                           com.example.academic_service.entity.InvoiceStatus.PARTIAL,
                           com.example.academic_service.entity.InvoiceStatus.OVERDUE)
    """)
    List<String> findStudentsWithUnpaidExamFee(@Param("routineId") Integer routineId);

    @Query("SELECT COUNT(i) FROM Invoice i WHERE i.packageId = :packageId")
    long countByPackage(@Param("packageId") Long packageId);
}
