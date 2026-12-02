package com.example.academic_service.region;

/**
 * Mobile number rules for the school's country (they were fixed to Bangladesh's 01XXXXXXXXX), plus the words for
 * the admission fee payment (bKash in Bangladesh, a plain payment reference elsewhere). RegionService keeps the
 * current region here, updated at start-up and whenever the region settings are saved.
 */
public final class Phones {
    private static volatile Region region = Region.BD;

    private Phones() {}

    static void setRegion(Region r) { if (r != null) region = r; }

    public static Region region() { return region; }

    /** Spaces and dashes are ignored; Bangladesh 01 + 9 digits, UK 07 + 9 digits (or +447…), else 7–15 digits. */
    public static boolean isValidMobile(String value) {
        if (value == null) return false;
        String v = value.replaceAll("[\\s-]", "");
        return switch (region.phoneCountryCode()) {
            case "880" -> v.matches("01\\d{9}");
            case "44" -> v.matches("(?:\\+44|0)7\\d{9}");
            default -> v.matches("\\+?\\d{7,15}");
        };
    }

    /** "<label> must be 11 digits starting with 01" (Bangladesh, the old text) / "… a UK mobile number …". */
    public static String mobileError(String label) {
        return switch (region.phoneCountryCode()) {
            case "880" -> label + " must be 11 digits starting with 01";
            case "44" -> label + " must be a UK mobile number, e.g. 07700 900123";
            default -> label + " must be 7 to 15 digits";
        };
    }

    /** What the applicant's payment reference is called: "bKash Transaction ID" in Bangladesh, else "Payment reference". */
    public static String paymentRefLabel() {
        return "BD".equals(region.countryCode()) ? "bKash Transaction ID" : "Payment reference";
    }

    /** What the number the applicant paid from is called. */
    public static String payerNumberLabel() {
        return "BD".equals(region.countryCode()) ? "The bKash number you paid from" : "The phone number you paid from";
    }
}
