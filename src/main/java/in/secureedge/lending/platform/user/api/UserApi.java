package in.secureedge.lending.platform.user.api;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** Credential checks and user lookups for the security module. */
public interface UserApi {

    /** Verifies password, applies lockout policy and returns the outcome. Never throws for bad credentials. */
    AuthenticationResult authenticate(String username, String rawPassword);

    /** Loads an active user for token refresh (roles / permissions re-read from DB). */
    Optional<AuthenticatedUser> findActiveById(Long userId);

    /**
     * userId -> full name, for showing "who did it" in histories and work queues. Returns a mutable map
     * that tolerates {@code get(null)}; null ids in the input are ignored.
     */
    Map<Long, String> displayNames(Collection<Long> userIds);

    /** Enforces the password policy (length, complexity, no reuse of last 5). */
    /** Active users holding a role (e.g. COLLECTION_AGENT for case allocation). */
    java.util.List<AuthenticatedUser> activeUsersWithRole(String roleCode);

    void changePassword(Long userId, String currentPassword, String newPassword);

    /** The user's registered mobile number (for the SMS OTP of the second login step), if there is one. */
    Optional<String> findMobile(Long userId);
}
