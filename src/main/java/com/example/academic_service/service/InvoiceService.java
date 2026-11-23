package com.example.academic_service.service;

import com.example.academic_service.dto.*;
import com.example.academic_service.entity.*;
import com.example.academic_service.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.Set;

/**
 * Invoice lifecycle + monthly generation orchestrator.
 *
 * Generation:
 *   - One transaction PER INVOICE (REQUIRES_NEW), so a failure on one student
 *     does not roll back others. Failures are reported as warnings; the user
 *     can fix the data and re-run Generate — already-invoiced students are
 *     skipped automatically.
 *   - Enrollments are filtered IN THE DATABASE via findInvoiceCandidates(...)
 *     so we don't load the whole enrollment table into memory.
 *   - "Already invoiced" check ignores CANCELLED invoices, so regenerating
 *     after a cancellation just works.
 */
@Service
@RequiredArgsConstructor
public class InvoiceService {

    private static final DateTimeFormatter MONTH_TAG = DateTimeFormatter.ofPattern("yyyyMM");

    private final InvoiceRepository invoiceRepo;
    private final InvoiceLineRepository lineRepo;
    private final EnrollmentRepository enrollmentRepo;
    private final FeeCategoryRepository feeCategoryRepo;
    private final FeePricingRepository pricingRepo;
    private final AccountingSettingsService settingsService;
    private final JournalEntryService journalService;
    private final AcademicYearRepository academicYearRepo;
    private final InvoiceGenerationProgressTracker progressTracker;
    private final PlatformFeeService platformFeeService;
    private final LateFeeService lateFeeService;
    private final FeePackageRepository packageRepo;
    private final FeePackageService feePackageService;
    private final ExamRoutineRepository examRoutineRepo;

    /**
     * Self-injected lazy proxy so we can call our own @Transactional method
     * from inside the orchestrator loop and actually go through the Spring
     * proxy (direct this.createOneInvoice would bypass the transaction).
     */
    @Autowired
    @Lazy
    private InvoiceService self;

    // ── Read ──────────────────────────────────────────────────────────────

    public Page<InvoiceResponse> search(Long enrollmentId, LocalDate period, InvoiceStatus status,
                                         Integer classId, Integer academicYearId, Integer shiftId,
                                         Integer genderSectionId, String studentSearch,
                                         String invoiceNumber,
                                         int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200));
        LocalDate normalized = period != null ? period.withDayOfMonth(1) : null;
        String trimmedSearch = (studentSearch == null || studentSearch.isBlank()) ? null : studentSearch.trim();
        String trimmedInvNo  = (invoiceNumber == null || invoiceNumber.isBlank()) ? null : invoiceNumber.trim();
        Page<Invoice> invoices = invoiceRepo.search(
                enrollmentId, normalized, status,
                classId, academicYearId, shiftId, genderSectionId, trimmedSearch,
                trimmedInvNo,
                pageable);
        if (invoices.isEmpty()) return invoices.map(i -> InvoiceResponse.from(i, null, null, null, List.of()));
        Map<Integer, BigDecimal> lateFees = lateFeeService.amountsByClass();
        return invoices.map(i -> hydrate(i, lateFees));
    }

    public InvoiceResponse getOne(Long id) {
        Invoice inv = invoiceRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Monthly fee not found"));
        return hydrate(inv);
    }

    // ── Fee Collection: students with dues, a page at a time ──────────────

    /** One student on the Fee Collection page: what they still owe and the months it comes from (oldest first). */
    public record DueStudent(Long enrollmentId, String studentSystemId, String studentName, String className,
                             String sectionName, Integer classRoll, BigDecimal outstanding, List<InvoiceResponse> invoices) {}

    private static final List<InvoiceStatus> UNPAID = List.of(InvoiceStatus.PENDING, InvoiceStatus.PARTIAL, InvoiceStatus.OVERDUE);

    public Page<DueStudent> dues(Integer classId, Integer academicYearId, Integer shiftId, Integer genderSectionId,
                                 String studentSearch, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200));
        String search = (studentSearch == null || studentSearch.isBlank()) ? null : studentSearch.trim();
        Page<Long> enrollments = invoiceRepo.findEnrollmentsWithDues(classId, academicYearId, shiftId, genderSectionId, search, pageable);
        if (enrollments.isEmpty()) return enrollments.map(id -> null);
        Map<Integer, BigDecimal> lateFees = lateFeeService.amountsByClass();
        Map<Long, List<InvoiceResponse>> byEnrollment = new HashMap<>();
        invoiceRepo.findByEnrollmentIdInAndStatusIn(enrollments.getContent(), UNPAID).stream()
                .filter(i -> i.getPaidAmount().compareTo(i.getTotalAmount()) < 0)
                .sorted(Comparator.comparing(Invoice::getBillingPeriod))
                .forEach(i -> byEnrollment.computeIfAbsent(i.getEnrollmentId(), k -> new ArrayList<>()).add(hydrate(i, lateFees)));
        return enrollments.map(id -> {
            List<InvoiceResponse> list = byEnrollment.getOrDefault(id, List.of());
            InvoiceResponse first = list.isEmpty() ? null : list.get(0);
            BigDecimal owed = list.stream().map(InvoiceResponse::getOutstandingAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new DueStudent(id,
                    first != null ? first.getStudentSystemId() : null, first != null ? first.getStudentName() : null,
                    first != null ? first.getClassName() : null, first != null ? first.getSectionName() : null,
                    first != null ? first.getClassRoll() : null, owed, list);
        });
    }

    // ── Cancel ────────────────────────────────────────────────────────────

    /**
     * Cancels an invoice and posts a reversing journal entry. Only PENDING invoices
     * can be cancelled. (Once payments are linked, cancellation requires un-applying them.)
     */
    @Transactional
    public InvoiceResponse cancel(Long id, String reason, String user) {
        Invoice inv = invoiceRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Monthly fee not found"));
        if (inv.getStatus() == InvoiceStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This monthly fee is already cancelled");
        }
        if (inv.getStatus() != InvoiceStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Only a monthly fee with nothing paid can be cancelled");
        }
        String why = (reason != null && !reason.isBlank() ? ": " + reason : "");
        // Every accrual on this slip: the slip itself and each late fee posting (a daily or monthly late fee
        // posts once per step). Already-reversed entries are left alone.
        for (JournalEntryResponse je : journalService.findByReference(JournalReferenceType.INVOICE, inv.getId())) {
            if (Boolean.TRUE.equals(je.getIsReversed())) continue;
            String label = je.getId().equals(inv.getJournalEntryId()) ? "Fee " : "Late fee on ";
            journalService.reverse(je.getId(), label + inv.getInvoiceNumber() + " cancelled" + why, user);
        }
        inv.setStatus(InvoiceStatus.CANCELLED);
        invoiceRepo.save(inv);
        return hydrate(inv);
    }

    // ── Generate (from fee packages, 2026-11-23) ──────────────────────────

    /** A package as plain data, so generation can run on a background thread without a session. */
    public record PkgLine(Long feeCategoryId, String name, Long incomeLedgerId, BigDecimal allClassesAmount,
                          Map<Integer, BigDecimal> classPrices) {
        BigDecimal amountFor(Integer classId) {
            return allClassesAmount != null ? allClassesAmount : classPrices.get(classId);
        }
    }

    public record PkgSnap(Long id, String name, Set<Integer> statusIds, List<PkgLine> lines,
                          boolean lateFee, Long lateFeeCategoryId, BigDecimal lateFeeAmount, String lateFeeUnit,
                          Integer paymentDay, LocalDate lastPaymentDate) {
        boolean allStatuses() { return statusIds.isEmpty(); }
    }

    public record Plan(FeeBillingType type, LocalDate period, Integer academicYearId, String academicYearName,
                       List<PkgSnap> packages, Integer routineId, String title, Long oneTimePackageId,
                       List<Integer> classIds) {}

    /** One line on a slip being created. */
    public record LineSpec(Long feeCategoryId, String name, Long incomeLedgerId, BigDecimal amount, Long packageId) {}

    /** Everything about one slip except the student. */
    public record SlipDraft(FeeBillingType type, LocalDate period, String title, Long packageId, Integer routineId,
                            Integer academicYearId, LocalDate issuedDate, LocalDate dueDate, List<LineSpec> lines,
                            BigDecimal lateFeeRate, String lateFeeUnit, Long lateFeeCategoryId) {}

    /**
     * Kick off generation in a background thread and return a progress handle immediately.
     * The request is checked first (on this thread), so a bad request is answered with a 400.
     */
    public InvoiceGenerationProgress generateAsync(InvoiceGenerationRequest req, String generatedBy) {
        Plan plan = self.plan(req);
        InvoiceGenerationProgress task = progressTracker.start(0);
        final String taskId = task.getTaskId();
        Thread t = new Thread(() -> {
            try {
                InvoiceGenerationResult result = execute(plan, generatedBy, taskId);
                progressTracker.complete(taskId, result);
            } catch (Exception ex) {
                String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                if (ex instanceof ResponseStatusException rse && rse.getReason() != null) msg = rse.getReason();
                progressTracker.fail(taskId, msg);
            }
        }, "invoice-gen-" + taskId);
        t.setDaemon(true);
        t.start();
        return task;
    }

    public InvoiceGenerationResult generate(InvoiceGenerationRequest req, String generatedBy) {
        return execute(self.plan(req), generatedBy, null);
    }

    /** Works out what to bill: the type, the packages, the period and the classes. */
    @Transactional(readOnly = true)
    public Plan plan(InvoiceGenerationRequest req) {
        FeeBillingType type;
        try {
            type = req.getBillingType() == null || req.getBillingType().isBlank()
                    ? FeeBillingType.MONTHLY : FeeBillingType.valueOf(req.getBillingType().trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown fee type");
        }
        AcademicYear year = academicYearRepo.findFirstByIsActiveTrue().orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "There is no current academic year"));
        List<Integer> classIds = req.getClassIds() != null ? new ArrayList<>(req.getClassIds()) : new ArrayList<>();
        LocalDate thisMonth = LateFeeService.today().withDayOfMonth(1);

        switch (type) {
            case MONTHLY, YEARLY -> {
                LocalDate period;
                if (type == FeeBillingType.MONTHLY) {
                    if (req.getBillingPeriod() == null) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the month");
                    }
                    period = req.getBillingPeriod().withDayOfMonth(1);
                } else {
                    period = thisMonth;
                }
                List<FeePackage> pkgs = packageRepo.findByAudienceAndBillingTypeAndIsActiveTrue(FeePackage.Audience.STUDENTS, type);
                if (pkgs.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "There are no active "
                            + (type == FeeBillingType.MONTHLY ? "monthly" : "yearly")
                            + " student packages. Create one under Fee Packages first.");
                }
                String title = type == FeeBillingType.YEARLY ? "Yearly fees " + year.getYearName() : null;
                return new Plan(type, period, year.getId(), year.getYearName(), snapshot(pkgs), null, title, null, classIds);
            }
            case ONE_TIME, EXAM -> {
                if (req.getPackageId() == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the package");
                }
                FeePackage pkg = packageRepo.findById(req.getPackageId()).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.NOT_FOUND, "Fee package not found"));
                if (pkg.getAudience() != FeePackage.Audience.STUDENTS || pkg.getBillingType() != type) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "“" + pkg.getName() + "” isn't a "
                            + (type == FeeBillingType.EXAM ? "student exam" : "student one-time") + " package");
                }
                if (!Boolean.TRUE.equals(pkg.getIsActive())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "“" + pkg.getName() + "” is inactive");
                }
                if (type == FeeBillingType.ONE_TIME) {
                    return new Plan(type, thisMonth, year.getId(), year.getYearName(), snapshot(List.of(pkg)), null,
                            pkg.getName(), pkg.getId(), classIds);
                }
                ExamRoutine routine = examRoutineRepo.findById(pkg.getExamRoutineId()).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.BAD_REQUEST, "The package's exam routine no longer exists"));
                List<Integer> routineClasses = feePackageService.routineClassIds(routine.getId());
                List<Integer> effective = classIds.isEmpty() ? routineClasses
                        : classIds.stream().filter(routineClasses::contains).toList();
                if (effective.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "None of the chosen classes sit “" + routine.getTitle() + "”");
                }
                List<FeePackage> pkgs = packageRepo.findByBillingTypeAndExamRoutineIdAndIsActiveTrue(FeeBillingType.EXAM, routine.getId())
                        .stream().filter(p -> p.getAudience() == FeePackage.Audience.STUDENTS).toList();
                return new Plan(type, thisMonth, year.getId(), year.getYearName(), snapshot(pkgs), routine.getId(),
                        "Exam fee — " + routine.getTitle(), null, new ArrayList<>(effective));
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown fee type");
        }
    }

    private List<PkgSnap> snapshot(List<FeePackage> pkgs) {
        Map<Long, FeeCategory> cats = new HashMap<>();
        feeCategoryRepo.findAll().forEach(c -> cats.put(c.getId(), c));
        List<PkgSnap> out = new ArrayList<>();
        for (FeePackage p : pkgs) {
            List<PkgLine> lines = new ArrayList<>();
            for (FeePackageLine l : p.getLines()) {
                FeeCategory c = cats.get(l.getFeeCategoryId());
                if (c == null) continue;
                lines.add(new PkgLine(c.getId(), c.getName(), c.getIncomeLedgerId(), l.getAllClassesAmount(),
                        new HashMap<>(l.getClassPrices())));
            }
            out.add(new PkgSnap(p.getId(), p.getName(), new HashSet<>(p.getStatusIds()), lines,
                    Boolean.TRUE.equals(p.getLateFeeEnabled()) && p.getLateFeeCategoryId() != null && cats.containsKey(p.getLateFeeCategoryId()),
                    p.getLateFeeCategoryId(), p.getLateFeeAmount(),
                    p.getLateFeeUnit() != null ? p.getLateFeeUnit().name() : null,
                    p.getPaymentDay(), p.getLastPaymentDate()));
        }
        return out;
    }

    private InvoiceGenerationResult execute(Plan plan, String generatedBy, String taskId) {
        AccountingSettings settings = settingsService.getRequiredForPosting();
        Long arAccountId = settings.getArAccountId();
        int dueDays = settings.getInvoiceDueDays() != null ? settings.getInvoiceDueDays() : 7;
        String prefix = settings.getInvoiceNumberPrefix() != null ? settings.getInvoiceNumberPrefix() : "FEE";
        LocalDate issuedDate = LateFeeService.today();

        InvoiceGenerationResult result = new InvoiceGenerationResult(plan.period(), 0, 0, 0, 0, new ArrayList<>());
        if (plan.packages().isEmpty()) {
            result.getWarnings().add("No active packages to bill");
            return result;
        }

        boolean noClassFilter = plan.classIds().isEmpty();
        List<Enrollment> candidates = enrollmentRepo.findInvoiceCandidates(
                plan.academicYearId(), noClassFilter, noClassFilter ? List.of(-1) : plan.classIds());
        if (candidates.isEmpty()) {
            result.getWarnings().add("No active enrollments matched");
            return result;
        }

        List<Long> ids = candidates.stream().map(Enrollment::getId).toList();
        Set<Long> alreadyBilled = new HashSet<>();
        Set<Long> billedStudents = new HashSet<>();
        for (int i = 0; i < ids.size(); i += 1000) {
            List<Long> chunk = ids.subList(i, Math.min(ids.size(), i + 1000));
            switch (plan.type()) {
                case MONTHLY -> alreadyBilled.addAll(invoiceRepo.findEnrollmentsAlreadyInvoiced(plan.period(), chunk));
                case YEARLY -> alreadyBilled.addAll(invoiceRepo.findEnrollmentsBilledForYear(FeeBillingType.YEARLY, plan.academicYearId(), chunk));
                case EXAM -> alreadyBilled.addAll(invoiceRepo.findEnrollmentsBilledForExam(plan.routineId(), chunk));
                default -> { }
            }
        }
        if (plan.type() == FeeBillingType.ONE_TIME) billedStudents.addAll(invoiceRepo.findStudentsBilledOneTime(plan.oneTimePackageId()));

        if (taskId != null) progressTracker.setTotal(taskId, candidates.size());
        boolean anyLimited = plan.packages().stream().anyMatch(p -> !p.allStatuses());
        List<String> noStatus = new ArrayList<>();

        for (Enrollment e : candidates) {
            try {
                Student st = e.getStudent();
                if (alreadyBilled.contains(e.getId()) || (st != null && billedStudents.contains(st.getId()))) {
                    result.setSkippedExisting(result.getSkippedExisting() + 1);
                    continue;
                }
                Integer statusId = st != null && st.getStudentStatus() != null ? st.getStudentStatus().getId() : null;
                if (anyLimited && statusId == null) noStatus.add(label(e));
                SlipDraft draft = draftFor(plan, e, statusId, issuedDate, dueDays);
                if (draft == null) {
                    result.setSkippedNoFees(result.getSkippedNoFees() + 1);
                    continue;
                }
                CreateInvoiceOutcome outcome = self.createOneInvoiceTx(e, draft, arAccountId, prefix, generatedBy);
                if (outcome == CreateInvoiceOutcome.CREATED) result.setCreatedCount(result.getCreatedCount() + 1);
                else result.setSkippedExisting(result.getSkippedExisting() + 1);
            } catch (Exception ex) {
                result.setFailedCount(result.getFailedCount() + 1);
                String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                result.getWarnings().add("Failed for " + label(e) + ": " + msg);
            } finally {
                if (taskId != null) progressTracker.increment(taskId);
            }
        }

        if (!noStatus.isEmpty()) {
            String names = String.join(", ", noStatus.subList(0, Math.min(noStatus.size(), 30)))
                    + (noStatus.size() > 30 ? " and " + (noStatus.size() - 30) + " more" : "");
            result.getWarnings().add(0, noStatus.size() + (noStatus.size() == 1 ? " student has" : " students have")
                    + " no Student status, so packages limited to a status skipped them: " + names
                    + ". Set their status and generate again.");
        }
        return result;
    }

    private static String label(Enrollment e) {
        Student st = e.getStudent();
        String name = st != null && st.getNameEnglish() != null ? st.getNameEnglish() : null;
        String id = e.getStudentSystemId();
        if (name != null && id != null) return name + " (" + id + ")";
        return name != null ? name : id != null ? id : "enrollment #" + e.getId();
    }

    /** The slip one student gets from the plan, or null when no package charges them anything. */
    private SlipDraft draftFor(Plan plan, Enrollment e, Integer statusId, LocalDate issuedDate, int dueDays) {
        Integer classId = e.getStudentClass() != null ? e.getStudentClass().getId() : null;
        if (classId == null) throw new IllegalStateException("Enrollment has no class assigned");

        List<LineSpec> specs = new ArrayList<>();
        List<PkgSnap> contributing = new ArrayList<>();
        for (PkgSnap p : plan.packages()) {
            if (!p.allStatuses() && (statusId == null || !p.statusIds().contains(statusId))) continue;
            boolean added = false;
            for (PkgLine l : p.lines()) {
                BigDecimal amount = l.amountFor(classId);
                if (amount == null || amount.signum() <= 0) continue;
                specs.add(new LineSpec(l.feeCategoryId(), l.name(), l.incomeLedgerId(), amount, p.id()));
                added = true;
            }
            if (added) contributing.add(p);
        }
        if (specs.isEmpty()) return null;

        // Late fee: the highest rate among the student's packages; due = the earliest last date of payment.
        PkgSnap late = contributing.stream().filter(PkgSnap::lateFee)
                .max(Comparator.comparing(PkgSnap::lateFeeAmount)).orElse(null);
        LocalDate due = null;
        for (PkgSnap p : contributing) {
            LocalDate d = null;
            if (plan.type() == FeeBillingType.MONTHLY && p.lateFee() && p.paymentDay() != null) {
                d = plan.period().withDayOfMonth(Math.min(p.paymentDay(), plan.period().lengthOfMonth()));
            } else if (p.lastPaymentDate() != null && (p.lateFee() || plan.type() == FeeBillingType.EXAM)) {
                d = p.lastPaymentDate();
            }
            if (d != null && (due == null || d.isBefore(due))) due = d;
        }
        if (due == null) due = issuedDate.plusDays(dueDays);
        // Billing after the last date must not start a late fee straight away.
        if (due.isBefore(issuedDate)) due = issuedDate;

        return new SlipDraft(plan.type(), plan.period(), plan.title(), plan.oneTimePackageId(), plan.routineId(),
                plan.academicYearId(), issuedDate, due, specs,
                late != null ? late.lateFeeAmount() : null,
                late != null ? late.lateFeeUnit() : "NONE",
                late != null ? late.lateFeeCategoryId() : null);
    }

    // ── A single extra charge for one student (a fine, a one-off charge) ──

    public record ExtraChargeRequest(Long enrollmentId, Long feeCategoryId, BigDecimal amount, String note) {}

    public InvoiceResponse createExtra(ExtraChargeRequest req, String by) {
        if (req == null || req.enrollmentId() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the student");
        if (req.feeCategoryId() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the fee category");
        if (req.amount() == null || req.amount().signum() <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter an amount above 0");
        Enrollment e = enrollmentRepo.findById(req.enrollmentId()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Student enrollment not found"));
        FeeCategory cat = feeCategoryRepo.findById(req.feeCategoryId()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Fee category not found"));
        AccountingSettings settings = settingsService.getRequiredForPosting();
        int dueDays = settings.getInvoiceDueDays() != null ? settings.getInvoiceDueDays() : 7;
        String prefix = settings.getInvoiceNumberPrefix() != null ? settings.getInvoiceNumberPrefix() : "FEE";
        LocalDate today = LateFeeService.today();
        String note = req.note() != null && !req.note().isBlank() ? req.note().trim() : null;
        SlipDraft draft = new SlipDraft(FeeBillingType.EXTRA, today.withDayOfMonth(1), cat.getName(), null, null,
                e.getAcademicYear() != null ? e.getAcademicYear().getId() : null, today, today.plusDays(dueDays),
                List.of(new LineSpec(cat.getId(), cat.getName(), cat.getIncomeLedgerId(), req.amount(), null)),
                null, "NONE", null);
        Long id = self.createExtraTx(e, draft, settings.getArAccountId(), prefix, by, note);
        return getOne(id);
    }

    @Transactional
    public Long createExtraTx(Enrollment e, SlipDraft draft, Long arAccountId, String prefix, String by, String note) {
        Invoice inv = saveSlip(e, draft, arAccountId, prefix, by);
        inv.setNotes(note);
        invoiceRepo.save(inv);
        return inv.getId();
    }

    /**
     * Creates one slip + lines + accrual journal entry in its OWN transaction, after checking again
     * that the student hasn't been billed meanwhile. MUST be public so the Spring proxy intercepts it.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public CreateInvoiceOutcome createOneInvoiceTx(Enrollment e, SlipDraft d, Long arAccountId, String prefix, String by) {
        List<Long> one = List.of(e.getId());
        boolean exists = switch (d.type()) {
            case MONTHLY -> !invoiceRepo.findEnrollmentsAlreadyInvoiced(d.period(), one).isEmpty();
            case YEARLY -> !invoiceRepo.findEnrollmentsBilledForYear(FeeBillingType.YEARLY, d.academicYearId(), one).isEmpty();
            case EXAM -> !invoiceRepo.findEnrollmentsBilledForExam(d.routineId(), one).isEmpty();
            case ONE_TIME -> e.getStudent() != null && invoiceRepo.findStudentsBilledOneTime(d.packageId()).contains(e.getStudent().getId());
            default -> false;
        };
        if (exists) return CreateInvoiceOutcome.NO_FEES;
        saveSlip(e, d, arAccountId, prefix, by);
        return CreateInvoiceOutcome.CREATED;
    }

    private Invoice saveSlip(Enrollment e, SlipDraft d, Long arAccountId, String prefix, String by) {
        List<LineSpec> specs = new ArrayList<>(d.lines());
        BigDecimal total = specs.stream().map(LineSpec::amount).reduce(BigDecimal.ZERO, BigDecimal::add);

        // Edunix's per-enrollment platform fee rides on the monthly slip only (as before).
        if (d.type() == FeeBillingType.MONTHLY) {
            BigDecimal platformFeeRate = platformFeeService.getPerEnrollmentRate();
            AccountingSettings acc = settingsService.getRequiredForPosting();
            if (platformFeeRate.compareTo(BigDecimal.ZERO) > 0 && acc.getPlatformPayableAccountId() != null) {
                specs.add(new LineSpec(null, "Platform Fee (Edunix)", acc.getPlatformPayableAccountId(), platformFeeRate, null));
                total = total.add(platformFeeRate);
            }
        }

        Invoice inv = new Invoice();
        inv.setInvoiceNumber(nextInvoiceNumber(prefix, d.period()));
        inv.setEnrollmentId(e.getId());
        inv.setBillingPeriod(d.period());
        inv.setBillingType(d.type());
        inv.setTitle(d.title());
        inv.setPackageId(d.packageId());
        inv.setExamRoutineId(d.routineId());
        inv.setAcademicYearId(d.academicYearId());
        inv.setIssuedDate(d.issuedDate());
        inv.setDueDate(d.dueDate());
        inv.setTotalAmount(total);
        inv.setPaidAmount(BigDecimal.ZERO);
        inv.setStatus(InvoiceStatus.PENDING);
        inv.setLateFeeRate(d.lateFeeRate());
        inv.setLateFeeUnit(d.lateFeeUnit());
        inv.setLateFeeCategoryId(d.lateFeeCategoryId());
        Invoice saved = invoiceRepo.save(inv);

        for (LineSpec spec : specs) {
            InvoiceLine line = new InvoiceLine();
            line.setInvoiceId(saved.getId());
            line.setFeeCategoryId(spec.feeCategoryId());
            line.setFeeCategoryName(spec.name());
            line.setIncomeLedgerId(spec.incomeLedgerId());
            line.setAmount(spec.amount());
            line.setPackageId(spec.packageId());
            lineRepo.save(line);
        }

        // Accrual journal: Dr AR (total), Cr each income ledger (summed).
        String what = switch (d.type()) {
            case MONTHLY -> "Monthly fee " + saved.getInvoiceNumber() + " — " + d.period().format(DateTimeFormatter.ofPattern("MMM yyyy"));
            default -> (d.title() != null ? d.title() : "Fee") + " — " + saved.getInvoiceNumber();
        };
        JournalEntryRequest jReq = new JournalEntryRequest();
        jReq.setEntryDate(d.issuedDate());
        jReq.setDescription(what + " — enrollment " + e.getId());
        jReq.setReferenceType(JournalReferenceType.INVOICE);
        jReq.setReferenceId(saved.getId());
        List<JournalLineRequest> jLines = new ArrayList<>();
        JournalLineRequest dr = new JournalLineRequest();
        dr.setAccountId(arAccountId);
        dr.setDebit(total);
        dr.setDescription("Accounts Receivable — " + saved.getInvoiceNumber());
        jLines.add(dr);
        Map<Long, BigDecimal> credits = new LinkedHashMap<>();
        for (LineSpec spec : specs) credits.merge(spec.incomeLedgerId(), spec.amount(), BigDecimal::add);
        for (Map.Entry<Long, BigDecimal> c : credits.entrySet()) {
            JournalLineRequest cr = new JournalLineRequest();
            cr.setAccountId(c.getKey());
            cr.setCredit(c.getValue());
            cr.setDescription("Fee income — " + saved.getInvoiceNumber());
            jLines.add(cr);
        }
        jReq.setLines(jLines);
        JournalEntryResponse je = journalService.post(jReq, by);
        saved.setJournalEntryId(je.getId());
        return invoiceRepo.save(saved);
    }

    public enum CreateInvoiceOutcome { CREATED, NO_FEES }

    // ── Helpers ───────────────────────────────────────────────────────────

    private String nextInvoiceNumber(String prefix, LocalDate period) {
        String monthTag = period.format(MONTH_TAG);
        String search = prefix + "-" + monthTag + "-";
        List<String> recent = invoiceRepo.findRecentNumbersByPrefix(search, PageRequest.of(0, 1));
        int next = 1;
        if (!recent.isEmpty()) {
            String last = recent.get(0);
            int dash = last.lastIndexOf('-');
            if (dash > 0 && dash < last.length() - 1) {
                try { next = Integer.parseInt(last.substring(dash + 1)) + 1; }
                catch (NumberFormatException ignored) {}
            }
        }
        return String.format("%s%05d", search, next);
    }

    private InvoiceResponse hydrate(Invoice inv) {
        return hydrate(inv, lateFeeService.amountsByClass());
    }

    private InvoiceResponse hydrate(Invoice inv, Map<Integer, BigDecimal> lateFees) {
        List<InvoiceLineResponse> lineDtos = lineRepo.findByInvoiceId(inv.getId()).stream()
                .map(InvoiceLineResponse::from).toList();
        Enrollment e = enrollmentRepo.findById(inv.getEnrollmentId()).orElse(null);
        return InvoiceResponse.from(inv, e, lineDtos, lateFees);
    }
}
