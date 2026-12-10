package in.secureedge.lending.los.documentation.api;

import java.time.Instant;

public interface DocumentationApi {

    /** Documentation facts for the pre-disbursal checklist. */
    Status status(Long applicationId);

    /** @param dpNoteSigned the DP note was part of the eSigned pack (sets generated before task 36 have no DP note) */
    record Status(boolean kfsAccepted, Instant kfsAcceptedAt, boolean agreementSigned, boolean dpNoteSigned,
            boolean mandateActive, String mandateType, String umrn) {
    }
}
