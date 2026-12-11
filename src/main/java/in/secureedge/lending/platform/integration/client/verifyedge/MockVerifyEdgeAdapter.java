package in.secureedge.lending.platform.integration.client.verifyedge;

import in.secureedge.lending.platform.integration.api.CheckResult;
import in.secureedge.lending.platform.integration.api.IdentityVerificationPort;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.client.PayloadMasker;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic Verify Edge stand-in for local/dev/UAT without the vendor (Blueprint 11).
 * Behaviour is driven by the LAST 4 DIGITS of the PAN digits / mobile / account number:
 *
 * <pre>
 *   0000  NOT_FOUND  (PAN does not exist / no UPI / account invalid)
 *   9999  ERROR      (vendor outage: exercise the manual-verification fallback)
 *   1111  VERIFIED, name returned as an initial + surname  -> partial name match
 *   2222  VERIFIED, a different person's name             -> name mismatch
 *   other VERIFIED, exactly the hinted name (upper case)  -> full match
 * </pre>
 * IFSC: invalid format -> INVALID; otherwise a bank name from the first four letters.
 * Every call is still written to int_api_log so the audit trail looks like production.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.verify-edge", name = "mode", havingValue = "mock",
        matchIfMissing = true)
class MockVerifyEdgeAdapter implements IdentityVerificationPort {

    private static final String SYSTEM = "VERIFYEDGE_MOCK";
    private static final Map<String, String> BANKS = Map.of(
            "SBIN", "STATE BANK OF INDIA", "HDFC", "HDFC BANK", "ICIC", "ICICI BANK", "PUNB", "PUNJAB NATIONAL BANK",
            "BARB", "BANK OF BARODA", "UTIB", "AXIS BANK", "CNRB", "CANARA BANK", "SEDG", "SECUREEDGE DEMO BANK");

    private final ApiCallLogger log;

    MockVerifyEdgeAdapter(ApiCallLogger log) {
        this.log = log;
    }

    @Override
    public CheckResult verifyPan(String pan, String nameHint, LocalDate dob, String ref) {
        return respond("pan/verify", ref, "{\"pan\":\"" + pan + "\"}", pan.substring(5, 9), nameHint,
                "PAN not found in the income-tax register");
    }

    @Override
    public CheckResult mobileToUpiName(String mobile, String nameHint, String ref) {
        return respond("upi/mobile-lookup", ref, "{\"mobile\":\"" + mobile + "\"}", last4(mobile), nameHint,
                "No UPI handle linked to this mobile");
    }

    @Override
    public CheckResult verifyBankAccount(String accountNumber, String ifsc, String nameHint, String ref) {
        if (!ifsc.matches("^[A-Z]{4}0[A-Z0-9]{6}$")) {
            return result(VerificationStatus.INVALID, null, "bank-account/verify", ref,
                    "{\"accountNumber\":\"" + accountNumber + "\",\"ifsc\":\"" + ifsc + "\"}", "Invalid IFSC");
        }
        return respond("bank-account/verify", ref,
                "{\"accountNumber\":\"" + accountNumber + "\",\"ifsc\":\"" + ifsc + "\"}", last4(accountNumber),
                nameHint, "Account does not exist or is closed");
    }

    @Override
    public CheckResult lookupIfsc(String ifsc, String ref) {
        String req = "{\"ifsc\":\"" + ifsc + "\"}";
        if (ifsc == null || !ifsc.matches("^[A-Z]{4}0[A-Z0-9]{6}$")) {
            return result(VerificationStatus.INVALID, null, "ifsc/lookup", ref, req, "Invalid IFSC format");
        }
        String bank = BANKS.getOrDefault(ifsc.substring(0, 4), "TEST BANK");
        return result(VerificationStatus.VERIFIED, bank + " - BRANCH " + ifsc.substring(5), "ifsc/lookup", ref, req,
                null);
    }

    /**
     * Cheque OCR stand-in. It reads markers from the image bytes if present ({@code ACCT=<digits>}, {@code IFSC=<code>},
     * {@code NAME=<name>;}), otherwise it returns account 50100012345678, IFSC HDFC0001234 and the hinted name. The LAST 4
     * DIGITS of the account pick the outcome like the other checks: 0000 cheque not readable, 9999 outage, 1111 initial +
     * surname, 2222 a different person.
     */
    @Override
    public ChequeOcrResult ocrCheque(byte[] image, String contentType, String nameHint, String ref) {
        String text = new String(image, java.nio.charset.StandardCharsets.ISO_8859_1);
        String account = marker(text, "ACCT=([0-9]+)", "50100012345678");
        String ifsc = marker(text, "IFSC=([A-Za-z0-9]+)", "HDFC0001234").toUpperCase(Locale.ROOT);
        String name = nameHint == null ? "UNKNOWN" : nameHint.trim().toUpperCase(Locale.ROOT);
        name = marker(text, "NAME=([A-Za-z ]+)", name).trim().toUpperCase(Locale.ROOT);
        String request = "{\"image\":\"<" + image.length + " bytes>\",\"contentType\":\"" + contentType + "\"}";
        String endpoint = "/execute/document-ocr/cheque";
        switch (last4(account)) {
            case "0000" -> {
                Long id = log.log(SYSTEM, endpoint, ref, 1, request, "{\"status\":\"NOT_FOUND\"}", 200, "NOT_FOUND",
                        "Cheque not readable", 25);
                return new ChequeOcrResult(VerificationStatus.NOT_FOUND, null, null, null, null, null, id,
                        "The cheque could not be read: upload a clearer image");
            }
            case "9999" -> {
                Long id = log.log(SYSTEM, endpoint, ref, 1, request, null, 503, "ERROR", "Simulated vendor outage", 30);
                return new ChequeOcrResult(VerificationStatus.ERROR, null, null, null, null, null, id,
                        "Verification service unavailable");
            }
            case "1111" -> name = initialPlusSurname(name);
            case "2222" -> name = "SURESH PRASAD SINGH";
            default -> {
            }
        }
        String vendorRef = "MOCK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String response = "{\"status\":\"VERIFIED\",\"accountNumber\":\"" + account + "\",\"ifsc\":\"" + ifsc
                + "\",\"accountHolderName\":\"" + name + "\",\"txnId\":\"" + vendorRef + "\"}";
        Long id = log.log(SYSTEM, endpoint, ref, 1, request, PayloadMasker.mask(response), 200, "VERIFIED", null, 25);
        return new ChequeOcrResult(VerificationStatus.VERIFIED, account, ifsc, name, "000123", vendorRef, id, null);
    }

    private static String marker(String text, String regex, String fallback) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(text);
        return m.find() ? m.group(1) : fallback;
    }

    private CheckResult respond(String endpoint, String ref, String request, String key, String nameHint,
            String notFoundMessage) {
        String name = nameHint == null ? "UNKNOWN" : nameHint.trim().toUpperCase(Locale.ROOT);
        return switch (key) {
            case "0000" -> result(VerificationStatus.NOT_FOUND, null, endpoint, ref, request, notFoundMessage);
            case "9999" -> {
                log.log(SYSTEM, endpoint, ref, 1, PayloadMasker.mask(request), null, 503, "ERROR",
                        "Simulated vendor outage", 30);
                yield new CheckResult(VerificationStatus.ERROR, null, null, null,
                        "Verification service unavailable");
            }
            case "1111" -> result(VerificationStatus.VERIFIED, initialPlusSurname(name), endpoint, ref, request, null);
            case "2222" -> result(VerificationStatus.VERIFIED, "SURESH PRASAD SINGH", endpoint, ref, request, null);
            default -> result(VerificationStatus.VERIFIED, name, endpoint, ref, request, null);
        };
    }

    private CheckResult result(VerificationStatus status, String name, String endpoint, String ref, String request,
            String message) {
        String vendorRef = "MOCK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String response = "{\"status\":\"" + status + "\",\"name\":" + (name == null ? "null" : "\"" + name + "\"")
                + ",\"txnId\":\"" + vendorRef + "\"}";
        Long logId = log.log(SYSTEM, endpoint, ref, 1, PayloadMasker.mask(request), response, 200, status.name(),
                message, 25);
        return new CheckResult(status, name, vendorRef, logId, message);
    }

    private static String initialPlusSurname(String name) {
        String[] parts = name.split("\\s+");
        return parts.length < 2 ? name : parts[0].charAt(0) + " " + parts[parts.length - 1];
    }

    private static String last4(String v) {
        return v.length() < 4 ? v : v.substring(v.length() - 4);
    }
}
