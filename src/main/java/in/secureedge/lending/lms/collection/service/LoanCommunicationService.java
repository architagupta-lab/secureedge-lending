package in.secureedge.lending.lms.collection.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.lms.repayment.api.RepaymentApi;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import in.secureedge.lending.platform.communication.api.CommunicationApi.PreferenceChange;
import in.secureedge.lending.platform.integration.api.PaymentLinkPort;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loan-level communication screen (timeline, preferences, pauses) with branch data scope, and the UPI payment-link
 * callback that posts the receipt (Blueprint 16.4 "UPI link").
 */
@Service
@RequiredArgsConstructor
public class LoanCommunicationService {

    private final LoanAccountApi loans;
    private final CommunicationApi communication;
    private final RepaymentApi repayment;
    private final PaymentLinkPort paymentLinks;
    private final DataScopeService dataScope;
    private final ObjectMapper json;

    @Transactional(readOnly = true)
    public Map<String, Object> view(Long loanId, UserContext user) {
        LoanView l = loan(loanId, user);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("loanNo", l.loanNo());
        out.put("dpd", l.dpd());
        out.putAll(communication.loanView(loanId, l.customerId()));
        return out;
    }

    @Transactional
    public Map<String, Object> preferences(Long loanId, PreferenceChange change, UserContext user) {
        LoanView l = loan(loanId, user);
        return communication.updatePreferences(l.customerId(), change, user.userId());
    }

    @Transactional
    public Map<String, Object> pause(Long loanId, String reason, String remarks, LocalDate until, UserContext user) {
        loan(loanId, user);
        return communication.pause(loanId, reason, remarks, until, user.userId());
    }

    @Transactional
    public void resume(Long loanId, Long pauseId, String resolution, UserContext user) {
        loan(loanId, user);
        communication.resume(loanId, pauseId, resolution, user.userId());
    }

    /**
     * Payment-aggregator callback: {"linkId","status":"SUCCESS|FAILED","amount","utr"}. Idempotent on the link and UTR;
     * the receipt goes through the standard appropriation (mode UPI).
     */
    @Transactional
    public Map<String, Object> paymentLinkCallback(String rawBody, String signature) {
        if (!paymentLinks.verifyCallback(rawBody, signature)) {
            throw new BusinessException("COM-110", "Invalid webhook signature");
        }
        JsonNode b;
        try {
            b = json.readTree(rawBody);
        } catch (Exception e) {
            throw new BusinessException("COM-111", "Malformed webhook body");
        }
        String linkId = b.path("linkId").asText();
        var link = communication.paymentLink(linkId).orElseThrow(() -> new NotFoundException("COM-404", "Unknown payment link"));
        if (!"SUCCESS".equals(b.path("status").asText())) {
            return Map.of("linkId", linkId, "posted", false);
        }
        if ("PAID".equals(link.status())) {
            return Map.of("linkId", linkId, "posted", false, "duplicate", true);
        }
        BigDecimal amount = new BigDecimal(b.path("amount").asText("0"));
        if (amount.signum() <= 0) {
            throw new BusinessException("COM-112", "Payment amount must be positive");
        }
        var r = repayment.receive(link.loanId(), amount, "UPI", null, b.path("utr").asText(), "PLINK-" + linkId,
                UserContext.system());
        communication.paymentLinkPaid(linkId, r.receiptNo());
        return Map.of("linkId", linkId, "posted", true, "receiptNo", r.receiptNo());
    }

    private LoanView loan(Long loanId, UserContext user) {
        LoanView l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }
}
