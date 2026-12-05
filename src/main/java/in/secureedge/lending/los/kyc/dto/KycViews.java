package in.secureedge.lending.los.kyc.dto;

import java.time.Instant;
import java.util.List;

/** Read models for the KYC panel. Account numbers are masked. */
public final class KycViews {

    private KycViews() {
    }

    public record Summary(Long applicationId, String applicationStatus, boolean kycStage, List<ApplicantKyc> applicants,
            boolean allRequiredPassed, Actions actions) {
    }

    public record ApplicantKyc(Long applicantId, String name, String role, List<CheckRow> checks) {
    }

    /** state: NOT_RUN, PASSED, REVIEW, FAILED (effective, after any officer decision). */
    public record CheckRow(String checkType, boolean required, String state, Attempt latest, int attempts) {
    }

    public record Attempt(Long verificationId, String providerStatus, String outcome, Integer matchScore,
            String nameReturned, String message, String accountMasked, String ifsc, String vendorRef, Long runBy,
            Instant at, String decision, Long decidedBy, String decidedByName, String decisionRemarks,
            boolean overridable) {
    }

    public record Actions(boolean canRun, boolean canDecide, boolean canComplete, boolean canReject) {
    }
}
