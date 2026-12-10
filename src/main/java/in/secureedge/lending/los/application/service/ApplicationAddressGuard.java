package in.secureedge.lending.los.application.service;

import in.secureedge.lending.los.application.enums.ApplicationStatus;
import in.secureedge.lending.los.application.repository.LoanApplicationRepository;
import in.secureedge.lending.platform.customer.api.AddressChangeGuard;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 38: between sanction and disbursal the sanction letter, agreement and DP note print the borrower's address and
 * are being accepted / eSigned, so the address of any applicant on such an application cannot change. Before sanction
 * it can (documents are generated at sanction); after disbursal it can (the customer moved - LMS letters follow).
 */
@Component
@RequiredArgsConstructor
class ApplicationAddressGuard implements AddressChangeGuard {

    static final Set<ApplicationStatus> DOCUMENTS_IN_PROGRESS = EnumSet.of(ApplicationStatus.SANCTIONED,
            ApplicationStatus.CUSTOMER_ACCEPTED, ApplicationStatus.DOCUMENTATION, ApplicationStatus.PRE_DISBURSAL_CHECK,
            ApplicationStatus.READY_FOR_DISBURSAL);

    private final LoanApplicationRepository applications;

    @Override
    @Transactional(readOnly = true)
    public Optional<String> blockReason(Long customerId) {
        return applications.findApplicationNosOfApplicant(customerId, DOCUMENTS_IN_PROGRESS).stream().findFirst()
                .map(no -> "Application " + no + " is between sanction and disbursal - its signed documents carry this "
                        + "address. Change it after disbursal, or cancel / re-sanction the application.");
    }
}
