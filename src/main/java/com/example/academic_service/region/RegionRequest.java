package com.example.academic_service.region;

/**
 * PUT /api/system-settings/region body. countryCode picks the preset; any other field left null or blank
 * follows the preset, a value overrides it.
 */
public record RegionRequest(
        String countryCode,
        String currencyCode,
        String currencySymbol,
        String numberLocale,
        String phoneCountryCode,
        String timeZone,
        String gpaLabel,
        Boolean showPositions,
        Boolean fourthSubject,
        Boolean conductBoxes,
        String classLabel,
        String sectionLabel,
        String classTeacherLabel) {}
