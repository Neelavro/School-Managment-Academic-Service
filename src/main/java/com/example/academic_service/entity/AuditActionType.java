package com.example.academic_service.entity;

public enum AuditActionType {
    CREATE,
    UPDATE,
    DELETE,
    /** Opened personal data (AccessLogInterceptor). */
    VIEW,
    /** Downloaded a file made from personal data. */
    EXPORT,
    LOGIN,
    LOGIN_FAILED
}
