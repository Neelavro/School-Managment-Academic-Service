package com.example.academic_service.region;

import com.example.academic_service.entity.SystemSettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegionResolveTest {

    @Test
    void emptySettingsAreBangladeshAsBefore() {
        Region r = RegionService.resolve(new SystemSettings());
        assertEquals(Region.BD, r);
        assertEquals("৳", r.currencySymbol());
        assertTrue(r.showPositions());
        assertTrue(r.fourthSubject());
    }

    @Test
    void ukPresetSwitchesCurrencyLabelsAndBdOnlyFeaturesOff() {
        SystemSettings s = new SystemSettings();
        s.setCountryCode("GB");
        Region r = RegionService.resolve(s);
        assertEquals("GBP", r.currencyCode());
        assertEquals("£", r.currencySymbol());
        assertEquals("Europe/London", r.timeZone());
        assertEquals("44", r.phoneCountryCode());
        assertEquals("Average Point Score", r.gpaLabel());
        assertFalse(r.showPositions());
        assertFalse(r.fourthSubject());
        assertFalse(r.conductBoxes());
        assertEquals("Year", r.classLabel());
        assertEquals("Form", r.sectionLabel());
        assertEquals("Form Tutor", r.classTeacherLabel());
    }

    @Test
    void aSavedValueOverridesThePreset() {
        SystemSettings s = new SystemSettings();
        s.setCountryCode("GB");
        s.setShowPositions(true);
        s.setGpaLabel("Average Grade");
        s.setClassLabel(" ");
        Region r = RegionService.resolve(s);
        assertTrue(r.showPositions());
        assertEquals("Average Grade", r.gpaLabel());
        assertEquals("Year", r.classLabel(), "blank falls back to the preset");
    }
}
