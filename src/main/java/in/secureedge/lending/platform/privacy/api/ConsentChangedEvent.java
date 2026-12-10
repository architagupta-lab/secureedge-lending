package in.secureedge.lending.platform.privacy.api;

import java.time.Instant;

/**
 * A consent was given or withdrawn in the register. Modules that keep their own switch for the purpose follow it (e.g. the
 * communication module's AI consent and WhatsApp opt-in).
 */
public record ConsentChangedEvent(Long customerId, String purpose, boolean given, Instant at) {
}
