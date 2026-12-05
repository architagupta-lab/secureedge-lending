package in.secureedge.lending.platform.integration.api;

import java.util.List;

/** E-mail gateway (Blueprint 11: SMS / Email / WhatsApp). Operational alerts and customer journeys. */
public interface EmailPort {

    /** @return provider message id */
    String send(String to, String subject, String body, String referenceId);

    /** With attachments (KFS copy, NOC). @return provider message id */
    default String send(String to, String subject, String body, String referenceId, List<Attachment> attachments) {
        if (!attachments.isEmpty()) {
            throw new UnsupportedOperationException("This e-mail gateway does not support attachments");
        }
        return send(to, subject, body, referenceId);
    }

    record Attachment(String fileName, String contentType, byte[] content) {
        @Override
        public String toString() {
            return "Attachment[" + fileName + "]";
        }
    }
}
