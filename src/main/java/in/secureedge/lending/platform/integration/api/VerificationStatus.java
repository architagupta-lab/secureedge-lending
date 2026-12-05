package in.secureedge.lending.platform.integration.api;

/**
 * Adapter-neutral outcome of an external check.
 * ERROR = the vendor could not answer (timeout, 5xx, after retries); callers fall back to a manual check.
 */
public enum VerificationStatus { VERIFIED, NOT_FOUND, INVALID, ERROR }
