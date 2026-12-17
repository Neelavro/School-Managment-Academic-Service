package com.example.academic_service.region;

import java.util.regex.Pattern;

/**
 * The words printed on cards and reports in the school's country. Bangladesh gets exactly the text used before;
 * the panel's own wording lives in sms-web lib/say.ts and must match this. Follows {@link Phones#region()}.
 */
public final class Words {
    /** Shift / gender-section names that only mean "everyone"; they say nothing outside Bangladesh. */
    private static final Pattern EVERYONE = Pattern.compile(
            "(?i)(mixed|co-?ed(ucational)?|all|everyone|whole school|school day|day|full day|main|default)");

    private Words() {}

    public static boolean isBd() { return "BD".equals(Phones.region().countryCode()); }

    private static String pick(String bd, String other) { return isBd() ? bd : other; }

    public static String roll() { return pick("Roll", "Register no."); }
    public static String rollNo() { return pick("Roll No.", "Register No."); }
    public static String principal() { return pick("Principal", "Headteacher"); }
    public static String group() { return pick("Group", "Pathway"); }
    public static String admitCard() { return pick("ADMIT CARD", "EXAM ENTRY CARD"); }
    public static String seatPlan() { return pick("Exam Seat Plan", "Exam Seating Plan"); }
    public static String grandFinal() { return pick("GRAND FINAL", "END OF YEAR"); }
    public static String poweredBy() { return pick("Technonix", "Edunix"); }
    /** ID card row holding the academic year ("Year" is the year group in the UK). */
    public static String academicYear() { return pick("Year", "Session"); }

    /** A shift or gender-section name for a label; null when it is blank or (outside Bangladesh) means "everyone". */
    public static String groupTag(String name) {
        if (name == null || name.isBlank()) return null;
        return !isBd() && EVERYONE.matcher(name.trim()).matches() ? null : name;
    }

    /** "Boys - A"; outside Bangladesh "Mixed - 7A" prints as "7A". Empty when there is nothing to say. */
    public static String section(String genderSection, String section) {
        String g = groupTag(genderSection);
        String s = section == null || section.isBlank() ? null : section;
        if (g == null) return s == null ? "" : s;
        return s == null ? g : g + " - " + s;
    }
}
