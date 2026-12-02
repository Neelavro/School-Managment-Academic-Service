package com.example.academic_service.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PhonesTest {

    @AfterEach
    void reset() { Phones.setRegion(Region.BD); }

    @Test
    void bangladeshKeepsTheOldRule() {
        Phones.setRegion(Region.BD);
        assertTrue(Phones.isValidMobile("01712345678"));
        assertFalse(Phones.isValidMobile("07700900123"));
        assertEquals("Father's mobile must be 11 digits starting with 01", Phones.mobileError("Father's mobile"));
        assertEquals("bKash Transaction ID", Phones.paymentRefLabel());
    }

    @Test
    void ukTakesUkMobiles() {
        Phones.setRegion(Region.GB);
        assertTrue(Phones.isValidMobile("07700900123"));
        assertTrue(Phones.isValidMobile("07700 900-123"));
        assertTrue(Phones.isValidMobile("+447700900123"));
        assertFalse(Phones.isValidMobile("01712345678"));
        assertFalse(Phones.isValidMobile("0770090012"));
        assertEquals("Payment reference", Phones.paymentRefLabel());
    }
}
