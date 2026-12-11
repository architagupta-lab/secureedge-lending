package in.secureedge.lending.platform.communication.channel;

import in.secureedge.lending.platform.communication.repository.ConversationJdbcRepository;
import in.secureedge.lending.platform.notification.api.SmsDeliveryUpdated;
import java.sql.Timestamp;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** SMS delivery reports (polled by the notification module) moved onto the journey message: SENT -> DELIVERED / FAILED. */
@Component
@RequiredArgsConstructor
class SmsDeliveryListener {

    private final ConversationJdbcRepository repository;

    @EventListener
    void on(SmsDeliveryUpdated e) {
        if (e.delivered()) {
            repository.markMessageDeliveredByProviderRef(Timestamp.from(e.at()), e.providerRef());
        } else {
            repository.markMessageFailedByProviderRef(e.providerRef());
        }
    }
}
