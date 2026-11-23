package com.example.academic_service.service;

import com.example.academic_service.entity.*;
import com.example.academic_service.entity.Class;
import com.example.academic_service.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Fee packages (user, 2026-11-23). See {@link FeePackage}.
 *
 * Saving refuses a student package that could charge a student the same category twice in one
 * slip: another active package of the same type (MONTHLY / YEARLY, or EXAM for the same routine)
 * sharing a category, a Student status ("all students" overlaps everything) and a class.
 * One-time packages are billed one package at a time, so they aren't checked.
 */
@Service
@RequiredArgsConstructor
public class FeePackageService {

    private final FeePackageRepository repo;
    private final FeeCategoryRepository categoryRepo;
    private final StudentStatusRepository statusRepo;
    private final ExamRoutineRepository routineRepo;
    private final ExamSessionRepository sessionRepo;
    private final ClassRepository classRepo;
    private final AcademicYearRepository yearRepo;
    private final InvoiceRepository invoiceRepo;
    private final InvoiceLineRepository lineRepo;

    // ── DTOs ──────────────────────────────────────────────────────────────

    public record LineRequest(Long feeCategoryId, BigDecimal allClassesAmount, Map<Integer, BigDecimal> classPrices) {}

    public record PackageRequest(String name, String audience, String billingType, Integer examRoutineId,
                                 List<Integer> statusIds, List<LineRequest> lines,
                                 Boolean lateFeeEnabled, Long lateFeeCategoryId, BigDecimal lateFeeAmount,
                                 String lateFeeUnit, Integer paymentDay, LocalDate lastPaymentDate,
                                 Boolean isActive) {}

    public record LineResponse(Long id, Long feeCategoryId, String feeCategoryName, BigDecimal allClassesAmount,
                               Map<Integer, BigDecimal> classPrices) {}

    public record PackageResponse(Long id, String name, String audience, String billingType,
                                  Integer examRoutineId, String examRoutineTitle,
                                  List<Integer> statusIds, List<String> statusNames,
                                  List<LineResponse> lines,
                                  Boolean lateFeeEnabled, Long lateFeeCategoryId, String lateFeeCategoryName,
                                  BigDecimal lateFeeAmount, String lateFeeUnit, Integer paymentDay,
                                  LocalDate lastPaymentDate, Boolean isActive, long slipCount) {}

    public record ClassOption(Integer id, String name, Integer orderIndex, Boolean isActive) {}

    public record RoutineOption(Integer id, String title, List<Integer> classIds) {}

    public record StatusOption(Integer id, String statusName, Boolean isActive) {}

    public record CategoryOption(Long id, String code, String name, Boolean isActive) {}

    public record Options(Integer academicYearId, String academicYearName, List<ClassOption> classes,
                          List<RoutineOption> routines, List<StatusOption> statuses, List<CategoryOption> categories) {}

    // ── Read ──────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<PackageResponse> list() {
        Lookups lk = lookups();
        return repo.findAll().stream()
                .sorted(Comparator.comparing((FeePackage p) -> !Boolean.TRUE.equals(p.getIsActive()))
                        .thenComparing(FeePackage::getName, String.CASE_INSENSITIVE_ORDER))
                .map(p -> toResponse(p, lk))
                .toList();
    }

    @Transactional(readOnly = true)
    public PackageResponse getOne(Long id) {
        return toResponse(find(id), lookups());
    }

    /** Everything the package form needs: classes, this year's exam routines, statuses, categories. */
    @Transactional(readOnly = true)
    public Options options() {
        AcademicYear year = yearRepo.findFirstByIsActiveTrue().orElse(null);
        List<ClassOption> classes = classRepo.findAll().stream()
                .sorted(Comparator.comparing((Class c) -> c.getOrderIndex() == null ? Integer.MAX_VALUE : c.getOrderIndex())
                        .thenComparing(Class::getName, String.CASE_INSENSITIVE_ORDER))
                .map(c -> new ClassOption(c.getId(), c.getName(), c.getOrderIndex(), !Boolean.FALSE.equals(c.getIsActive())))
                .toList();
        List<RoutineOption> routines = year == null ? List.of()
                : routineRepo.findByAcademicYearIdAndIsActiveTrue(year.getId()).stream()
                .map(r -> new RoutineOption(r.getId(), r.getTitle(), routineClassIds(r.getId())))
                .toList();
        List<StatusOption> statuses = statusRepo.findAll().stream()
                .sorted(Comparator.comparing(StudentStatus::getStatusName, String.CASE_INSENSITIVE_ORDER))
                .map(s -> new StatusOption(s.getId(), s.getStatusName(), !Boolean.FALSE.equals(s.getIsActive())))
                .toList();
        List<CategoryOption> categories = categoryRepo.findAll().stream()
                .sorted(Comparator.comparing(FeeCategory::getName, String.CASE_INSENSITIVE_ORDER))
                .map(c -> new CategoryOption(c.getId(), c.getCode(), c.getName(), c.getIsActive()))
                .toList();
        return new Options(year != null ? year.getId() : null, year != null ? year.getYearName() : null,
                classes, routines, statuses, categories);
    }

    public List<Integer> routineClassIds(Integer routineId) {
        return sessionRepo.findDistinctClassesByRoutineId(routineId).stream().map(Class::getId).toList();
    }

    // ── Write ─────────────────────────────────────────────────────────────

    @Transactional
    public PackageResponse create(PackageRequest req) {
        FeePackage p = new FeePackage();
        apply(p, req, true);
        return toResponse(repo.save(p), lookups());
    }

    @Transactional
    public PackageResponse update(Long id, PackageRequest req) {
        FeePackage p = find(id);
        apply(p, req, false);
        return toResponse(repo.save(p), lookups());
    }

    /** Deleting is only for packages that never billed anything; otherwise deactivate. */
    @Transactional
    public void delete(Long id) {
        FeePackage p = find(id);
        if (invoiceRepo.countByPackage(id) > 0 || lineRepo.countByPackageId(id) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "“" + p.getName() + "” has already been billed. Turn it off (inactive) instead.");
        }
        repo.delete(p);
    }

    private void apply(FeePackage p, PackageRequest req, boolean creating) {
        if (req == null) throw bad("Nothing to save");
        String name = req.name() == null ? "" : req.name().trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) throw bad("Name is required");
        if (name.length() > 150) throw bad("Name is too long (150 characters at most)");
        if (creating ? repo.existsByNameIgnoreCase(name) : repo.existsByNameIgnoreCaseAndIdNot(name, p.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A package named “" + name + "” already exists");
        }

        FeePackage.Audience audience = parse(FeePackage.Audience.class, req.audience(), "Choose who pays");
        // The online admission form fee is paid once, on the form.
        FeeBillingType type = audience == FeePackage.Audience.ADMISSION ? FeeBillingType.ONE_TIME
                : parse(FeeBillingType.class, req.billingType(), "Choose the package type");
        if (type == FeeBillingType.EXTRA) throw bad("Choose the package type");
        if (audience == FeePackage.Audience.OTHERS && type != FeeBillingType.MONTHLY && type != FeeBillingType.ONE_TIME) {
            throw bad("Packages for others are Monthly or One-time");
        }
        if (!creating && (p.getAudience() != audience || p.getBillingType() != type
                || !Objects.equals(type == FeeBillingType.EXAM ? p.getExamRoutineId() : null,
                                   type == FeeBillingType.EXAM ? req.examRoutineId() : null))
                && invoiceRepo.countByPackage(p.getId()) + lineRepo.countByPackageId(p.getId()) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This package has already been billed, so who it's for, its type and its routine can't change. Make a new package instead.");
        }

        // Exam routine (current academic year only when choosing it).
        Integer routineId = null;
        List<Integer> routineClasses = null;
        if (type == FeeBillingType.EXAM) {
            if (req.examRoutineId() == null) throw bad("Choose the exam routine");
            ExamRoutine r = routineRepo.findById(req.examRoutineId()).orElseThrow(() -> bad("Exam routine not found"));
            boolean changed = !Objects.equals(p.getExamRoutineId(), r.getId());
            if (changed) {
                AcademicYear year = yearRepo.findFirstByIsActiveTrue().orElse(null);
                if (year == null || r.getAcademicYear() == null || !year.getId().equals(r.getAcademicYear().getId())) {
                    throw bad("Choose an exam routine of the current academic year");
                }
            }
            routineId = r.getId();
            routineClasses = routineClassIds(routineId);
            if (routineClasses.isEmpty()) throw bad("“" + r.getTitle() + "” has no classes yet. Add its exams first.");
        }

        // Student statuses.
        Set<Integer> statusIds = new HashSet<>(req.statusIds() == null ? List.of() : req.statusIds());
        if (audience != FeePackage.Audience.STUDENTS) statusIds.clear();
        for (Integer sid : statusIds) {
            if (sid == null || !statusRepo.existsById(sid)) throw bad("A chosen Student status no longer exists");
        }

        // Lines.
        List<LineRequest> lines = req.lines() == null ? List.of() : req.lines();
        if (lines.isEmpty()) throw bad("Add at least one fee category");
        Set<Long> seen = new HashSet<>();
        Set<Integer> knownClasses = classRepo.findAll().stream().map(Class::getId).collect(Collectors.toSet());
        List<FeePackageLine> built = new ArrayList<>();
        int order = 0;
        for (LineRequest lr : lines) {
            if (lr == null || lr.feeCategoryId() == null) throw bad("Choose a fee category on every line");
            FeeCategory cat = categoryRepo.findById(lr.feeCategoryId()).orElseThrow(() -> bad("A chosen fee category no longer exists"));
            if (!seen.add(cat.getId())) throw bad("“" + cat.getName() + "” is added twice");
            FeePackageLine line = new FeePackageLine();
            line.setFeePackage(p);
            line.setFeeCategoryId(cat.getId());
            line.setSortOrder(order++);
            if (lr.allClassesAmount() != null) {
                if (lr.allClassesAmount().signum() <= 0) throw bad("Enter an amount above 0 for “" + cat.getName() + "”");
                line.setAllClassesAmount(lr.allClassesAmount());
            } else {
                if (audience == FeePackage.Audience.OTHERS) throw bad("Enter the amount for “" + cat.getName() + "”");
                Map<Integer, BigDecimal> prices = new HashMap<>();
                if (lr.classPrices() != null) {
                    for (Map.Entry<Integer, BigDecimal> e : lr.classPrices().entrySet()) {
                        if (e.getKey() == null || e.getValue() == null || e.getValue().signum() == 0) continue;
                        if (e.getValue().signum() < 0) throw bad("Amounts can't be negative (“" + cat.getName() + "”)");
                        if (!knownClasses.contains(e.getKey())) throw bad("A class on “" + cat.getName() + "” no longer exists");
                        if (routineClasses != null && !routineClasses.contains(e.getKey())) {
                            throw bad("“" + cat.getName() + "” has a price for a class that isn't in the exam routine");
                        }
                        prices.put(e.getKey(), e.getValue());
                    }
                }
                if (prices.isEmpty()) throw bad("Set a price for at least one class on “" + cat.getName() + "”");
                line.setClassPrices(prices);
            }
            built.add(line);
        }

        // Late fee + last date of payment.
        boolean late = Boolean.TRUE.equals(req.lateFeeEnabled());
        if (late && audience == FeePackage.Audience.OTHERS) throw bad("Packages for others are paid on the spot, so they have no late fee");
        if (late && audience == FeePackage.Audience.ADMISSION) throw bad("The admission form fee is paid on the form, so it has no late fee");
        Long lateCat = null;
        BigDecimal lateAmount = null;
        FeePackage.LateFeeUnit unit = null;
        if (late) {
            if (req.lateFeeCategoryId() == null) throw bad("Choose the fee category the late fee is recorded under");
            lateCat = categoryRepo.findById(req.lateFeeCategoryId()).orElseThrow(() -> bad("The late fee category no longer exists")).getId();
            if (req.lateFeeAmount() == null || req.lateFeeAmount().signum() <= 0) throw bad("Enter a late fee above 0");
            lateAmount = req.lateFeeAmount();
            unit = parse(FeePackage.LateFeeUnit.class, req.lateFeeUnit(), "Choose per day or per month");
        }
        Integer paymentDay = null;
        LocalDate lastDate = null;
        if (late && type == FeeBillingType.MONTHLY) {
            if (req.paymentDay() == null || req.paymentDay() < 1 || req.paymentDay() > 28) {
                throw bad("Choose the last day of payment in the month (1–28)");
            }
            paymentDay = req.paymentDay();
        } else if (late || type == FeeBillingType.EXAM) {
            if (req.lastPaymentDate() == null) throw bad("Set the last date of payment");
            lastDate = req.lastPaymentDate();
        }

        p.setName(name);
        p.setAudience(audience);
        p.setBillingType(type);
        p.setExamRoutineId(routineId);
        p.getStatusIds().clear();
        p.getStatusIds().addAll(statusIds);
        p.setLateFeeEnabled(late);
        p.setLateFeeCategoryId(lateCat);
        p.setLateFeeAmount(lateAmount);
        p.setLateFeeUnit(unit);
        p.setPaymentDay(paymentDay);
        p.setLastPaymentDate(lastDate);
        p.setIsActive(req.isActive() == null || req.isActive());
        p.getLines().clear();
        p.getLines().addAll(built);

        if (Boolean.TRUE.equals(p.getIsActive())) checkOverlap(p);
        if (audience == FeePackage.Audience.ADMISSION && Boolean.TRUE.equals(p.getIsActive())) {
            repo.findAll().stream()
                    .filter(o -> o.getAudience() == FeePackage.Audience.ADMISSION && Boolean.TRUE.equals(o.getIsActive()) && !o.getId().equals(p.getId()))
                    .findFirst()
                    .ifPresent(o -> {
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "“" + o.getName() + "” is already the online admission form fee. Turn it off first, or edit it.");
                    });
        }
    }

    /** Refuses a package that could put the same category twice on one student's slip. */
    private void checkOverlap(FeePackage p) {
        if (p.getAudience() != FeePackage.Audience.STUDENTS) return;
        List<FeePackage> others = switch (p.getBillingType()) {
            case MONTHLY, YEARLY -> repo.findByAudienceAndBillingTypeAndIsActiveTrue(FeePackage.Audience.STUDENTS, p.getBillingType());
            case EXAM -> repo.findByBillingTypeAndExamRoutineIdAndIsActiveTrue(FeeBillingType.EXAM, p.getExamRoutineId());
            default -> List.of();
        };
        Map<Long, String> names = categoryRepo.findAll().stream().collect(Collectors.toMap(FeeCategory::getId, FeeCategory::getName));
        for (FeePackage o : others) {
            if (o.getId() != null && o.getId().equals(p.getId())) continue;
            boolean statusesMeet = p.appliesToAllStatuses() || o.appliesToAllStatuses()
                    || o.getStatusIds().stream().anyMatch(p.getStatusIds()::contains);
            if (!statusesMeet) continue;
            for (FeePackageLine a : p.getLines()) {
                for (FeePackageLine b : o.getLines()) {
                    if (!a.getFeeCategoryId().equals(b.getFeeCategoryId())) continue;
                    if (classesMeet(a, b)) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "“" + names.getOrDefault(a.getFeeCategoryId(), "This fee") + "” is already in “" + o.getName()
                                        + "”, which can bill the same students. A student would be charged it twice. "
                                        + "Remove it from one package, or limit the packages to different Student statuses or classes.");
                    }
                }
            }
        }
    }

    private static boolean classesMeet(FeePackageLine a, FeePackageLine b) {
        if (a.getAllClassesAmount() != null || b.getAllClassesAmount() != null) return true;
        return a.getClassPrices().keySet().stream().anyMatch(b.getClassPrices()::containsKey);
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    public FeePackage find(Long id) {
        return repo.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Fee package not found"));
    }

    private record Lookups(Map<Long, String> categories, Map<Integer, String> statuses, Map<Integer, String> routines) {}

    private Lookups lookups() {
        Map<Long, String> cats = new HashMap<>();
        categoryRepo.findAll().forEach(c -> cats.put(c.getId(), c.getName()));
        Map<Integer, String> sts = new HashMap<>();
        statusRepo.findAll().forEach(s -> sts.put(s.getId(), s.getStatusName()));
        Map<Integer, String> rts = new HashMap<>();
        routineRepo.findAll().forEach(r -> rts.put(r.getId(), r.getTitle()));
        return new Lookups(cats, sts, rts);
    }

    private PackageResponse toResponse(FeePackage p, Lookups lk) {
        List<Integer> statusIds = p.getStatusIds().stream().sorted().toList();
        return new PackageResponse(
                p.getId(), p.getName(), p.getAudience().name(), p.getBillingType().name(),
                p.getExamRoutineId(), p.getExamRoutineId() != null ? lk.routines().get(p.getExamRoutineId()) : null,
                statusIds, statusIds.stream().map(id -> lk.statuses().getOrDefault(id, "?")).toList(),
                p.getLines().stream().map(l -> new LineResponse(l.getId(), l.getFeeCategoryId(),
                        lk.categories().getOrDefault(l.getFeeCategoryId(), "?"), l.getAllClassesAmount(),
                        new TreeMap<>(l.getClassPrices()))).toList(),
                p.getLateFeeEnabled(), p.getLateFeeCategoryId(),
                p.getLateFeeCategoryId() != null ? lk.categories().get(p.getLateFeeCategoryId()) : null,
                p.getLateFeeAmount(), p.getLateFeeUnit() != null ? p.getLateFeeUnit().name() : null,
                p.getPaymentDay(), p.getLastPaymentDate(), p.getIsActive(),
                p.getId() != null ? invoiceRepo.countByPackage(p.getId()) + lineRepo.countByPackageId(p.getId()) : 0);
    }

    private static <E extends Enum<E>> E parse(java.lang.Class<E> type, String value, String message) {
        if (value == null || value.isBlank()) throw bad(message);
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw bad(message);
        }
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
