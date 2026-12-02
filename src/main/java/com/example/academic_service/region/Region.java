package com.example.academic_service.region;

/**
 * How the school's country works, every value resolved (the settings row first, then the country preset).
 * Sent to the panel as-is by GET /api/system-settings/region and GET /api/public/region.
 */
public record Region(
        String countryCode,
        String currencyCode,
        String currencySymbol,
        String numberLocale,
        String phoneCountryCode,
        String timeZone,
        String gpaLabel,
        boolean showPositions,
        boolean fourthSubject,
        boolean conductBoxes,
        String classLabel,
        String sectionLabel,
        String classTeacherLabel) {

    /** Bangladesh: exactly what the system did before region settings existed. */
    public static final Region BD = new Region("BD", "BDT", "৳", "en-IN", "880", "Asia/Dhaka",
            "GPA", true, true, true, "Class", "Section", "Class Teacher");

    /** United Kingdom (England): no positions or merit list, no 4th subject, year groups and forms. */
    public static final Region GB = new Region("GB", "GBP", "£", "en-GB", "44", "Europe/London",
            "Average Point Score", false, false, false, "Year", "Form", "Form Tutor");

    /** The preset for a country code; anything unknown (or null) is Bangladesh. */
    public static Region preset(String countryCode) {
        return "GB".equalsIgnoreCase(countryCode) ? GB : BD;
    }
}
