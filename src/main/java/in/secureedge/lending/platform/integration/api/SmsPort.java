package in.secureedge.lending.platform.integration.api;

/** Transactional SMS (TRAI DLT-registered templates, Blueprint 11 / 16.5). */
public interface SmsPort {

    /** @return provider message id; text must already be rendered from an approved template */
    String send(String mobile, String dltTemplateId, String text, String referenceId);
}
