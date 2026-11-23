package com.example.academic_service.repository;

import com.example.academic_service.entity.OtherReceipt;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface OtherReceiptRepository extends JpaRepository<OtherReceipt, Long> {

    @Query("""
        SELECT r FROM OtherReceipt r
        WHERE (:from IS NULL OR r.receiptDate >= :from)
          AND (:to IS NULL OR r.receiptDate <= :to)
          AND (:search IS NULL
               OR LOWER(r.payerName) LIKE LOWER(CONCAT('%', :search, '%'))
               OR LOWER(r.receiptNumber) LIKE LOWER(CONCAT('%', :search, '%')))
        ORDER BY r.receiptDate DESC, r.id DESC
    """)
    Page<OtherReceipt> search(@Param("from") LocalDate from, @Param("to") LocalDate to,
                              @Param("search") String search, Pageable pageable);

    @Query("SELECT r.receiptNumber FROM OtherReceipt r WHERE r.receiptNumber LIKE CONCAT(:prefix, '%') ORDER BY r.id DESC")
    List<String> findRecentNumbers(@Param("prefix") String prefix, Pageable pageable);
}
