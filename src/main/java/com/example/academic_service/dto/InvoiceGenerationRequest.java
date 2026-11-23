package com.example.academic_service.dto;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.List;

/**
 * Bill students from fee packages (2026-11-23).
 *
 *   MONTHLY  billingPeriod (any day of the month) — every active monthly student package, one slip per student.
 *   YEARLY   every active yearly student package, one slip per student per academic year.
 *   ONE_TIME packageId — that package; a student is billed it once ever.
 *   EXAM     packageId — every active exam package of that package's routine, one slip per student.
 *
 * billingType omitted = MONTHLY (what the old Generate dialog sent).
 */
@Getter
@Setter
public class InvoiceGenerationRequest {
    private String billingType;

    /** MONTHLY: any date within the target month — normalised to the 1st. */
    private LocalDate billingPeriod;

    /** ONE_TIME / EXAM: the package to bill. */
    private Long packageId;

    /** Ignored: always the current academic year. Kept so old callers don't fail. */
    private Integer academicYearId;

    /** Optional class ids filter. Null/empty = all classes. */
    private List<Integer> classIds;
}
