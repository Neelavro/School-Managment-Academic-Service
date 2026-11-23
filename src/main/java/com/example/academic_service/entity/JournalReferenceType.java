package com.example.academic_service.entity;

/**
 * What kind of business event produced this journal entry.
 * Used for filtering, traceability, and reversal handling.
 */
public enum JournalReferenceType {
    INVOICE,            // Accrual from invoice generation
    PAYMENT_ONLINE,     // SSLCommerz or similar gateway
    PAYMENT_BANK,       // Bank deposit
    PAYMENT_CASH,       // In-person cash collection
    RECEIPT_VOUCHER,    // Manual receipt voucher
    PAYMENT_VOUCHER,    // Manual payment voucher
    CONTRA,             // Cash ↔ Bank transfer voucher
    MANUAL,             // Generic journal voucher
    ADJUSTMENT,         // Reversing entry posted to correct a prior entry
    PAYROLL,            // Payroll finalised: Dr salary/bonus expense / Cr Salary Payable
    PAYROLL_PAYMENT,    // Payslips paid: Dr Salary Payable / Cr Cash or Bank
    OTHER_RECEIPT       // Money from someone who isn't a student: Dr Cash / Cr fee income
}
