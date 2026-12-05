package in.secureedge.lending.lms.loanaccount.service;

import in.secureedge.lending.los.predisbursal.api.event.ApplicationReadyForDisbursalEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Creates the loan account when LOS hands over (Blueprint 7.5 reference skeleton). */
@Component
@RequiredArgsConstructor
class HandoffListener {

    private final LoanAccountService loans;

    @ApplicationModuleListener
    void on(ApplicationReadyForDisbursalEvent event) {
        loans.createFromHandoff(event);
    }
}
