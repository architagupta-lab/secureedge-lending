package in.secureedge.lending.los.application.enums;

import java.util.EnumSet;
import java.util.Set;

/** LOS application status (Blueprint 4.2). */
public enum ApplicationStatus {
    DRAFT, SUBMITTED, KYC_PENDING, KYC_VERIFIED, DOCS_PENDING,
    CREDIT_ASSESSMENT, UNDERWRITING, DEVIATION_APPROVAL,
    PENDING_SANCTION, QUERY_RAISED, SANCTIONED, REJECTED,
    CUSTOMER_ACCEPTED, DOCUMENTATION, PRE_DISBURSAL_CHECK,
    READY_FOR_DISBURSAL, DISBURSED, CANCELLED, EXPIRED;

    private static final Set<ApplicationStatus> FINAL = EnumSet.of(REJECTED, DISBURSED, CANCELLED, EXPIRED);

    public boolean isFinal() {
        return FINAL.contains(this);
    }

    public static Set<ApplicationStatus> finalStatuses() {
        return EnumSet.copyOf(FINAL);
    }
}
