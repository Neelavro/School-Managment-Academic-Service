package com.example.academic_service.repository;

import com.example.academic_service.entity.FeeBillingType;
import com.example.academic_service.entity.FeePackage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface FeePackageRepository extends JpaRepository<FeePackage, Long> {

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);

    List<FeePackage> findByAudienceAndBillingTypeAndIsActiveTrue(FeePackage.Audience audience, FeeBillingType billingType);

    List<FeePackage> findByBillingTypeAndExamRoutineIdAndIsActiveTrue(FeeBillingType billingType, Integer examRoutineId);

    /** Packages that use a category on a line or as their late fee (a used category can't be deleted). */
    @Query("""
        SELECT COUNT(DISTINCT p) FROM FeePackage p LEFT JOIN p.lines l
        WHERE l.feeCategoryId = :categoryId OR p.lateFeeCategoryId = :categoryId
    """)
    long countUsingCategory(@Param("categoryId") Long categoryId);
}
