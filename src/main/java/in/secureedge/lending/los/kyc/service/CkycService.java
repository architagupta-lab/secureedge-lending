package in.secureedge.lending.los.kyc.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.application.api.ApplicantRef;
import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.kyc.config.CkycProperties;
import in.secureedge.lending.los.kyc.enums.CheckType;
import in.secureedge.lending.los.kyc.enums.KycOutcome;
import in.secureedge.lending.los.kyc.model.CkycRecord;
import in.secureedge.lending.los.kyc.model.KycVerification;
import in.secureedge.lending.los.kyc.model.NameMatcher;
import in.secureedge.lending.los.kyc.repository.CkycRecordRepository;
import in.secureedge.lending.los.kyc.repository.KycVerificationRepository;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.customer.api.AddressData;
import in.secureedge.lending.platform.customer.api.AddressDto;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerVerificationData;
import in.secureedge.lending.platform.integration.api.CkycPort;
import in.secureedge.lending.platform.integration.api.CkycPort.CkycData;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * CKYC download (task 40). The search is a normal KYC check (type CKYC, automatic on submission); a hit is kept in
 * los_ckyc_record. Downloading needs the customer's consent: the registry sends an OTP to the mobile registered in CKYC,
 * the officer enters it and the record is downloaded, stored encrypted and the CKYC number is linked to the customer.
 * The officer can then copy the record's address to the customer.
 *
 * <p>Wrong-OTP counts and locks are returned as a status, not thrown, so they are saved.
 */
@Service
@RequiredArgsConstructor
public class CkycService {

    private static final String AUDIT_ENTITY = "LOS_KYC";
    private static final String KYC_PENDING = "KYC_PENDING";

    private final CkycPort registry;
    private final ApplicationApi applications;
    private final CustomerApi customers;
    private final CkycRecordRepository records;
    private final KycVerificationRepository verifications;
    private final AuditApi audit;
    private final ObjectMapper json;
    private final CkycProperties props;

    /** @param status OTP_SENT or UNAVAILABLE (registry down / search expired - search again or verify manually) */
    public record OtpRequested(String status, Long recordId, Instant expiresAt, String message) {
    }

    /**
     * @param status DOWNLOADED, DOWNLOADED_REVIEW (downloaded, but something needs the officer: see messages),
     *               OTP_INVALID, LOCKED, EXPIRED or UNAVAILABLE
     */
    public record Downloaded(String status, Integer attemptsLeft, List<String> messages, CkycView record) {
    }

    /** What the officer sees. Personal details only after download. */
    public record CkycView(Long recordId, Long applicantId, String status, String maskedCkycNo, LocalDate kycDate,
            Instant searchedAt, Instant otpExpiresAt, Instant downloadedAt, Details details, String addressAppliedAs) {
    }

    public record Details(String name, String fatherOrSpouseName, String gender, LocalDate dob, String permanentAddress,
            String permanentPincode, String correspondenceAddress, String correspondencePincode, List<String> idDocuments) {
    }

    @Transactional
    public OtpRequested requestDownload(Long applicationId, Long applicantId, boolean consent, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        if (!consent) {
            throw new BusinessException(KycErrors.CKYC_CONSENT, "The customer's consent is needed to download the CKYC record");
        }
        CkycRecord r = latestHit(applicationId, applicantId);
        if (r.getStatus() != CkycRecord.Status.FOUND && r.getStatus() != CkycRecord.Status.OTP_SENT) {
            throw new BusinessException(KycErrors.CKYC_OTP_CLOSED, "The CKYC record is " + r.getStatus()
                    + (r.getStatus() == CkycRecord.Status.FAILED ? ": search CKYC again to retry" : ""));
        }
        CkycPort.OtpRequest otp = registry.requestDownloadOtp(r.getSearchRef(), ref(app, applicantId));
        if (otp.status() != VerificationStatus.VERIFIED) {
            return new OtpRequested("UNAVAILABLE", r.getId(), null, otp.message());
        }
        Instant now = Instant.now();
        r.otpSent(otp.otpTxnRef(), now, now.plus(props.otpTtl()));
        records.flush();
        audit(r, "CKYC_DOWNLOAD_OTP", Map.of("consentAt", now.toString()));
        return new OtpRequested("OTP_SENT", r.getId(), r.getOtpExpiresAt(), null);
    }

    @Transactional
    public Downloaded download(Long applicationId, Long recordId, String otp, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        CkycRecord r = record(applicationId, recordId);
        if (r.getStatus() != CkycRecord.Status.OTP_SENT) {
            throw new BusinessException(KycErrors.CKYC_OTP_CLOSED, "No download OTP is pending for this record ("
                    + r.getStatus() + ")");
        }
        if (r.isOtpExpired(Instant.now())) {
            r.mark(CkycRecord.Status.FOUND); // a new OTP can be requested
            return new Downloaded("EXPIRED", null, List.of("The OTP has expired: request a new one"), view(r));
        }
        CkycPort.DownloadResult d = registry.download(r.getOtpTxnRef(), otp, ref(app, r.getApplicantId()));
        if (d.status() == VerificationStatus.ERROR) {
            return new Downloaded("UNAVAILABLE", props.maxAttempts() - r.getOtpAttempts(), List.of(d.message()), view(r));
        }
        if (d.status() != VerificationStatus.VERIFIED) {
            int used = r.wrongOtp();
            if (used >= props.maxAttempts()) {
                r.mark(CkycRecord.Status.FAILED);
                audit(r, "CKYC_DOWNLOAD_LOCKED", Map.of("attempts", used));
                return new Downloaded("LOCKED", 0, List.of("Wrong OTP too many times: search CKYC again to retry"), view(r));
            }
            return new Downloaded("OTP_INVALID", props.maxAttempts() - used, List.of(d.message()), view(r));
        }
        CkycData data = d.record();
        r.downloaded(toJson(data), data.kycDate(), Instant.now());
        records.flush();

        // check what was downloaded against the application; anything odd goes to the officer as a REVIEW result
        List<String> issues = new ArrayList<>();
        Optional<String> otherCif = customers.linkCkyc(r.getCustomerId(), data.ckycNumber());
        otherCif.ifPresent(cif -> issues.add("This CKYC number already belongs to customer " + cif
                + " - possible duplicate customer, refer to operations"));
        CustomerVerificationData person = customers.findForVerification(r.getCustomerId())
                .orElseThrow(() -> new IllegalStateException("Customer missing " + r.getCustomerId()));
        if (data.dob() != null && person.dob() != null && !data.dob().equals(person.dob())) {
            issues.add("Date of birth in CKYC differs from the application");
        }
        Integer score = NameMatcher.score(person.name(), data.name());
        if (score < 90) {
            issues.add("Name in CKYC (" + data.name() + ") differs from the application (score " + score + ")");
        }
        if (!issues.isEmpty()) {
            KycVerification v = verifications.save(new KycVerification(applicationId, r.getApplicantId(), CheckType.CKYC,
                    "VERIFIED", KycOutcome.REVIEW, score, data.name(), String.join("; ", issues), null, null,
                    r.getSearchRef(), d.apiLogId(), user.userId()));
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("applicationId", applicationId);
            value.put("applicantId", r.getApplicantId());
            value.put("checkType", CheckType.CKYC.name());
            value.put("outcome", KycOutcome.REVIEW.name());
            value.put("reason", "CKYC download differs");
            audit.record(AUDIT_ENTITY, v.getId(), "RUN_CKYC", null, value);
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("ckycNo", r.getMaskedCkycNo());
        value.put("linkedToCustomer", otherCif.isEmpty());
        value.put("issues", issues.size());
        audit(r, "CKYC_DOWNLOADED", value);
        return new Downloaded(issues.isEmpty() ? "DOWNLOADED" : "DOWNLOADED_REVIEW", null, issues, view(r));
    }

    @Transactional(readOnly = true)
    public List<CkycView> list(Long applicationId, UserContext user) {
        applications.getVisible(applicationId, user);
        return records.findByApplicationIdOrderByIdDesc(applicationId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public CkycView get(Long applicationId, Long recordId, UserContext user) {
        applications.getVisible(applicationId, user);
        return view(record(applicationId, recordId));
    }

    /**
     * Copies the downloaded address to the customer: PERMANENT from the record's permanent address, CURRENT from its
     * correspondence address. The usual address rules apply (pincode master, sanction-to-disbursal lock).
     */
    @Transactional
    public AddressDto useAddress(Long applicationId, Long recordId, String type, UserContext user) {
        applications.getVisible(applicationId, user);
        CkycRecord r = record(applicationId, recordId);
        if (r.getStatus() != CkycRecord.Status.DOWNLOADED) {
            throw new BusinessException(KycErrors.CKYC_NOT_DOWNLOADED, "Download the CKYC record first");
        }
        String t = type == null ? "" : type.trim().toUpperCase(java.util.Locale.ROOT);
        if (!"PERMANENT".equals(t) && !"CURRENT".equals(t)) {
            throw new BusinessException("ADDR-101", "CKYC address can be used as the PERMANENT or CURRENT address");
        }
        CkycData data = fromJson(r.getRecordJson());
        CkycPort.Address a = "PERMANENT".equals(t) ? data.permanentAddress() : data.correspondenceAddress();
        if (a == null) {
            throw new BusinessException(KycErrors.CKYC_NOT_DOWNLOADED, "The CKYC record has no " + t.toLowerCase() + " address");
        }
        AddressDto saved = customers.saveAddress(r.getCustomerId(), new AddressData(t, a.line1(), a.line2(), null, a.pincode()),
                "Taken from CKYC record " + r.getMaskedCkycNo());
        r.addressApplied(t);
        records.flush();
        audit(r, "CKYC_ADDRESS_USED", Map.of("type", t, "pincode", a.pincode()));
        return saved;
    }

    // ------------------------------------------------------------------ internals

    private CkycRecord latestHit(Long applicationId, Long applicantId) {
        ApplicantRef applicant = applications.applicants(applicationId).stream()
                .filter(a -> a.applicantId().equals(applicantId)).findFirst()
                .orElseThrow(() -> new BusinessException(KycErrors.UNKNOWN_APPLICANT, "Applicant not on this application"));
        return records.findFirstByApplicationIdAndApplicantIdOrderByIdDesc(applicationId, applicant.applicantId())
                .filter(r -> r.getStatus() != CkycRecord.Status.SUPERSEDED)
                .orElseThrow(() -> new BusinessException(KycErrors.CKYC_NO_HIT,
                        "No CKYC record found for this applicant: run the CKYC search first"));
    }

    private CkycRecord record(Long applicationId, Long recordId) {
        return records.findById(recordId).filter(r -> r.getApplicationId().equals(applicationId))
                .orElseThrow(() -> new NotFoundException(KycErrors.NOT_FOUND, "CKYC record not found"));
    }

    private CkycView view(CkycRecord r) {
        Details details = null;
        if (r.getStatus() == CkycRecord.Status.DOWNLOADED && r.getRecordJson() != null) {
            CkycData d = fromJson(r.getRecordJson());
            details = new Details(d.name(), d.fatherOrSpouseName(), d.gender(), d.dob(), line(d.permanentAddress()),
                    d.permanentAddress() == null ? null : d.permanentAddress().pincode(), line(d.correspondenceAddress()),
                    d.correspondenceAddress() == null ? null : d.correspondenceAddress().pincode(), d.idDocuments());
        }
        return new CkycView(r.getId(), r.getApplicantId(), r.getStatus().name(), r.getMaskedCkycNo(), r.getKycDate(),
                r.getCreatedAt(), r.getStatus() == CkycRecord.Status.OTP_SENT ? r.getOtpExpiresAt() : null, r.getDownloadedAt(),
                details, r.getAddressAppliedAs());
    }

    private static String line(CkycPort.Address a) {
        if (a == null) {
            return null;
        }
        StringBuilder b = new StringBuilder(a.line1());
        for (String part : new String[] {a.line2(), a.city(), a.state()}) {
            if (part != null && !part.isBlank()) {
                b.append(", ").append(part);
            }
        }
        return b.append(" - ").append(a.pincode()).toString();
    }

    private void audit(CkycRecord r, String action, Map<String, Object> extra) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("applicationId", r.getApplicationId());
        value.put("applicantId", r.getApplicantId());
        value.put("ckycRecordId", r.getId());
        value.putAll(extra);
        audit.record(AUDIT_ENTITY, r.getVerificationId(), action, null, value);
    }

    private String toJson(CkycData d) {
        try {
            return json.writeValueAsString(d);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot store the CKYC record", e);
        }
    }

    private CkycData fromJson(String s) {
        try {
            return json.readValue(s, CkycData.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored CKYC record is unreadable", e);
        }
    }

    private static String ref(ApplicationSummaryDto app, Long applicantId) {
        return app.applicationNo() + "/" + applicantId + "/CKYC";
    }

    private static void assertKycStage(ApplicationSummaryDto app) {
        if (!KYC_PENDING.equals(app.status())) {
            throw new BusinessException(KycErrors.WRONG_STAGE,
                    "KYC actions are allowed only while the application is KYC pending (current: " + app.status() + ")");
        }
    }
}
