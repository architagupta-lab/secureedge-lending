package in.secureedge.lending.los.documentation.service;

import in.secureedge.lending.los.sanction.api.event.ApplicationSanctionedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Auto-generates sanction letter, KFS and agreement after (re-)sanction (Blueprint 4.1 stage 7), then tells the customer
 * (SMS + e-mail with the sanction letter and KFS).
 */
@Component
@RequiredArgsConstructor
class SanctionedListener {

    private final DocumentationService documentation;
    private final CustomerDecisionNotifier notifier;

    @ApplicationModuleListener
    void on(ApplicationSanctionedEvent event) {
        documentation.generate(event.applicationId());
        notifier.sanctioned(event);
    }
}
