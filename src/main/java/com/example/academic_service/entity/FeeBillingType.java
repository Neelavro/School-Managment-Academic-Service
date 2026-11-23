package com.example.academic_service.entity;

/**
 * What a fee package (and the slip it produces) is for.
 * EXTRA is only used on slips: a single charge added to one student by hand (a fine, a one-off charge).
 */
public enum FeeBillingType {
    MONTHLY,
    YEARLY,
    ONE_TIME,
    EXAM,
    EXTRA
}
