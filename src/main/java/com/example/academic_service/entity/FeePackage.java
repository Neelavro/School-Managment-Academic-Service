package com.example.academic_service.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A fee package (user, 2026-11-23): a named set of fee categories with their prices.
 *
 * audience STUDENTS → billingType MONTHLY / YEARLY / ONE_TIME / EXAM, billed to enrolled students,
 *                     optionally only to some Student statuses (statusIds empty = all students).
 * audience OTHERS   → MONTHLY / ONE_TIME, used on the Other Income page (paid on the spot, no slip).
 *
 * Late fee: off by default. When on, it needs a category (where the money posts), an amount per DAY
 * or per MONTH, and the last date of payment (paymentDay for MONTHLY, lastPaymentDate otherwise).
 * EXAM packages always have a last date of payment.
 */
@Entity
@Table(name = "fee_packages")
@Getter
@Setter
public class FeePackage {

    /** ADMISSION = the online admission form fee (one active at a time; always ONE_TIME, no statuses, no late fee). */
    public enum Audience { STUDENTS, OTHERS, ADMISSION }

    public enum LateFeeUnit { DAY, MONTH }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "audience", nullable = false, length = 20)
    private Audience audience;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_type", nullable = false, length = 20)
    private FeeBillingType billingType;

    @Column(name = "exam_routine_id")
    private Integer examRoutineId;

    @Column(name = "late_fee_enabled", nullable = false)
    private Boolean lateFeeEnabled = false;

    @Column(name = "late_fee_category_id")
    private Long lateFeeCategoryId;

    @Column(name = "late_fee_amount", precision = 15, scale = 2)
    private BigDecimal lateFeeAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "late_fee_unit", length = 10)
    private LateFeeUnit lateFeeUnit;

    /** MONTHLY: last day of the month to pay before the late fee starts (1–28). */
    @Column(name = "payment_day")
    private Integer paymentDay;

    /** YEARLY / ONE_TIME / EXAM: last date of payment. */
    @Column(name = "last_payment_date")
    private LocalDate lastPaymentDate;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "fee_package_status", joinColumns = @JoinColumn(name = "package_id"))
    @Column(name = "student_status_id")
    private Set<Integer> statusIds = new HashSet<>();

    @OneToMany(mappedBy = "feePackage", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    private List<FeePackageLine> lines = new ArrayList<>();

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public boolean appliesToAllStatuses() {
        return statusIds == null || statusIds.isEmpty();
    }
}
