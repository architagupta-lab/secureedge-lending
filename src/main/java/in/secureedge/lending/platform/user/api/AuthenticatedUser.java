package in.secureedge.lending.platform.user.api;

import java.util.Set;

/** Identity used to mint tokens. */
public record AuthenticatedUser(Long id, String username, String fullName, Long branchId, Set<String> roles,
        Set<String> permissions, boolean mustChangePassword) {
}
