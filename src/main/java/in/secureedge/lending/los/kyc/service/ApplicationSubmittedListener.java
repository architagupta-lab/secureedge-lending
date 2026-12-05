package in.secureedge.lending.los.kyc.service;

import in.secureedge.lending.los.application.api.event.ApplicationSubmittedEvent;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Starts KYC automatically: after an application is submitted (and committed), runs PAN verification
 * for every applicant. Runs asynchronously in its own transaction; the Modulith event registry retries
 * it on restart if it did not complete. Failures never affect the submission itself.
 */
@Component
@RequiredArgsConstructor
class ApplicationSubmittedListener {

    private static final Logger log = LoggerFactory.getLogger(ApplicationSubmittedListener.class);

    private final KycService kyc;

    @ApplicationModuleListener
    void on(ApplicationSubmittedEvent event) {
        log.info("Starting automatic KYC checks for application {}", event.applicationNo());
        kyc.runInitialChecks(event.applicationId());
    }
}
