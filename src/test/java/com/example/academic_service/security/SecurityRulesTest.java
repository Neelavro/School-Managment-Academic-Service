package com.example.academic_service.security;

import com.example.academic_service.entity.AuditActionType;
import com.example.academic_service.entity.Submodule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class SecurityRulesTest {

    @AfterEach
    void noKey() {
        FieldCipher.configure(null);
    }

    @Test
    void weakPasswordsAreRefused() {
        for (String p : new String[]{null, "", "123456", "short1a", "abcdefghijkl", "123456789012", "Password123", "Admin@20262026", "my07700900525x"})
            assertNotNull(PasswordPolicy.problem(p, "07700900525"), String.valueOf(p));
        assertNull(PasswordPolicy.problem("blue kettle 42", "07700900525"));
        assertNull(PasswordPolicy.problem("Riverbank77", (String) null));
    }

    @Test
    void encryptsAndReadsBack() {
        FieldCipher.configure(Base64.getEncoder().encodeToString(new byte[32]));
        String stored = FieldCipher.encrypt("12345678");
        assertTrue(stored.startsWith(FieldCipher.PREFIX));
        assertFalse(stored.contains("12345678"));
        assertNotEquals(stored, FieldCipher.encrypt("12345678"));
        assertEquals("12345678", FieldCipher.decrypt(stored));
        assertEquals("old plain value", FieldCipher.decrypt("old plain value"));
        assertTrue(FieldCipher.encrypt("x".repeat(50)).length() <= 255);
    }

    @Test
    void wrongKeyFailsInsteadOfReturningRubbish() {
        FieldCipher.configure(Base64.getEncoder().encodeToString(new byte[32]));
        String stored = FieldCipher.encrypt("12345678");
        byte[] other = new byte[32];
        other[0] = 1;
        FieldCipher.configure(Base64.getEncoder().encodeToString(other));
        assertThrows(IllegalStateException.class, () -> FieldCipher.decrypt(stored));
    }

    @Test
    void withoutAKeyNothingChanges() {
        assertEquals("12345678", FieldCipher.encrypt("12345678"));
    }

    @Test
    void accessLogKnowsPersonalDataAndDownloads() {
        assertEquals(Submodule.HR_STAFF, AccessLogInterceptor.submoduleFor("/api/staff/12"));
        assertNull(AccessLogInterceptor.submoduleFor("/api/staff-duty-roles"));
        assertNull(AccessLogInterceptor.submoduleFor("/api/subjects"));
        assertEquals(AuditActionType.VIEW, AccessLogInterceptor.action("GET", "application/json"));
        assertEquals(AuditActionType.EXPORT, AccessLogInterceptor.action("POST", "application/pdf"));
        assertEquals(AuditActionType.UPDATE, AccessLogInterceptor.action("PATCH", null));
        assertEquals("12", AccessLogInterceptor.lastId("/api/staff/12/contacts"));
    }
}
