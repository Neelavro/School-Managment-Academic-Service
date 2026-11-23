package com.example.academic_service.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

@Entity
@Table(name = "other_receipt_lines")
@Getter
@Setter
public class OtherReceiptLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receipt_id", nullable = false)
    private OtherReceipt receipt;

    @Column(name = "fee_category_id", nullable = false)
    private Long feeCategoryId;

    /** Denormalised so the receipt reads the same after a rename. */
    @Column(name = "fee_category_name", nullable = false, length = 255)
    private String feeCategoryName;

    @Column(name = "income_ledger_id", nullable = false)
    private Long incomeLedgerId;

    @Column(name = "amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;
}
