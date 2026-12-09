package in.secureedge.lending.platform.integration.client.aadhaar;

import in.secureedge.lending.platform.integration.api.AadhaarPort;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.integration.client.PayloadMasker;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic Aadhaar OTP stand-in for dev / UAT (the KUA/ASA licence is not in place yet). Driven by the LAST 4 DIGITS of
 * the Aadhaar number: 0000 not linked to a mobile, 9999 UIDAI outage, 1111 name is an initial + surname (partial match),
 * 2222 a different person, anything else the hinted name. The OTP is always 123456; any other OTP is wrong.
 * The date of birth is not known to the mock: it returns null, so the date-of-birth comparison is skipped.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.aadhaar", name = "mode", havingValue = "mock", matchIfMissing = true)
class MockAadhaarAdapter implements AadhaarPort {

    static final String OTP = "123456";
    private static final String SYSTEM = "AADHAAR_MOCK";

    private final ApiCallLogger log;
    /** otp txn ref -> name the "register" holds for that Aadhaar. */
    private final Map<String, String> pending = new ConcurrentHashMap<>();

    MockAadhaarAdapter(ApiCallLogger log) {
        this.log = log;
    }

    @Override
    public OtpRequest requestOtp(String aadhaarNumber, String nameHint, String ref) {
        String last4 = aadhaarNumber == null || aadhaarNumber.length() < 4 ? "" : aadhaarNumber.substring(aadhaarNumber.length() - 4);
        String request = PayloadMasker.mask("{\"aadhaarNumber\":\"" + aadhaarNumber + "\"}");
        switch (last4) {
            case "0000" -> {
                Long id = log.log(SYSTEM, "aadhaar/otp/request", ref, 1, request, "{\"status\":\"NOT_FOUND\"}", 200, "NOT_FOUND",
                        "No mobile linked to this Aadhaar", 20);
                return new OtpRequest(VerificationStatus.NOT_FOUND, null, id, "No mobile number is linked to this Aadhaar");
            }
            case "9999" -> {
                Long id = log.log(SYSTEM, "aadhaar/otp/request", ref, 1, request, null, 503, "ERROR", "Simulated UIDAI outage", 30);
                return new OtpRequest(VerificationStatus.ERROR, null, id, "Aadhaar service unavailable");
            }
            default -> {
                String txn = "AOTP-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(Locale.ROOT);
                String name = nameHint == null ? "UNKNOWN" : nameHint.trim().toUpperCase(Locale.ROOT);
                pending.put(txn, switch (last4) {
                    case "1111" -> name.substring(0, 1) + " " + name.substring(name.lastIndexOf(' ') + 1);
                    case "2222" -> "SURESH PRASAD SINGH";
                    default -> name;
                });
                Long id = log.log(SYSTEM, "aadhaar/otp/request", ref, 1, request, "{\"status\":\"OTP_SENT\",\"txnId\":\"" + txn + "\"}",
                        200, "VERIFIED", null, 20);
                return new OtpRequest(VerificationStatus.VERIFIED, txn, id, null);
            }
        }
    }

    @Override
    public AadhaarResult verifyOtp(String otpTxnRef, String otp, String ref) {
        String name = pending.get(otpTxnRef);
        if (name == null) {
            Long id = log.log(SYSTEM, "aadhaar/otp/verify", ref, 1, "{\"otp\":\"XXXXXX\"}", null, 200, "INVALID", "Unknown transaction", 10);
            return new AadhaarResult(VerificationStatus.INVALID, null, null, null, id, "OTP transaction expired or unknown");
        }
        if (!OTP.equals(otp)) {
            Long id = log.log(SYSTEM, "aadhaar/otp/verify", ref, 1, "{\"otp\":\"XXXXXX\"}", "{\"status\":\"INVALID\"}", 200, "INVALID",
                    "Wrong OTP", 10);
            return new AadhaarResult(VerificationStatus.INVALID, null, null, null, id, "Wrong OTP");
        }
        pending.remove(otpTxnRef);
        String token = "AREF-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(Locale.ROOT);
        Long id = log.log(SYSTEM, "aadhaar/otp/verify", ref, 1, "{\"otp\":\"XXXXXX\"}", "{\"status\":\"VERIFIED\",\"token\":\"" + token + "\"}",
                200, "VERIFIED", null, 15);
        return new AadhaarResult(VerificationStatus.VERIFIED, name, null, token, id, null);
    }
}
