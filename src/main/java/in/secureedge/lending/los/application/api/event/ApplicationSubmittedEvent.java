package in.secureedge.lending.los.application.api.event;

/** Published after an application is submitted and moved to KYC_PENDING. Starts the KYC stage. */
public record ApplicationSubmittedEvent(Long applicationId, String applicationNo, String productCode, Long branchId,
        Long primaryCustomerId) {
}
