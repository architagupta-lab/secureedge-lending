package in.secureedge.lending.platform.common.security;

import java.util.Set;

/**
 * Who is calling: taken from the validated JWT. Passed into services so business rules
 * (data scope, maker-checker, delegation) never read HTTP objects directly.
 */
public record UserContext(Long userId, String username, Long branchId, Set<String> roles, Set<String> permissions) {

    /** Identity for scheduled / EOD jobs: no user id (history shows "system"), all branches. */
    public static UserContext system() {
        return new UserContext(null, "SYSTEM", null, Set.of("SYSTEM"),
                Set.of("DATA_SCOPE:ALL", "LOS_APPLICATION:VIEW_BRANCH"));
    }

    public boolean hasPermission(String permission) {
        return permissions != null && permissions.contains(permission);
    }

    public boolean hasRole(String role) {
        return roles != null && roles.contains(role);
    }
}
