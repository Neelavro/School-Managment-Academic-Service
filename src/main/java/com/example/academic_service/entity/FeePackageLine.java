package com.example.academic_service.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/**
 * One fee category in a package. allClassesAmount set = every class pays that; otherwise classPrices
 * holds what each class pays (a class not listed isn't charged this line).
 */
@Entity
@Table(name = "fee_package_lines")
@Getter
@Setter
public class FeePackageLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "package_id", nullable = false)
    private FeePackage feePackage;

    @Column(name = "fee_category_id", nullable = false)
    private Long feeCategoryId;

    @Column(name = "all_classes_amount", precision = 15, scale = 2)
    private BigDecimal allClassesAmount;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "fee_package_line_prices", joinColumns = @JoinColumn(name = "line_id"))
    @MapKeyColumn(name = "class_id")
    @Column(name = "amount", precision = 15, scale = 2, nullable = false)
    private Map<Integer, BigDecimal> classPrices = new HashMap<>();

    /** What a class pays for this line; null = not charged. */
    public BigDecimal amountFor(Integer classId) {
        if (allClassesAmount != null) return allClassesAmount;
        return classId == null ? null : classPrices.get(classId);
    }

    /** True when this line can charge the given class. */
    public boolean covers(Integer classId) {
        BigDecimal a = amountFor(classId);
        return a != null && a.signum() > 0;
    }
}
