package in.secureedge.lending.platform.workflow.api;

import org.springframework.http.HttpStatus;

/**
 * The one place the maker-checker rule is enforced: the person who made a request (or authored a change) cannot be
 * the one who approves it. Every module calls this instead of comparing user ids itself, so the rule, its audit trail
 * and its refusal behaviour cannot drift.
 */
public interface MakerCheckerApi {

    /**
     * Refuses (403) when checker and maker are the same user (two unknown users count as the same). The refusal is audited
     * in its own transaction, so it is kept although the caller's transaction rolls back.
     */
    void requireDifferentUser(Long makerId, Long checkerId, String code, String message);

    /** Same rule with the response status the caller has always used. */
    void requireDifferentUser(Long makerId, Long checkerId, String code, String message, HttpStatus status);
}
