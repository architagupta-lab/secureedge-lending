package in.secureedge.lending.platform.integration.client.ckyc;

import in.secureedge.lending.platform.integration.api.CkycPort;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic CKYC stand-in for dev / UAT (the bank has no CERSAI access yet). Driven by the 4 DIGITS of the PAN
 * (AAAAA<b>9999</b>A): 0000 not in CKYC, 9999 registry outage, 1111 name is an initial + surname (partial match),
 * 2222 a different person, 3333 found but the registry's date of birth differs; anything else the hinted name.
 * The download OTP is always 123456. The record's address is in Patna (pincode 800001) unless the PAN digits end in 5
 * (Gaya, 823001) or 7 (Bengaluru 560001 - not in the demo pincode master).
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.ckyc", name = "mode", havingValue = "mock", matchIfMissing = true)
class MockCkycAdapter implements CkycPort {

    static final String OTP = "123456";
    private static final String SYSTEM = "CKYC_MOCK";

    private final ApiCallLogger log;
    /** search ref / otp txn -> the record the "registry" holds. */
    private final Map<String, CkycData> hits = new ConcurrentHashMap<>();
    private final Map<String, String> otpToSearch = new ConcurrentHashMap<>();

    MockCkycAdapter(ApiCallLogger log) {
        this.log = log;
    }

    @Override
    public SearchResult search(String pan, LocalDate dob, String nameHint, String ref) {
        String digits = pan == null || pan.length() != 10 ? "" : pan.substring(5, 9);
        String request = "{\"pan\":\"" + (pan == null ? "" : "XXXXXX" + pan.substring(Math.max(0, pan.length() - 4)))
                + "\",\"dob\":\"" + dob + "\"}";
        if ("0000".equals(digits)) {
            Long id = log.log(SYSTEM, "ckyc/search", ref, 1, request, "{\"status\":\"NOT_FOUND\"}", 200, "NOT_FOUND",
                    "No CKYC record", 25);
            return new SearchResult(VerificationStatus.NOT_FOUND, null, null, null, null, id, "No CKYC record for this PAN");
        }
        if ("9999".equals(digits)) {
            Long id = log.log(SYSTEM, "ckyc/search", ref, 1, request, null, 503, "ERROR", "Simulated CKYC outage", 40);
            return new SearchResult(VerificationStatus.ERROR, null, null, null, null, id, "CKYC registry unavailable");
        }
        String hint = nameHint == null ? "UNKNOWN PERSON" : nameHint.trim().toUpperCase(Locale.ROOT);
        String name = switch (digits) {
            case "1111" -> hint.charAt(0) + " " + hint.substring(hint.lastIndexOf(' ') + 1);
            case "2222" -> "SURESH PRASAD SINGH";
            default -> hint;
        };
        String ckycNo = "5" + String.format("%013d", Math.abs((long) (pan + "ckyc").hashCode()) % 10_000_000_000_000L);
        LocalDate recordDob = "3333".equals(digits) && dob != null ? dob.minusYears(1) : dob;
        String lastDigit = digits.isEmpty() ? "" : digits.substring(3);
        Address address = switch (lastDigit) {
            case "5" -> new Address("Village Pipra, Ward 4", "Near Shiv Mandir", "Gaya", "Gaya", "Bihar", "823001");
            case "7" -> new Address("14 MG Road", null, "Bengaluru", "Bengaluru Urban", "Karnataka", "560001");
            default -> new Address("22 Boring Road", "Near Patna Women's College", "Patna", "Patna", "Bihar", "800001");
        };
        LocalDate kycDate = LocalDate.of(2021, 4, 12);
        String searchRef = "CKS-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(Locale.ROOT);
        hits.put(searchRef, new CkycData(ckycNo, name, "RAM PRASAD " + name.substring(name.lastIndexOf(' ') + 1),
                "M", recordDob, address, address, List.of("PAN", "AADHAAR (masked)", "PHOTOGRAPH"), kycDate));
        String masked = "XXXXXXXXXX" + ckycNo.substring(10);
        Long id = log.log(SYSTEM, "ckyc/search", ref, 1, request, "{\"status\":\"FOUND\",\"ckycNo\":\"" + masked + "\"}", 200,
                "VERIFIED", null, 30);
        return new SearchResult(VerificationStatus.VERIFIED, searchRef, masked, name, kycDate, id, null);
    }

    @Override
    public OtpRequest requestDownloadOtp(String searchRef, String ref) {
        if (!hits.containsKey(searchRef)) {
            Long id = log.log(SYSTEM, "ckyc/download/otp", ref, 1, "{\"searchRef\":\"" + searchRef + "\"}", null, 200, "INVALID",
                    "Unknown search reference", 10);
            return new OtpRequest(VerificationStatus.INVALID, null, id, "Search has expired: search CKYC again");
        }
        String txn = "CKO-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(Locale.ROOT);
        otpToSearch.put(txn, searchRef);
        Long id = log.log(SYSTEM, "ckyc/download/otp", ref, 1, "{\"searchRef\":\"" + searchRef + "\"}",
                "{\"status\":\"OTP_SENT\",\"txnId\":\"" + txn + "\"}", 200, "VERIFIED", null, 15);
        return new OtpRequest(VerificationStatus.VERIFIED, txn, id, null);
    }

    @Override
    public DownloadResult download(String otpTxnRef, String otp, String ref) {
        String searchRef = otpToSearch.get(otpTxnRef);
        if (searchRef == null) {
            Long id = log.log(SYSTEM, "ckyc/download", ref, 1, "{\"otp\":\"XXXXXX\"}", null, 200, "INVALID", "Unknown transaction", 10);
            return new DownloadResult(VerificationStatus.INVALID, null, id, "OTP transaction expired or unknown");
        }
        if (!OTP.equals(otp)) {
            Long id = log.log(SYSTEM, "ckyc/download", ref, 1, "{\"otp\":\"XXXXXX\"}", "{\"status\":\"INVALID\"}", 200, "INVALID",
                    "Wrong OTP", 10);
            return new DownloadResult(VerificationStatus.INVALID, null, id, "Wrong OTP");
        }
        otpToSearch.remove(otpTxnRef);
        Long id = log.log(SYSTEM, "ckyc/download", ref, 1, "{\"otp\":\"XXXXXX\"}", "{\"status\":\"DOWNLOADED\"}", 200, "VERIFIED",
                null, 45);
        return new DownloadResult(VerificationStatus.VERIFIED, hits.get(searchRef), id, null);
    }
}
