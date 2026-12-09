package in.secureedge.lending.los.kyc.service;

import in.secureedge.lending.los.application.api.ApplicantRef;
import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.kyc.config.AadhaarOtpProperties;
import in.secureedge.lending.los.kyc.enums.CheckType;
import in.secureedge.lending.los.kyc.enums.KycOutcome;
import in.secureedge.lending.los.kyc.model.AadhaarOtpRequest;
import in.secureedge.lending.los.kyc.model.KycVerification;
import in.secureedge.lending.los.kyc.model.NameMatcher;
import in.secureedge.lending.los.kyc.model.Verhoeff;
import in.secureedge.lending.los.kyc.repository.AadhaarOtpRepository;
import in.secureedge.lending.los.kyc.repository.KycVerificationRepository;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerVerificationData;
import in.secureedge.lending.platform.integration.api.AadhaarPort;
import in.secureedge.lending.platform.integration.api.AadhaarPort.AadhaarResult;
import in.secureedge.lending.platform.integration.api.AadhaarPort.OtpRequest;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Aadhaar OTP eKYC (task 39): request the OTP, then verify it. The Aadhaar number is checked (Verhoeff), sent to the port
 * and forgotten: it is not saved, audited or logged. Only the vendor's OTP transaction id (while pending) and the vendor's
 * reference token (on the verification row) are kept. Customer consent is required and recorded.
 *
 * <p>Failures that must be remembered (wrong-OTP count, lock, a failed or unavailable check) are returned as a result
 * status, not thrown, so they are saved with the request instead of rolling back with it.
 */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(AadhaarOtpProperties.class)
public class AadhaarKycService {

    private static final String AUDIT_ENTITY = "LOS_KYC";
    private static final String KYC_PENDING = "KYC_PENDING";

    private final AadhaarPort aadhaar;
    private final ApplicationApi applications;
    private final CustomerApi customers;
    private final KycVerificationRepository verifications;
    private final AadhaarOtpRepository otps;
    private final KycService kyc;
    private final AuditApi audit;
    private final AadhaarOtpProperties props;

    /** @param status OTP_SENT, FAILED (Aadhaar not usable) or REVIEW (service unavailable: officer verifies manually) */
    public record OtpRequested(String status, Long otpRequestId, Instant expiresAt, String message) {
    }

    /** @param status VERIFIED, OTP_INVALID, LOCKED, EXPIRED, UNAVAILABLE or the check outcome PASSED / REVIEW / FAILED */
    public record OtpVerified(String status, Integer attemptsLeft, Long verificationId, String message) {
    }

    @Transactional
    public OtpRequested requestOtp(Long applicationId, Long applicantId, String aadhaarNumber, boolean consent, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        ApplicantRef applicant = applicant(applicationId, applicantId);
        if (!consent) {
            throw new BusinessException(KycErrors.AADHAAR_CONSENT, "The customer's consent for Aadhaar authentication is required");
        }
        if (!Verhoeff.isValidAadhaar(aadhaarNumber)) {
            throw new BusinessException(KycErrors.AADHAAR_INVALID, "Not a valid Aadhaar number");
        }
        Instant now = Instant.now();
        if (otps.countByApplicantIdAndCreatedAtAfter(applicantId, now.minus(1, ChronoUnit.DAYS)) >= props.maxRequestsPerDay()) {
            throw new BusinessException(KycErrors.AADHAAR_THROTTLED, "Too many Aadhaar OTP requests for this applicant today",
                    HttpStatus.TOO_MANY_REQUESTS);
        }
        CustomerVerificationData person = person(applicant);
        String ref = app.applicationNo() + "/" + applicantId + "/AADHAAR_OTP";
        OtpRequest r = aadhaar.requestOtp(aadhaarNumber, person.name(), ref);
        if (r.status() != VerificationStatus.VERIFIED) {
            KycOutcome outcome = r.status() == VerificationStatus.ERROR ? KycOutcome.REVIEW : KycOutcome.FAILED;
            KycVerification v = verifications.save(new KycVerification(applicationId, applicantId, CheckType.AADHAAR_OTP,
                    r.status().name(), outcome, null, null, r.message(), null, null, null, r.apiLogId(), user.userId()));
            AadhaarOtpRequest failed = new AadhaarOtpRequest(applicationId, applicantId, "-", now, now); // counts toward the daily limit
            failed.mark("FAILED");
            otps.save(failed);
            audit(v, "RUN_AADHAAR_OTP", r.status().name(), outcome.name(), null);
            return new OtpRequested(outcome.name(), null, null, r.message());
        }
        otps.findByApplicantIdAndStatus(applicantId, "PENDING").forEach(o -> o.mark("SUPERSEDED"));
        AadhaarOtpRequest saved = otps.save(new AadhaarOtpRequest(applicationId, applicantId, r.otpTxnRef(), now,
                now.plus(props.ttl())));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("applicationId", applicationId);
        value.put("applicantId", applicantId);
        value.put("consentAt", now.toString());
        audit.record(AUDIT_ENTITY, saved.getId(), "AADHAAR_OTP_REQUESTED", null, value);
        return new OtpRequested("OTP_SENT", saved.getId(), saved.getExpiresAt(), null);
    }

    @Transactional
    public OtpVerified verifyOtp(Long applicationId, Long otpRequestId, String otp, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        AadhaarOtpRequest o = otps.findById(otpRequestId).filter(x -> x.getApplicationId().equals(applicationId))
                .orElseThrow(() -> new NotFoundException(KycErrors.NOT_FOUND, "OTP request not found"));
        if (!o.isPending()) {
            throw new BusinessException(KycErrors.AADHAAR_OTP_CLOSED, "This OTP request is already " + o.getStatus()
                    + ": request a new OTP");
        }
        if (o.isExpired(Instant.now())) {
            o.mark("EXPIRED");
            return new OtpVerified("EXPIRED", null, null, "The OTP has expired: request a new one");
        }
        ApplicantRef applicant = applicant(applicationId, o.getApplicantId());
        String ref = app.applicationNo() + "/" + applicant.applicantId() + "/AADHAAR_OTP";
        AadhaarResult r = aadhaar.verifyOtp(o.getOtpTxnRef(), otp, ref);
        switch (r.status()) {
            case ERROR:
                return new OtpVerified("UNAVAILABLE", props.maxAttempts() - o.getAttempts(), null,
                        "Aadhaar service unavailable: try again, or verify manually");
            case INVALID:
                int used = o.wrongOtp();
                if (used >= props.maxAttempts()) {
                    o.mark("FAILED");
                    KycVerification v = verifications.save(new KycVerification(applicationId, applicant.applicantId(),
                            CheckType.AADHAAR_OTP, "INVALID", KycOutcome.FAILED, null, null, "OTP failed " + used + " times",
                            null, null, null, r.apiLogId(), user.userId()));
                    audit(v, "RUN_AADHAAR_OTP", "INVALID", "FAILED", null);
                    return new OtpVerified("LOCKED", 0, v.getId(), "Wrong OTP too many times: request a new OTP");
                }
                return new OtpVerified("OTP_INVALID", props.maxAttempts() - used, null, r.message());
            case NOT_FOUND:
            case VERIFIED:
            default:
                return record(app, applicant, o, r, user);
        }
    }

    private OtpVerified record(ApplicationSummaryDto app, ApplicantRef applicant, AadhaarOtpRequest o, AadhaarResult r,
            UserContext user) {
        CustomerVerificationData person = person(applicant);
        Integer score = r.status() == VerificationStatus.VERIFIED ? NameMatcher.score(person.name(), r.nameReturned()) : null;
        KycOutcome outcome = kyc.outcome(r.status(), score, CheckType.AADHAAR_OTP);
        String message = r.message();
        if (outcome == KycOutcome.PASSED && r.dob() != null && person.dob() != null && !r.dob().equals(person.dob())) {
            outcome = KycOutcome.REVIEW;
            message = "Date of birth on Aadhaar differs from the application";
        }
        o.mark("VERIFIED");
        KycVerification v = verifications.save(new KycVerification(app.id(), applicant.applicantId(), CheckType.AADHAAR_OTP,
                r.status().name(), outcome, score, r.nameReturned(), message, null, null, r.referenceToken(), r.apiLogId(),
                user.userId()));
        audit(v, "RUN_AADHAAR_OTP", r.status().name(), outcome.name(), score);
        return new OtpVerified(outcome.name(), null, v.getId(), message);
    }

    private void audit(KycVerification v, String action, String providerStatus, String outcome, Integer score) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("applicationId", v.getApplicationId());
        value.put("applicantId", v.getApplicantId());
        value.put("checkType", CheckType.AADHAAR_OTP.name());
        value.put("providerStatus", providerStatus);
        value.put("outcome", outcome);
        value.put("matchScore", score);
        value.put("referenceToken", v.getVendorRef());
        audit.record(AUDIT_ENTITY, v.getId(), action, null, value);
    }

    private ApplicantRef applicant(Long applicationId, Long applicantId) {
        return applications.applicants(applicationId).stream().filter(a -> a.applicantId().equals(applicantId)).findFirst()
                .orElseThrow(() -> new BusinessException(KycErrors.UNKNOWN_APPLICANT, "Applicant not on this application"));
    }

    private CustomerVerificationData person(ApplicantRef applicant) {
        return customers.findForVerification(applicant.customerId())
                .orElseThrow(() -> new IllegalStateException("Customer missing for applicant " + applicant.applicantId()));
    }

    private static void assertKycStage(ApplicationSummaryDto app) {
        if (!KYC_PENDING.equals(app.status())) {
            throw new BusinessException(KycErrors.WRONG_STAGE,
                    "KYC actions are allowed only while the application is KYC pending (current: " + app.status() + ")");
        }
    }
}
