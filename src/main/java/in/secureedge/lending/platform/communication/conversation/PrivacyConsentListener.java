package in.secureedge.lending.platform.communication.conversation;

import in.secureedge.lending.platform.communication.api.CommunicationApi.PreferenceChange;
import in.secureedge.lending.platform.privacy.api.ConsentChangedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Keeps the communication switches in step with the DPDP consent register: AI_PROCESSING -> AI consent (voice / WhatsApp
 * bot, reminder orchestration), WHATSAPP -> WhatsApp opt-in, MARKETING -> non-mandatory e-mails. Runs in the register's
 * transaction, so a withdrawal takes effect before the next message is dispatched.
 */
@Component
@RequiredArgsConstructor
class PrivacyConsentListener {

    private final CustomerActions actions;

    @EventListener
    void on(ConsentChangedEvent e) {
        PreferenceChange change = switch (e.purpose()) {
            case "AI_PROCESSING" -> new PreferenceChange(null, null, null, null, null, e.given(), null);
            case "WHATSAPP" -> new PreferenceChange(null, e.given(), "PRIVACY_REGISTER", null, null, null, null);
            case "MARKETING" -> new PreferenceChange(null, null, null, null, !e.given(), null, null);
            default -> null;
        };
        if (change != null) {
            actions.updatePreferences(e.customerId(), change, null);
        }
    }
}
