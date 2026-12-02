package com.example.academic_service.region;

import com.example.academic_service.entity.SystemSettings;
import com.example.academic_service.repository.SystemSettingsRepository;
import com.example.academic_service.service.SystemSettingsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Currency;

/** Resolves the school's region (settings over the country preset) and saves changes to it. */
@Service
@RequiredArgsConstructor
@Slf4j
public class RegionService {

    private final SystemSettingsService settingsService;
    private final SystemSettingsRepository settingsRepository;

    public Region current() {
        return resolve(settingsService.getSettings());
    }

    public static Region resolve(SystemSettings s) {
        Region p = Region.preset(s.getCountryCode());
        return new Region(
                p.countryCode(),
                or(s.getCurrencyCode(), p.currencyCode()),
                or(s.getCurrencySymbol(), p.currencySymbol()),
                or(s.getNumberLocale(), p.numberLocale()),
                or(s.getPhoneCountryCode(), p.phoneCountryCode()),
                or(s.getTimeZone(), p.timeZone()),
                or(s.getGpaLabel(), p.gpaLabel()),
                s.getShowPositions() != null ? s.getShowPositions() : p.showPositions(),
                s.getFourthSubject() != null ? s.getFourthSubject() : p.fourthSubject(),
                s.getConductBoxes() != null ? s.getConductBoxes() : p.conductBoxes(),
                or(s.getClassLabel(), p.classLabel()),
                or(s.getSectionLabel(), p.sectionLabel()),
                or(s.getClassTeacherLabel(), p.classTeacherLabel()));
    }

    @Transactional
    public Region update(RegionRequest r) {
        String country = blank(r.countryCode());
        if (country != null && !country.equalsIgnoreCase("BD") && !country.equalsIgnoreCase("GB"))
            throw new IllegalArgumentException("Country must be BD or GB");
        if (blank(r.currencyCode()) != null && !validCurrency(r.currencyCode()))
            throw new IllegalArgumentException("Unknown currency code: " + r.currencyCode());
        if (blank(r.timeZone()) != null) {
            try { ZoneId.of(r.timeZone().trim()); }
            catch (DateTimeException e) { throw new IllegalArgumentException("Unknown time zone: " + r.timeZone()); }
        }
        if (blank(r.phoneCountryCode()) != null && !r.phoneCountryCode().trim().matches("\\d{1,4}"))
            throw new IllegalArgumentException("Phone country code is 1 to 4 digits, without +");

        SystemSettings s = settingsService.getSettings();
        s.setCountryCode(country == null ? null : country.toUpperCase());
        s.setCurrencyCode(upper(blank(r.currencyCode())));
        s.setCurrencySymbol(blank(r.currencySymbol()));
        s.setNumberLocale(blank(r.numberLocale()));
        s.setPhoneCountryCode(blank(r.phoneCountryCode()));
        s.setTimeZone(blank(r.timeZone()));
        s.setGpaLabel(blank(r.gpaLabel()));
        s.setShowPositions(r.showPositions());
        s.setFourthSubject(r.fourthSubject());
        s.setConductBoxes(r.conductBoxes());
        s.setClassLabel(blank(r.classLabel()));
        s.setSectionLabel(blank(r.sectionLabel()));
        s.setClassTeacherLabel(blank(r.classTeacherLabel()));
        settingsRepository.save(s);
        Region region = resolve(s);
        applyZone(region);
        return region;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void loadZoneAtStartup() {
        try { applyZone(current()); }
        catch (Exception e) { log.warn("Region: could not read settings at start-up, keeping {}", SchoolZone.get(), e); }
    }

    private static void applyZone(Region r) {
        Phones.setRegion(r);
        try { SchoolZone.set(ZoneId.of(r.timeZone())); }
        catch (DateTimeException e) { log.warn("Region: bad time zone {}", r.timeZone()); }
    }

    private static boolean validCurrency(String code) {
        try { Currency.getInstance(code.trim().toUpperCase()); return true; }
        catch (IllegalArgumentException e) { return false; }
    }

    private static String or(String v, String fallback) { return v == null || v.isBlank() ? fallback : v; }
    private static String blank(String v) { return v == null || v.isBlank() ? null : v.trim(); }
    private static String upper(String v) { return v == null ? null : v.toUpperCase(); }
}
