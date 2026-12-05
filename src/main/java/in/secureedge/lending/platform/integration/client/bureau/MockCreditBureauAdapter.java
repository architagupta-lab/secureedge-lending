package in.secureedge.lending.platform.integration.client.bureau;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.api.CreditBureauPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.client.PayloadMasker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic credit bureau for dev/UAT until the bank chooses its bureau (Blueprint 15.3).
 * Driven by the 4 PAN digits N (positions 6-9):
 * <pre>
 *   7777        ERROR (bureau down)
 *   8888        NO_HIT (new to credit, no score)
 *   otherwise   score = 650 + N mod 250; N mod 3 active loans, EMI 5000 + (N mod 7) x 1000 each;
 *               max DPD 12m = 60 if N mod 11 = 0, else 30 if N mod 5 = 0, else 0;
 *               enquiries 6m = N mod 4; a SETTLED account when N mod 13 = 0
 * </pre>
 * Also returns a realistic raw JSON so storage, masking and parsing paths are exercised.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.bureau", name = "mode", havingValue = "mock",
        matchIfMissing = true)
class MockCreditBureauAdapter implements CreditBureauPort {

    private static final String SYSTEM = "BUREAU_MOCK";
    private final ApiCallLogger log;
    private final ObjectMapper json;

    MockCreditBureauAdapter(ApiCallLogger log, ObjectMapper json) {
        this.log = log;
        this.json = json;
    }

    @Override
    public BureauReport pullConsumerReport(BureauRequest req) {
        String digits = req.pan().substring(5, 9);
        String request = "{\"pan\":\"" + req.pan() + "\",\"mobile\":\"" + req.mobile() + "\"}";
        String txn = "MOCKBUR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        if ("7777".equals(digits)) {
            Long id = log.log(SYSTEM, "consumer-report", req.referenceId(), 1, PayloadMasker.mask(request), null, 503,
                    "ERROR", "Simulated bureau outage", 40);
            return new BureauReport("MOCK", "ERROR", null, List.of(), 0, null, id, null, "Bureau unavailable");
        }
        if ("8888".equals(digits)) {
            String raw = "{\"txnId\":\"" + txn + "\",\"result\":\"NO_HIT\"}";
            Long id = log.log(SYSTEM, "consumer-report", req.referenceId(), 1, PayloadMasker.mask(request), raw, 200,
                    "NO_HIT", null, 40);
            return new BureauReport("MOCK", "NO_HIT", null, List.of(), 0, txn, id, raw, "New to credit");
        }
        int n = Integer.parseInt(digits);
        int score = 650 + n % 250;
        int dpd = n % 11 == 0 ? 60 : n % 5 == 0 ? 30 : 0;
        List<Account> accounts = new ArrayList<>();
        for (int i = 0; i < n % 3; i++) {
            BigDecimal emi = BigDecimal.valueOf(5000L + (n % 7) * 1000L);
            accounts.add(new Account(i == 0 ? "HDFC BANK" : "BAJAJ FINANCE", i == 0 ? "PERSONAL_LOAN" : "CONSUMER_DURABLE",
                    "ACTIVE", emi, emi.multiply(BigDecimal.valueOf(24)), i == 0 ? dpd : 0, LocalDate.of(2024, 1 + i, 10)));
        }
        accounts.add(new Account("ICICI BANK", "CREDIT_CARD", "CLOSED", BigDecimal.ZERO, BigDecimal.ZERO, 0,
                LocalDate.of(2019, 6, 1)));
        if (n % 13 == 0) {
            accounts.add(new Account("SOME NBFC", "PERSONAL_LOAN", "SETTLED", BigDecimal.ZERO, BigDecimal.ZERO, 90,
                    LocalDate.of(2021, 3, 1)));
        }
        int enquiries = n % 4;
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("txnId", txn);
        raw.put("result", "HIT");
        raw.put("pan", req.pan());
        raw.put("score", score);
        raw.put("accounts", accounts);
        raw.put("enquiriesLast6Months", enquiries);
        String rawJson = write(raw);
        Long id = log.log(SYSTEM, "consumer-report", req.referenceId(), 1, PayloadMasker.mask(request),
                PayloadMasker.mask("{\"txnId\":\"" + txn + "\",\"result\":\"HIT\",\"score\":" + score + "}"), 200, "HIT",
                null, 60);
        return new BureauReport("MOCK", "HIT", score, accounts, enquiries, txn, id, rawJson, null);
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
