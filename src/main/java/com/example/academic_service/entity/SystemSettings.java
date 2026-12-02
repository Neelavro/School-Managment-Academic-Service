package com.example.academic_service.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "system_settings")
@Getter
@Setter
public class SystemSettings {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "institution_name")
    private String institutionName;

    @Column(name = "address", columnDefinition = "TEXT")
    private String address;

    @Column(name = "logo_url")
    private String logoUrl;

    @Column(name = "heading")
    private String heading;

    @Column(name = "signature_url")
    private String signatureUrl;

    /** The school's weekly off days, comma-separated java.time.DayOfWeek names ("FRIDAY,SATURDAY"); null = Friday. */
    @Column(name = "weekend_days", length = 64)
    private String weekendDays;

    // Region: NULL = take it from the country preset; NULL country = Bangladesh. See region.RegionService.

    @Column(name = "country_code", length = 2)
    private String countryCode;

    @Column(name = "currency_code", length = 3)
    private String currencyCode;

    @Column(name = "currency_symbol", length = 8)
    private String currencySymbol;

    @Column(name = "number_locale", length = 16)
    private String numberLocale;

    @Column(name = "phone_country_code", length = 6)
    private String phoneCountryCode;

    @Column(name = "time_zone", length = 64)
    private String timeZone;

    @Column(name = "gpa_label", length = 40)
    private String gpaLabel;

    @Column(name = "show_positions")
    private Boolean showPositions;

    @Column(name = "fourth_subject")
    private Boolean fourthSubject;

    @Column(name = "conduct_boxes")
    private Boolean conductBoxes;

    @Column(name = "class_label", length = 40)
    private String classLabel;

    @Column(name = "section_label", length = 40)
    private String sectionLabel;

    @Column(name = "class_teacher_label", length = 40)
    private String classTeacherLabel;
}
