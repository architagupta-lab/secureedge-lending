package in.secureedge.lending.platform.integration.client.cbs;

import in.secureedge.lending.platform.integration.api.CbsPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.client.PayloadMasker;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Development CBS. Idempotent on reference (same UTR for a repeated reference, like a real CBS with
 * de-duplication). {@link #failNext(int)} makes the next N calls fail with a timeout - used by tests to
 * exercise the outbox retry.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.cbs", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCbsAdapter implements CbsPort {

    private final ApiCallLogger log;
    private final Map<String, String> byReference = new ConcurrentHashMap<>();
    private final AtomicInteger failures = new AtomicInteger();

    MockCbsAdapter(ApiCallLogger log) {
        this.log = log;
    }

    public void failNext(int n) {
        failures.set(n);
    }

    @Override
    public String ensureLoanAccount(String loanNo, String customerCif, String productCode, BigDecimal amount) {
        maybeFail("account/open", loanNo);
        return byReference.computeIfAbsent("ACC:" + loanNo, k -> {
            String acc = "9" + String.format("%013d", Math.floorMod(loanNo.hashCode(), 1_000_000_000_0L));
            log.log("CBS_MOCK", "account/open", loanNo, 1, "{\"loanNo\":\"" + loanNo + "\"}", "{\"account\":\"" + acc + "\"}",
                    200, "OK", null, 30);
            return acc;
        });
    }

    @Override
    public String postJournal(String batchRef, java.time.LocalDate valueDate, java.util.List<GlLine> lines) {
        maybeFail("gl/post", batchRef);
        BigDecimal dr = lines.stream().filter(l -> "DR".equals(l.drCr())).map(GlLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cr = lines.stream().filter(l -> "CR".equals(l.drCr())).map(GlLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (dr.compareTo(cr) != 0) {
            throw new IllegalArgumentException("CBS rejected unbalanced batch " + batchRef);
        }
        return byReference.computeIfAbsent("GL:" + batchRef, k -> {
            String ref = "JV" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
            log.log("CBS_MOCK", "gl/post", batchRef, 1, "{\"lines\":" + lines.size() + ",\"total\":" + dr + "}",
                    "{\"ref\":\"" + ref + "\"}", 200, "OK", null, 50);
            return ref;
        });
    }

    @Override
    public String disburse(String cbsLoanAccount, BigDecimal amount, String beneficiaryAccount, String ifsc, String mode,
            String reference) {
        maybeFail("disburse", reference);
        return byReference.computeIfAbsent("DSB:" + reference, k -> {
            String utr = "CBS" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase();
            log.log("CBS_MOCK", "disburse", reference, 1, PayloadMasker.mask("{\"accountNumber\":\"" + beneficiaryAccount
                    + "\",\"ifsc\":\"" + ifsc + "\",\"amount\":" + amount + ",\"mode\":\"" + mode + "\"}"),
                    "{\"utr\":\"" + utr + "\"}", 200, "OK", null, 40);
            return utr;
        });
    }

    private void maybeFail(String endpoint, String ref) {
        if (failures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            log.log("CBS_MOCK", endpoint, ref, 1, null, null, 504, "ERROR", "Simulated CBS timeout", 30000);
            throw new IllegalStateException("CBS timeout (simulated)");
        }
    }
}
