package com.example.academic_service.region;

import java.time.ZoneId;

/**
 * The school's time zone for "now" timestamps (late fees, admissions, notices, payroll). It used to be hardcoded
 * to Asia/Dhaka; RegionService sets it at start-up and whenever the region settings are saved.
 */
public final class SchoolZone {
    private static volatile ZoneId zone = ZoneId.of("Asia/Dhaka");

    private SchoolZone() {}

    public static ZoneId get() { return zone; }

    static void set(ZoneId z) { if (z != null) zone = z; }
}
