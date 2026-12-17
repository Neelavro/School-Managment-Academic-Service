package com.example.academic_service.service;

import com.example.academic_service.region.Words;
import com.example.academic_service.region.Phones;
import com.example.academic_service.region.SchoolZone;
import com.example.academic_service.entity.*;
import com.example.academic_service.entity.Class;
import com.example.academic_service.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Online admission form fee (user, 2026-11-23).
 *
 * The fee comes from the one active fee package for "Online admission form fee" (audience ADMISSION), priced per
 * class — so every school names its fees and accounts its own way and the form still finds its fee. Applicants pay
 * by bKash (QR + number from {@link AdmissionFeeSettings}) and type the TrxID; the office verifies it, which records
 * an Other Income receipt (Dr the settings' account or cash / Cr each fee's income account). An application with
 * a fee can only be approved once its payment is verified.
 */
@Service
@RequiredArgsConstructor
public class AdmissionFeeService {

    private static final String IMAGE_FOLDER = "/var/www/student-service-images/";
    private static final long MAX_QR_BYTES = 2L * 1024 * 1024;

    private final FeePackageRepository packageRepo;
    private final FeeCategoryRepository categoryRepo;
    private final ClassRepository classRepo;
    private final ChartOfAccountRepository coaRepo;
    private final AdmissionFeeSettingsRepository settingsRepo;
    private final AdmissionApplicationRepository applicationRepo;
    private final OtherReceiptService receiptService;

    public record FeeLine(Long feeCategoryId, String name, BigDecimal amount) {}

    public record Quote(Long packageId, String packageName, BigDecimal amount, List<FeeLine> lines) {}

    public Optional<FeePackage> activePackage() {
        return packageRepo.findAll().stream()
                .filter(p -> p.getAudience() == FeePackage.Audience.ADMISSION && Boolean.TRUE.equals(p.getIsActive()))
                .findFirst();
    }

    /** What applying for this class costs; amount 0 = no fee (no active package, or the class isn't priced). */
    @Transactional(readOnly = true)
    public Quote quote(Integer classId) {
        FeePackage p = activePackage().orElse(null);
        if (p == null) return new Quote(null, null, BigDecimal.ZERO, List.of());
        Map<Long, String> names = new HashMap<>();
        categoryRepo.findAll().forEach(c -> names.put(c.getId(), c.getName()));
        List<FeeLine> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (FeePackageLine l : p.getLines()) {
            BigDecimal a = l.amountFor(classId);
            if (a == null || a.signum() <= 0) continue;
            lines.add(new FeeLine(l.getFeeCategoryId(), names.getOrDefault(l.getFeeCategoryId(), "Fee"), a));
            total = total.add(a);
        }
        return new Quote(p.getId(), p.getName(), total, lines);
    }

    /**
     * Public (no login): the form fee per class and how to pay — for the admission form and the school website.
     * {active, packageName, bkashNumber, hasQr, instructions, classes:[{classId, className, amount}]}
     */
    @Transactional(readOnly = true)
    public Map<String, Object> publicInfo() {
        AdmissionFeeSettings s = settings();
        FeePackage p = activePackage().orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("active", p != null);
        out.put("packageName", p != null ? p.getName() : null);
        out.put("bkashNumber", s.getBkashNumber());
        out.put("hasQr", s.getQrFile() != null);
        out.put("instructions", s.getInstructions());
        List<Map<String, Object>> classes = new ArrayList<>();
        if (p != null) {
            classRepo.findAll().stream()
                    .filter(c -> Boolean.TRUE.equals(c.getIsActive()))
                    .sorted(Comparator.comparing((Class c) -> c.getOrderIndex() == null ? Integer.MAX_VALUE : c.getOrderIndex()).thenComparing(Class::getId))
                    .forEach(c -> {
                        BigDecimal amount = quote(c.getId()).amount();
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("classId", c.getId());
                        m.put("className", c.getName());
                        m.put("amount", amount);
                        classes.add(m);
                    });
        }
        out.put("classes", classes);
        return out;
    }

    // ── Settings (Online Admissions → Payment settings) ───────────────────

    public AdmissionFeeSettings settings() {
        return settingsRepo.findById(1).orElseGet(() -> {
            AdmissionFeeSettings s = new AdmissionFeeSettings();
            s.setId(1);
            return s;
        });
    }

    public Map<String, Object> settingsView() {
        AdmissionFeeSettings s = settings();
        ChartOfAccount acc = s.getAccountId() != null ? coaRepo.findById(s.getAccountId()).orElse(null) : null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bkashNumber", s.getBkashNumber());
        out.put("hasQr", s.getQrFile() != null);
        out.put("accountId", s.getAccountId());
        out.put("accountName", acc != null ? acc.getAccountCode() + " — " + acc.getAccountName() : null);
        out.put("instructions", s.getInstructions());
        out.put("packageName", activePackage().map(FeePackage::getName).orElse(null));
        return out;
    }

    @Transactional
    public Map<String, Object> updateSettings(String bkashNumber, Long accountId, String instructions) {
        AdmissionFeeSettings s = settings();
        String number = bkashNumber == null ? null : bkashNumber.trim();
        if (number != null && !number.isEmpty() && !number.matches("[0-9+\\- ]{6,30}")) throw bad(Words.isBd() ? "Enter the bKash number in digits" : "Enter the payment number in digits");
        s.setBkashNumber(number == null || number.isEmpty() ? null : number);
        if (accountId != null) {
            ChartOfAccount a = coaRepo.findById(accountId).orElseThrow(() -> bad("That account no longer exists"));
            if (a.getAccountType() != AccountType.ASSET || Boolean.TRUE.equals(a.getIsGroup())) {
                throw bad("Choose a non-group Asset account (where the money is kept, e.g. " + (Words.isBd() ? "bKash" : "the bank account") + ")");
            }
        }
        s.setAccountId(accountId);
        String text = instructions == null ? null : instructions.trim();
        if (text != null && text.length() > 1000) throw bad("Instructions are too long (1000 characters at most)");
        s.setInstructions(text == null || text.isEmpty() ? null : text);
        s.setUpdatedAt(LocalDateTime.now(SchoolZone.get()));
        settingsRepo.save(s);
        return settingsView();
    }

    @Transactional
    public Map<String, Object> uploadQr(MultipartFile file) {
        if (file == null || file.isEmpty()) throw bad("Choose the QR image");
        if (file.getSize() > MAX_QR_BYTES) throw bad("The QR image must be 2 MB or smaller");
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        String ext = type.equals("image/png") ? ".png" : type.equals("image/jpeg") ? ".jpg" : null;
        if (ext == null) throw bad("The QR image must be a PNG or JPG");
        AdmissionFeeSettings s = settings();
        String name = "admission_qr_" + UUID.randomUUID() + ext;
        try {
            Files.write(Paths.get(IMAGE_FOLDER + name), file.getBytes());
        } catch (IOException e) {
            throw new RuntimeException("Couldn't save the QR image", e);
        }
        String old = s.getQrFile();
        s.setQrFile(name);
        s.setUpdatedAt(LocalDateTime.now(SchoolZone.get()));
        settingsRepo.save(s);
        if (old != null) {
            try {
                Files.deleteIfExists(Paths.get(IMAGE_FOLDER + old));
            } catch (IOException ignored) {
            }
        }
        return settingsView();
    }

    @Transactional
    public Map<String, Object> removeQr() {
        AdmissionFeeSettings s = settings();
        String old = s.getQrFile();
        s.setQrFile(null);
        settingsRepo.save(s);
        if (old != null) {
            try {
                Files.deleteIfExists(Paths.get(IMAGE_FOLDER + old));
            } catch (IOException ignored) {
            }
        }
        return settingsView();
    }

    /** The QR image's bytes, or null. */
    public byte[] qrBytes() {
        String name = settings().getQrFile();
        if (name == null || name.contains("/") || name.contains("..")) return null;
        try {
            return Files.readAllBytes(Paths.get(IMAGE_FOLDER + name));
        } catch (IOException e) {
            return null;
        }
    }

    // ── On submit ──────────────────────────────────────────────────────────

    /** Fills the fee on a new application; with a fee the TrxID and sender number are required. */
    public void applyToNewApplication(AdmissionApplication a, String trxId, String sender) {
        Quote q = quote(a.getClassId());
        if (q.amount().signum() <= 0) {
            a.setFeeAmount(null);
            a.setPaymentStatus(AdmissionApplication.PAY_NONE);
            return;
        }
        String trx = trxId == null ? "" : trxId.trim().toUpperCase();
        if (trx.isEmpty()) throw bad(Phones.paymentRefLabel() + " cannot be empty");
        if (!trx.matches("[A-Z0-9]{6,30}")) throw bad(Phones.paymentRefLabel() + " should be letters and numbers only");
        if (applicationRepo.existsByPaymentTrxIdAndPaymentStatusNot(trx, AdmissionApplication.PAY_REJECTED)) {
            throw bad("This " + Phones.paymentRefLabel() + " was already used on another application");
        }
        String from = sender == null ? "" : sender.trim();
        if (!Phones.isValidMobile(from)) throw bad(Phones.mobileError(Phones.payerNumberLabel()));
        a.setFeeAmount(q.amount());
        a.setFeePackageId(q.packageId());
        a.setPaymentTrxId(trx);
        a.setPaymentSender(from);
        a.setPaymentStatus(AdmissionApplication.PAY_SUBMITTED);
    }

    // ── The office checks the payment ───────────────────────────────────────

    /** The money was found in bKash: record the receipt and mark the payment verified. */
    @Transactional
    public void verify(Long applicationId, String by) {
        AdmissionApplication a = find(applicationId);
        if (a.getFeeAmount() == null || a.getFeeAmount().signum() <= 0) throw bad("This application has no form fee");
        if (AdmissionApplication.PAY_VERIFIED.equals(a.getPaymentStatus())) throw bad("The payment is already verified");
        Quote q = quote(a.getClassId());
        List<FeeLine> lines = q.lines();
        // The package may have changed since; the applicant paid what the form asked then.
        if (lines.isEmpty() || q.amount().compareTo(a.getFeeAmount()) != 0) {
            FeePackage p = a.getFeePackageId() != null ? packageRepo.findById(a.getFeePackageId()).orElse(null) : null;
            Long cat = p != null && !p.getLines().isEmpty() ? p.getLines().get(0).getFeeCategoryId() : null;
            if (cat == null) throw bad("The admission fee package no longer exists, so the fee can't be recorded");
            lines = List.of(new FeeLine(cat, "Admission form fee", a.getFeeAmount()));
        }
        OtherReceiptService.ReceiptResponse r = receiptService.create(new OtherReceiptService.ReceiptRequest(
                a.getApplicantName() + " (application " + a.getApplicationNo() + ")",
                a.getPaymentSender(),
                a.getFeePackageId(),
                null,
                "Online admission form fee · " + (Words.isBd() ? "bKash TrxID " : "payment reference ") + a.getPaymentTrxId(),
                lines.stream().map(l -> new OtherReceiptService.LineRequest(l.feeCategoryId(), l.amount())).toList()),
                by, settings().getAccountId());
        a.setPaymentStatus(AdmissionApplication.PAY_VERIFIED);
        a.setPaymentReceiptId(r.id());
        a.setPaymentNote(null);
        a.setPaymentCheckedBy(by);
        a.setPaymentCheckedAt(LocalDateTime.now(SchoolZone.get()));
        applicationRepo.save(a);
    }

    /** The TrxID wasn't found: the application can't be approved until a payment is verified. */
    @Transactional
    public void reject(Long applicationId, String note, String by) {
        AdmissionApplication a = find(applicationId);
        if (a.getFeeAmount() == null || a.getFeeAmount().signum() <= 0) throw bad("This application has no form fee");
        if (AdmissionApplication.PAY_VERIFIED.equals(a.getPaymentStatus())) {
            throw bad("The payment is verified. Cancel its receipt on Other Income first if it was wrong.");
        }
        a.setPaymentStatus(AdmissionApplication.PAY_REJECTED);
        a.setPaymentNote(note == null || note.isBlank() ? null : note.trim().substring(0, Math.min(note.trim().length(), 500)));
        a.setPaymentCheckedBy(by);
        a.setPaymentCheckedAt(LocalDateTime.now(SchoolZone.get()));
        applicationRepo.save(a);
    }

    /** The applicant paid again (or gave the wrong TrxID): the office types the right one and it goes back to be checked. */
    @Transactional
    public void correctTrx(Long applicationId, String trxId, String sender, String by) {
        AdmissionApplication a = find(applicationId);
        if (a.getFeeAmount() == null || a.getFeeAmount().signum() <= 0) throw bad("This application has no form fee");
        if (AdmissionApplication.PAY_VERIFIED.equals(a.getPaymentStatus())) throw bad("The payment is already verified");
        String trx = trxId == null ? "" : trxId.trim().toUpperCase();
        if (!trx.matches("[A-Z0-9]{6,30}")) throw bad(Phones.paymentRefLabel() + " should be letters and numbers only");
        if (!trx.equals(a.getPaymentTrxId()) && applicationRepo.existsByPaymentTrxIdAndPaymentStatusNot(trx, AdmissionApplication.PAY_REJECTED)) {
            throw bad("This " + Phones.paymentRefLabel() + " was already used on another application");
        }
        a.setPaymentTrxId(trx);
        if (sender != null && !sender.isBlank()) {
            if (!Phones.isValidMobile(sender.trim())) throw bad(Phones.mobileError("The sender number"));
            a.setPaymentSender(sender.trim());
        }
        a.setPaymentStatus(AdmissionApplication.PAY_SUBMITTED);
        a.setPaymentNote(null);
        a.setPaymentCheckedBy(by);
        a.setPaymentCheckedAt(LocalDateTime.now(SchoolZone.get()));
        applicationRepo.save(a);
    }

    /** Approval rule: a fee must be verified first. */
    public void requirePaidBeforeApproval(AdmissionApplication a) {
        if (a.getFeeAmount() != null && a.getFeeAmount().signum() > 0
                && !AdmissionApplication.PAY_VERIFIED.equals(a.getPaymentStatus())) {
            throw bad("Verify the admission form fee payment before approving");
        }
    }

    private AdmissionApplication find(Long id) {
        return applicationRepo.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found"));
    }

    private static ResponseStatusException bad(String m) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, m);
    }
}
