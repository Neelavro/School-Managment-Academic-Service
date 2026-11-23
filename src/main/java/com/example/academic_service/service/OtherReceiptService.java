package com.example.academic_service.service;

import com.example.academic_service.dto.JournalEntryRequest;
import com.example.academic_service.dto.JournalEntryResponse;
import com.example.academic_service.dto.JournalLineRequest;
import com.example.academic_service.entity.*;
import com.example.academic_service.repository.FeeCategoryRepository;
import com.example.academic_service.repository.FeePackageRepository;
import com.example.academic_service.repository.OtherReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Other Income: money from someone who isn't a student, paid on the spot (2026-11-23). */
@Service
@RequiredArgsConstructor
public class OtherReceiptService {

    private final OtherReceiptRepository repo;
    private final FeeCategoryRepository categoryRepo;
    private final FeePackageRepository packageRepo;
    private final AccountingSettingsService settingsService;
    private final JournalEntryService journalService;

    public record LineRequest(Long feeCategoryId, BigDecimal amount) {}

    public record ReceiptRequest(String payerName, String payerPhone, Long packageId, LocalDate receiptDate,
                                 String note, List<LineRequest> lines) {}

    public record LineResponse(Long feeCategoryId, String feeCategoryName, BigDecimal amount) {}

    public record ReceiptResponse(Long id, String receiptNumber, String payerName, String payerPhone, Long packageId,
                                  String packageName, LocalDate receiptDate, BigDecimal totalAmount, String note,
                                  Long journalEntryId, Boolean isCancelled, String receivedBy, List<LineResponse> lines) {}

    @Transactional(readOnly = true)
    public Page<ReceiptResponse> search(LocalDate from, LocalDate to, String search, int page, int size) {
        String q = search == null || search.isBlank() ? null : search.trim();
        Map<Long, String> pkgNames = new HashMap<>();
        packageRepo.findAll().forEach(p -> pkgNames.put(p.getId(), p.getName()));
        return repo.search(from, to, q, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)))
                .map(r -> toResponse(r, pkgNames));
    }

    @Transactional(readOnly = true)
    public ReceiptResponse getOne(Long id) {
        Map<Long, String> pkgNames = new HashMap<>();
        packageRepo.findAll().forEach(p -> pkgNames.put(p.getId(), p.getName()));
        return toResponse(find(id), pkgNames);
    }

    @Transactional
    public ReceiptResponse create(ReceiptRequest req, String by) {
        return create(req, by, null);
    }

    /** debitAccountId: where the money went (e.g. a bKash ledger); null = the Accounting Settings cash account. */
    @Transactional
    public ReceiptResponse create(ReceiptRequest req, String by, Long debitAccountId) {
        if (req == null) throw bad("Nothing to save");
        String payer = req.payerName() == null ? "" : req.payerName().trim();
        if (payer.isEmpty()) throw bad("Enter who paid");
        if (payer.length() > 255) throw bad("The payer's name is too long");
        if (req.packageId() != null) {
            FeePackage p = packageRepo.findById(req.packageId()).orElseThrow(() -> bad("Fee package not found"));
            if (p.getAudience() == FeePackage.Audience.STUDENTS) throw bad("“" + p.getName() + "” is a student package");
        }
        List<LineRequest> lines = req.lines() == null ? List.of() : req.lines();
        if (lines.isEmpty()) throw bad("Add at least one fee");

        Long debit = debitAccountId != null ? debitAccountId : settingsService.getRequiredForCashPayment().getCashAccountId();
        LocalDate date = req.receiptDate() != null ? req.receiptDate() : LateFeeService.today();

        OtherReceipt r = new OtherReceipt();
        r.setPayerName(payer);
        r.setPayerPhone(req.payerPhone() != null && !req.payerPhone().isBlank() ? req.payerPhone().trim() : null);
        r.setPackageId(req.packageId());
        r.setReceiptDate(date);
        r.setNote(req.note() != null && !req.note().isBlank() ? req.note().trim() : null);
        r.setReceivedBy(by);
        BigDecimal total = BigDecimal.ZERO;
        for (LineRequest lr : lines) {
            if (lr == null || lr.feeCategoryId() == null) throw bad("Choose a fee category on every line");
            if (lr.amount() == null || lr.amount().signum() <= 0) throw bad("Every amount must be above 0");
            FeeCategory c = categoryRepo.findById(lr.feeCategoryId()).orElseThrow(() -> bad("A fee category no longer exists"));
            OtherReceiptLine l = new OtherReceiptLine();
            l.setReceipt(r);
            l.setFeeCategoryId(c.getId());
            l.setFeeCategoryName(c.getName());
            l.setIncomeLedgerId(c.getIncomeLedgerId());
            l.setAmount(lr.amount());
            r.getLines().add(l);
            total = total.add(lr.amount());
        }
        r.setTotalAmount(total);
        r.setReceiptNumber(nextNumber(date));
        OtherReceipt saved = repo.save(r);

        JournalEntryRequest j = new JournalEntryRequest();
        j.setEntryDate(date);
        j.setReferenceType(JournalReferenceType.OTHER_RECEIPT);
        j.setReferenceId(saved.getId());
        j.setDescription("Received from " + payer + " — " + saved.getReceiptNumber());
        List<JournalLineRequest> jl = new ArrayList<>();
        JournalLineRequest dr = new JournalLineRequest();
        dr.setAccountId(debit);
        dr.setDebit(total);
        dr.setDescription("Cash received — " + saved.getReceiptNumber());
        jl.add(dr);
        Map<Long, BigDecimal> credits = new LinkedHashMap<>();
        for (OtherReceiptLine l : saved.getLines()) credits.merge(l.getIncomeLedgerId(), l.getAmount(), BigDecimal::add);
        for (Map.Entry<Long, BigDecimal> c : credits.entrySet()) {
            JournalLineRequest cr = new JournalLineRequest();
            cr.setAccountId(c.getKey());
            cr.setCredit(c.getValue());
            cr.setDescription("Income — " + saved.getReceiptNumber());
            jl.add(cr);
        }
        j.setLines(jl);
        JournalEntryResponse je = journalService.post(j, by);
        saved.setJournalEntryId(je.getId());
        return getOneFrom(repo.save(saved));
    }

    /** Cancelling reverses the journal entry; the receipt stays, marked cancelled. */
    @Transactional
    public ReceiptResponse cancel(Long id, String reason, String by) {
        OtherReceipt r = find(id);
        if (Boolean.TRUE.equals(r.getIsCancelled())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This receipt is already cancelled");
        }
        if (r.getJournalEntryId() != null) {
            journalService.reverse(r.getJournalEntryId(), "Receipt " + r.getReceiptNumber() + " cancelled"
                    + (reason != null && !reason.isBlank() ? ": " + reason.trim() : ""), by);
        }
        r.setIsCancelled(true);
        return getOneFrom(repo.save(r));
    }

    private ReceiptResponse getOneFrom(OtherReceipt r) {
        Map<Long, String> pkgNames = new HashMap<>();
        if (r.getPackageId() != null) packageRepo.findById(r.getPackageId()).ifPresent(p -> pkgNames.put(p.getId(), p.getName()));
        return toResponse(r, pkgNames);
    }

    private OtherReceipt find(Long id) {
        return repo.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Receipt not found"));
    }

    private String nextNumber(LocalDate date) {
        String prefix = "RCP-" + date.format(DateTimeFormatter.ofPattern("yyyyMM")) + "-";
        List<String> recent = repo.findRecentNumbers(prefix, PageRequest.of(0, 1));
        int next = 1;
        if (!recent.isEmpty()) {
            try {
                next = Integer.parseInt(recent.get(0).substring(prefix.length())) + 1;
            } catch (NumberFormatException ignored) {
            }
        }
        return String.format("%s%05d", prefix, next);
    }

    private static ReceiptResponse toResponse(OtherReceipt r, Map<Long, String> pkgNames) {
        return new ReceiptResponse(r.getId(), r.getReceiptNumber(), r.getPayerName(), r.getPayerPhone(), r.getPackageId(),
                r.getPackageId() != null ? pkgNames.get(r.getPackageId()) : null, r.getReceiptDate(), r.getTotalAmount(),
                r.getNote(), r.getJournalEntryId(), r.getIsCancelled(), r.getReceivedBy(),
                r.getLines().stream().map(l -> new LineResponse(l.getFeeCategoryId(), l.getFeeCategoryName(), l.getAmount())).toList());
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
