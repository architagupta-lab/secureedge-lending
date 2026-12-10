package in.secureedge.lending.platform.integration.api;

import java.time.LocalDate;

/**
 * Fraud screening by FRMS (a separate product, API only: ADR 0001). The applicant is screened against the fraud / watch
 * lists and the fraud models; FRMS answers with a decision and a case reference, the decision is applied in los.kyc.
 */
public interface FrmsPort {

    /** Screens one person. An adapter never throws for an unreachable FRMS: it answers {@link Decision#ERROR}. */
    FrmsResult screen(FrmsRequest request);

    /** Holds a PAN and a mobile number: never logged ({@code toString} is masked). */
    record FrmsRequest(String referenceId, String name, String pan, LocalDate dob, String mobile) {
        @Override
        public String toString() {
            return "FrmsRequest[" + referenceId + "]";
        }
    }

    /** CLEAR = no match, ALERT = needs a fraud officer's eye, BLOCK = hard hit (do not proceed), ERROR = no answer. */
    enum Decision {
        CLEAR, ALERT, BLOCK, ERROR
    }

    /**
     * @param riskScore 0-100, null if FRMS gave none
     * @param caseRef   FRMS case / screening id, for the fraud team and for disputes
     */
    record FrmsResult(Decision decision, Integer riskScore, String caseRef, Long apiLogId, String message) {
    }
}
