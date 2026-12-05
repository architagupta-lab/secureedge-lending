package in.secureedge.lending.los.application.api;

import in.secureedge.lending.platform.common.security.UserContext;
import java.util.List;
import java.util.Optional;

/** Read and stage-transition access for other LOS modules (kyc, credit, sanction ...). */
public interface ApplicationApi {

    Optional<ApplicationSummaryDto> findSummary(Long applicationId);

    /** The application if {@code user} may see it (data scope / own-sourced), else LOS-404. */
    ApplicationSummaryDto getVisible(Long applicationId, UserContext user);

    List<ApplicantRef> applicants(Long applicationId);

    /** KYC_PENDING -> KYC_VERIFIED -> DOCS_PENDING. Caller has already checked all KYC rules. */
    void completeKyc(Long applicationId, UserContext user, String remarks);

    List<ApplicantIncome> incomes(Long applicationId);

    /** CREDIT_ASSESSMENT -> UNDERWRITING. Caller has run eligibility + scorecard. */
    void completeCreditAssessment(Long applicationId, UserContext user, String remarks);

    /**
     * Generic guarded transition for later LOS stages (underwriting, sanction ...). Fails with LOS-120 if
     * the application is not in {@code expectedFrom} or the state machine forbids the move. The calling
     * module owns the business rules; this only moves the status, records history and audits.
     */
    void moveStage(Long applicationId, String expectedFrom, String to, String action, String remarks, UserContext user);

    /** DOCS_PENDING -> CREDIT_ASSESSMENT. Caller has already checked mandatory documents. */
    void completeDocuments(Long applicationId, UserContext user, String remarks);

    /**
     * Rejects from the current stage. {@code reasonCode} must be an active REJECTION reason.
     * Publishes ApplicationRejectedEvent.
     */
    void reject(Long applicationId, String reasonCode, String remarks, UserContext user);
}
