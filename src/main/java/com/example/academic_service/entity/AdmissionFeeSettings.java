package com.example.academic_service.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** One row (id 1): how applicants pay the online admission form fee (bKash for now). 2026-11-23. */
@Entity
@Table(name = "admission_fee_settings")
@Getter
@Setter
public class AdmissionFeeSettings {

    @Id
    private Integer id = 1;

    @Column(name = "bkash_number", length = 30)
    private String bkashNumber;

    /** File name of the QR image in the images folder (served by /public/admission/payment-qr). */
    @Column(name = "qr_file", length = 255)
    private String qrFile;

    /** Asset account the form fees go into (e.g. a bKash ledger); null = the Accounting Settings cash account. */
    @Column(name = "account_id")
    private Long accountId;

    @Column(name = "instructions", length = 1000)
    private String instructions;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
