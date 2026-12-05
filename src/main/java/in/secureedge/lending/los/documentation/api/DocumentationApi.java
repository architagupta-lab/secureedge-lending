package in.secureedge.lending.los.documentation.api;

import java.time.Instant;

public interface DocumentationApi {

    /** Documentation facts for the pre-disbursal checklist. */
    Status status(Long applicationId);

    record Status(boolean kfsAccepted, Instant kfsAcceptedAt, boolean agreementSigned, boolean mandateActive,
            String mandateType, String umrn) {
    }
}
