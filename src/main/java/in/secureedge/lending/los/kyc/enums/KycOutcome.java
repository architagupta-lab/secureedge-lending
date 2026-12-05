package in.secureedge.lending.los.kyc.enums;

/**
 * System result of a check.
 * PASSED: source verified and name score >= auto-pass threshold.
 * REVIEW: partial name match, or the provider was unavailable -> an officer must decide (manual check).
 * FAILED: not found / invalid, or name clearly does not match.
 */
public enum KycOutcome { PASSED, REVIEW, FAILED }
