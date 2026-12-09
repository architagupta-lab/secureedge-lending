package in.secureedge.lending.lms.charges.service;

import in.secureedge.lending.lms.charges.api.ChargeApi;
import in.secureedge.lending.lms.charges.model.Charge;
import in.secureedge.lending.lms.charges.repository.ChargeRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.common.finance.FeeCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.product.api.ProductApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Charge levy / settlement + EOD #5 PenalChargeJob. */
@Service
@RequiredArgsConstructor
public class ChargeService implements ChargeApi, EodJob {

    private final ChargeRepository charges;
    private final LoanAccountApi loans;
    private final ProductApi products;
    private final AuditApi audit;

    @Value("${secureedge.sanction.gst-percent:18}")
    private BigDecimal gstPercent;

    @Override
    @Transactional
    public Optional<Long> levy(Long loanId, String productCode, String chargeCode, String dedupKey, BigDecimal base,
            LocalDate valueDate) {
        if (charges.existsByDedupKey(dedupKey)) {
            return Optional.empty(); // idempotent (EOD re-run, duplicate bounce file)
        }
        var cfg = products.findCharge(productCode, chargeCode);
        if (cfg.isEmpty()) {
            return Optional.empty();
        }
        var c = cfg.get();
        var fee = FeeCalculator.charge(c.calcType(), c.value(), Money.of(base), c.minAmount(), c.maxAmount(),
                c.gstApplicable(), gstPercent);
        Charge saved = charges.save(new Charge(loanId, chargeCode, dedupKey, fee.amount().amount(), fee.gst().amount(), valueDate));
        loans.bookCharge(loanId, String.valueOf(saved.getId()), chargeCode, saved.getAmount(), saved.getGst(), valueDate);
        audit.record("LMS_CHARGE", saved.getId(), "LEVIED", null, Map.of("loanId", loanId, "code", chargeCode,
                "amount", saved.getAmount(), "gst", saved.getGst(), "key", dedupKey));
        return Optional.of(saved.getId());
    }

    @Override
    @Transactional
    public List<Long> levyAt(String levyPoint, Long loanId, String productCode, String dedupPrefix, BigDecimal base,
            LocalDate valueDate) {
        List<Long> ids = new java.util.ArrayList<>();
        for (String code : products.chargeCodesAt(levyPoint)) {
            levy(loanId, productCode, code, dedupPrefix + ":" + code, base, valueDate).ifPresent(ids::add);
        }
        return ids;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Quote> quote(String productCode, String chargeCode, BigDecimal base) {
        return products.findCharge(productCode, chargeCode).map(c -> {
            var fee = FeeCalculator.charge(c.calcType(), c.value(), Money.of(base == null ? BigDecimal.ZERO : base),
                    c.minAmount(), c.maxAmount(), c.gstApplicable(), gstPercent);
            return new Quote(c.calcType(), fee.amount().amount(), fee.gst().amount());
        });
    }

    @Override
    @Transactional(readOnly = true)
    public List<OpenCharge> open(Long loanId) {
        return charges.findByLoanAccountIdOrderByLeviedOnAscIdAsc(loanId).stream()
                .filter(c -> "DUE".equals(c.getStatus()) && c.outstanding().signum() > 0)
                .map(c -> new OpenCharge(c.getId(), c.getChargeCode(), c.getLeviedOn(), c.outstanding())).toList();
    }

    @Override
    @Transactional
    public void writeOffOpen(Long loanId) {
        charges.findByLoanAccountIdOrderByLeviedOnAscIdAsc(loanId).stream().filter(c -> "DUE".equals(c.getStatus())).forEach(Charge::waive);
    }

    @Override
    @Transactional
    public void pay(Long chargeId, BigDecimal amount) {
        charges.findById(chargeId).orElseThrow().pay(amount);
    }

    @Override
    @Transactional
    public void unpay(Long chargeId, BigDecimal amount) {
        charges.findById(chargeId).orElseThrow().unpay(amount);
    }

    @Override
    @Transactional
    public PenalReassessment reassessPenal(Long loanId, java.util.Map<Integer, LocalDate> clearedOn, LocalDate today,
            String reason) {
        List<Long> cancelled = new java.util.ArrayList<>();
        List<Long> review = new java.util.ArrayList<>();
        String prefix = "PENAL:" + loanId + ":";
        for (Charge c : charges.findByLoanAccountIdOrderByLeviedOnAscIdAsc(loanId)) {
            if (!c.getDedupKey().startsWith(prefix) || "WAIVED".equals(c.getStatus())) {
                continue;
            }
            LocalDate cleared = clearedOn.get(Integer.parseInt(c.getDedupKey().substring(prefix.length())));
            if (cleared == null || cleared.isAfter(c.getLeviedOn())) {
                continue; // instalment was still unpaid on the levy date: the charge stands
            }
            if (c.getPaid().signum() != 0) {
                review.add(c.getId());
                continue;
            }
            loans.bookWaiver(loanId, "CANCEL-" + c.getId(), c.getChargeCode(), c.getAmount(), c.getGst(), today);
            c.cancel();
            audit.record("LMS_CHARGE", c.getId(), "CANCELLED", Map.of("status", "DUE"), Map.of("status", "WAIVED", "reason",
                    reason == null ? "Backdated receipt cleared the instalment on " + cleared : reason));
            cancelled.add(c.getId());
        }
        return new PenalReassessment(cancelled, review);
    }

    // ------------------------------------------------------------------ EOD #5 PenalChargeJob

    @Override
    public int order() {
        return 50;
    }

    @Override
    public String name() {
        return "PenalChargeJob";
    }

    @Override
    public List<Long> items(LocalDate businessDate) {
        return loans.servicedLoanIds();
    }

    /** Late-payment charge once per instalment, on the first day it is overdue (due date + 1). */
    @Override
    @Transactional
    public void process(Long loanId, LocalDate businessDate) {
        var loan = loans.find(loanId).orElseThrow();
        for (var d : loans.openDues(loanId)) {
            if (d.dueDate().isBefore(businessDate)) {
                BigDecimal overdue = d.interestOutstanding().add(d.principalOutstanding());
                levy(loanId, loan.productCode(), "PENAL_CHARGE", "PENAL:" + loanId + ":" + d.installmentNo(), overdue,
                        businessDate);
            }
        }
    }
}
